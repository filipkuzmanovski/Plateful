package mk.ukim.finki.wp.recipeappbackend.notification;

import jakarta.persistence.EntityManager;
import mk.ukim.finki.wp.recipeappbackend.model.entities.Notification;
import mk.ukim.finki.wp.recipeappbackend.model.entities.NotificationType;
import mk.ukim.finki.wp.recipeappbackend.repository.NotificationRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase.Replace.NONE;

/**
 * Runs NotificationWriter's SQL against the real Postgres: single rows, the grouped upsert on V22's partial unique
 * index, the distinct counts from each source table, and the comment cascade. Opt-in: skipped unless
 * SUPABASE_DB_PASSWORD is set, and skipped until the backend has applied V22 (Flyway is disabled here so a test can
 * never migrate the real database) or when fewer than 3 users exist. Fixtures (a post, a recipe, a comment, likes)
 * belong to existing users and are written only inside the rolled-back test transaction; no test assumes the
 * notifications table is empty: each looks only at rows about its own fixtures.
 */
@Tag("db")
@EnabledIfEnvironmentVariable(named = "SUPABASE_DB_PASSWORD", matches = ".+")
@DataJpaTest
@AutoConfigureTestDatabase(replace = NONE)
@TestPropertySource(properties = "spring.flyway.enabled=false")
class NotificationWriterDbTest {

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private EntityManager entityManager;
    @Autowired
    private NotificationRepository notifications;

    // Built by hand instead of @Import-ed: an @Import changes the Spring test-context cache key, and a
    // second cached context opens a second Hikari pool, which exhausts the Supabase session limit.
    private NotificationWriter writer;

    private UUID owner;
    private UUID first;
    private UUID second;
    private UUID postId;

    @BeforeEach
    void seed() {
        assumeTrue(Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT to_regclass('public.notifications') IS NOT NULL", Boolean.class)),
                "V22 is not applied yet (restart the backend)");
        List<UUID> users = jdbc.queryForList("SELECT id FROM users ORDER BY id LIMIT 3", UUID.class);
        assumeTrue(users.size() == 3, "needs at least 3 users");
        owner = users.get(0);
        first = users.get(1);
        second = users.get(2);
        writer = new NotificationWriter(entityManager);
        postId = newPost(owner);
    }

    private UUID newPost(UUID userId) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO posts (id, user_id, video_path, video_poster_path, video_duration_seconds) "
                + "VALUES (?, ?, ?, ?, 10)", id, userId, userId + "/" + id + ".mp4", userId + "/" + id + ".jpg");
        return id;
    }

    private UUID newRecipe(UUID userId) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO recipes (id, user_id, title, status, ever_approved) "
                + "VALUES (?, ?, 'Notification fixture', 'approved', true)", id, userId);
        return id;
    }

    private UUID newPostComment(UUID post, UUID userId) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO recipe_comments (id, post_id, user_id, body) VALUES (?, ?, ?, 'Nice clip')",
                id, post, userId);
        return id;
    }

    private void likePost(UUID userId) {
        jdbc.update("INSERT INTO post_likes (user_id, post_id) VALUES (?, ?)", userId, postId);
    }

    /** The rows of this type about this target (post_id, recipe_id or comment_id). */
    private List<Map<String, Object>> rows(NotificationType type, String column, UUID target) {
        return jdbc.queryForList("SELECT id, recipient_id, actor_id, actor_count, post_id, recipe_id, comment_id, "
                + "created_at, read_at, created_at = now() AS bumped_now FROM notifications "
                + "WHERE type = ? AND " + column + " = ?", type.name(), target);
    }

    @Test
    void singleInsertsRow() {
        UUID comment = newPostComment(postId, first);

        writer.single(owner, NotificationType.POST_COMMENT, first, postId, null, comment);

        List<Map<String, Object>> rows = rows(NotificationType.POST_COMMENT, "comment_id", comment);
        assertThat(rows).hasSize(1);
        // read back through the entity, which also checks the mapping against V22
        Notification n = notifications.findById((UUID) rows.get(0).get("id")).orElseThrow();
        assertThat(n.getRecipientId()).isEqualTo(owner);
        assertThat(n.getType()).isEqualTo(NotificationType.POST_COMMENT);
        assertThat(n.getActorId()).isEqualTo(first);
        assertThat(n.getActorCount()).isEqualTo(1);
        assertThat(n.getPostId()).isEqualTo(postId);
        assertThat(n.getRecipeId()).isNull();
        assertThat(n.getCommentId()).isEqualTo(comment);
        assertThat(n.getCreatedAt()).isNotNull();
        assertThat(n.getReadAt()).isNull();

        // a follow has no target ids at all
        Integer before = jdbc.queryForObject("SELECT count(*) FROM notifications WHERE recipient_id = ? "
                + "AND actor_id = ? AND type = 'FOLLOW'", Integer.class, owner, second);
        writer.single(owner, NotificationType.FOLLOW, second, null, null, null);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notifications WHERE recipient_id = ? "
                + "AND actor_id = ? AND type = 'FOLLOW' AND post_id IS NULL AND recipe_id IS NULL "
                + "AND comment_id IS NULL AND created_at = now()", Integer.class, owner, second))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notifications WHERE recipient_id = ? "
                + "AND actor_id = ? AND type = 'FOLLOW'", Integer.class, owner, second)).isEqualTo(before + 1);
    }

    @Test
    void refollowWritesNoSecondRow() {
        String count = "SELECT count(*) FROM notifications WHERE recipient_id = ? AND actor_id = ? "
                + "AND type = 'FOLLOW'";
        Integer before = jdbc.queryForObject(count, Integer.class, owner, first);

        writer.single(owner, NotificationType.FOLLOW, first, null, null, null);
        writer.single(owner, NotificationType.FOLLOW, first, null, null, null);

        assertThat(jdbc.queryForObject(count, Integer.class, owner, first)).isEqualTo(before == 0 ? 1 : before);
        // another actor still gets their own row
        writer.single(owner, NotificationType.FOLLOW, second, null, null, null);
        assertThat(jdbc.queryForObject(count, Integer.class, owner, second)).isGreaterThanOrEqualTo(1);
    }

    @Test
    void selfActionWritesNothing() {
        UUID comment = newPostComment(postId, owner);
        likePost(owner);

        writer.single(owner, NotificationType.POST_COMMENT, owner, postId, null, comment);
        writer.grouped(owner, NotificationType.POST_LIKE, owner, postId);
        // nobody to tell (a dataset recipe has no owner)
        writer.single(null, NotificationType.POST_COMMENT, first, postId, null, comment);
        writer.grouped(null, NotificationType.POST_LIKE, first, postId);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM notifications WHERE post_id = ? OR comment_id = ?",
                Integer.class, postId, comment)).isZero();
    }

    @Test
    void groupedTwoActorsOneRowCountTwo() {
        likePost(first);
        writer.grouped(owner, NotificationType.POST_LIKE, first, postId);

        List<Map<String, Object>> once = rows(NotificationType.POST_LIKE, "post_id", postId);
        assertThat(once).hasSize(1);
        assertThat(once.get(0)).containsEntry("actor_id", first).containsEntry("actor_count", 1)
                .containsEntry("recipient_id", owner);

        likePost(second);
        likePost(owner); // the owner's own like is not counted
        writer.grouped(owner, NotificationType.POST_LIKE, second, postId);

        List<Map<String, Object>> twice = rows(NotificationType.POST_LIKE, "post_id", postId);
        assertThat(twice).hasSize(1);
        assertThat(twice.get(0)).containsEntry("id", once.get(0).get("id"))
                .containsEntry("actor_id", second).containsEntry("actor_count", 2);
        assertThat(twice.get(0).get("recipe_id")).isNull();
        assertThat(twice.get(0).get("comment_id")).isNull();
    }

    @Test
    void sameActorAgainNoBump() {
        likePost(first);
        writer.grouped(owner, NotificationType.POST_LIKE, first, postId);
        // the owner read it an hour ago (now() is fixed inside the transaction, so move the row into the past)
        jdbc.update("UPDATE notifications SET created_at = now() - interval '2 hours', "
                + "read_at = now() - interval '1 hour' WHERE type = 'POST_LIKE' AND post_id = ?", postId);
        Map<String, Object> read = rows(NotificationType.POST_LIKE, "post_id", postId).get(0);

        // unlike and like again: the same person is the latest actor already
        jdbc.update("DELETE FROM post_likes WHERE user_id = ? AND post_id = ?", first, postId);
        likePost(first);
        writer.grouped(owner, NotificationType.POST_LIKE, first, postId);

        List<Map<String, Object>> after = rows(NotificationType.POST_LIKE, "post_id", postId);
        assertThat(after).containsExactly(read);
        assertThat(read.get("read_at")).isNotNull();
        assertThat(read).containsEntry("bumped_now", false).containsEntry("actor_count", 1);

        // a different person does bump it: unread again, time now
        likePost(second);
        writer.grouped(owner, NotificationType.POST_LIKE, second, postId);
        Map<String, Object> bumped = rows(NotificationType.POST_LIKE, "post_id", postId).get(0);
        assertThat(bumped).containsEntry("actor_id", second).containsEntry("actor_count", 2)
                .containsEntry("bumped_now", true);
        assertThat(bumped.get("read_at")).isNull();
    }

    @Test
    void concurrentBumpsUpsert() {
        // two people liking at the same moment: the second insert takes the conflict path instead of failing
        likePost(first);
        likePost(second);
        writer.grouped(owner, NotificationType.POST_LIKE, first, postId);
        writer.grouped(owner, NotificationType.POST_LIKE, second, postId);

        List<Map<String, Object>> rows = rows(NotificationType.POST_LIKE, "post_id", postId);
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0)).containsEntry("actor_id", second).containsEntry("actor_count", 2);
    }

    @Test
    void everyGroupedTypeCountsItsOwnSource() {
        UUID recipe = newRecipe(owner);
        jdbc.update("INSERT INTO recipe_likes (user_id, recipe_id) VALUES (?, ?)", first, recipe);
        jdbc.update("INSERT INTO recipe_likes (user_id, recipe_id) VALUES (?, ?)", second, recipe);
        jdbc.update("INSERT INTO recipe_ratings (recipe_id, user_id, rating) VALUES (?, ?, 5)", recipe, first);
        UUID comment = newPostComment(postId, owner);
        jdbc.update("INSERT INTO comment_reactions (comment_id, user_id, is_like) VALUES (?, ?, true)",
                comment, first);
        jdbc.update("INSERT INTO comment_reactions (comment_id, user_id, is_like) VALUES (?, ?, false)",
                comment, second);

        writer.grouped(owner, NotificationType.RECIPE_LIKE, first, recipe);
        writer.grouped(owner, NotificationType.RECIPE_LIKE, second, recipe);
        writer.grouped(owner, NotificationType.RECIPE_RATING, first, recipe);
        writer.grouped(owner, NotificationType.COMMENT_LIKE, first, comment);
        // a liker who is not counted any more (the reaction became a dislike) still leaves a count of at least 1
        writer.grouped(owner, NotificationType.COMMENT_LIKE, second, comment);

        // RECIPE_LIKE and RECIPE_RATING on the same recipe are separate rows
        assertThat(rows(NotificationType.RECIPE_LIKE, "recipe_id", recipe)).singleElement()
                .satisfies(r -> assertThat(r).containsEntry("actor_id", second).containsEntry("actor_count", 2));
        assertThat(rows(NotificationType.RECIPE_RATING, "recipe_id", recipe)).singleElement()
                .satisfies(r -> assertThat(r).containsEntry("actor_id", first).containsEntry("actor_count", 1));
        assertThat(rows(NotificationType.COMMENT_LIKE, "comment_id", comment)).singleElement()
                .satisfies(r -> assertThat(r).containsEntry("actor_id", second).containsEntry("actor_count", 1)
                        .containsEntry("post_id", null).containsEntry("recipe_id", null));
    }

    @Test
    void deletingCommentRemovesNotification() {
        UUID comment = newPostComment(postId, first);
        writer.single(owner, NotificationType.POST_COMMENT, first, postId, null, comment);
        assertThat(rows(NotificationType.POST_COMMENT, "comment_id", comment)).hasSize(1);

        jdbc.update("DELETE FROM recipe_comments WHERE id = ?", comment);

        assertThat(rows(NotificationType.POST_COMMENT, "comment_id", comment)).isEmpty();
        // the post stays, and so would its other notifications
        assertThat(jdbc.queryForObject("SELECT count(*) FROM posts WHERE id = ?", Integer.class, postId))
                .isEqualTo(1);
    }

    @Test
    void tableIsClosedToTheApiRoles() {
        assertThat(jdbc.queryForObject("SELECT relrowsecurity FROM pg_class "
                + "WHERE oid = 'public.notifications'::regclass", Boolean.class)).isTrue();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM pg_policies WHERE schemaname = 'public' "
                + "AND tablename = 'notifications'", Integer.class)).isZero();
    }
}
