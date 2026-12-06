package mk.ukim.finki.wp.recipeappbackend.notification;

import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.NotificationDto;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.NotificationPageDto;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.NotificationTargetDto.Kind;
import mk.ukim.finki.wp.recipeappbackend.model.entities.NotificationType;
import mk.ukim.finki.wp.recipeappbackend.profile.AvatarPaths;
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

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase.Replace.NONE;

/**
 * Runs the notification read queries (list, unread count, mark read, retention) against the real Postgres, through
 * NotificationService so the row mapping is checked too. Opt-in: skipped unless SUPABASE_DB_PASSWORD is set, and
 * skipped until the backend has applied V22 (Flyway is disabled here so a test can never migrate the real database)
 * or when there are not 3 users of whom one is in no block with the other two.
 * <p>
 * Live rows are never assumed absent: fixture notifications are dated a day in the future, so they are the newest
 * rows of their recipient, and counts are compared with a baseline taken first. Every fixture (posts, recipes,
 * comments, blocks, notifications) is written only inside the rolled-back test transaction.
 */
@Tag("db")
@EnabledIfEnvironmentVariable(named = "SUPABASE_DB_PASSWORD", matches = ".+")
@DataJpaTest
@AutoConfigureTestDatabase(replace = NONE)
@TestPropertySource(properties = "spring.flyway.enabled=false")
class NotificationQueryDbTest {

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private NotificationRepository notifications;

    // Built by hand instead of @Import-ed: an @Import changes the Spring test-context cache key, and a
    // second cached context opens a second Hikari pool, which exhausts the Supabase session limit.
    private NotificationService service;

    private UUID recipient;
    private UUID actor;
    private UUID other;
    private UUID postId;
    private int seconds;

    @BeforeEach
    void seed() {
        assumeTrue(Boolean.TRUE.equals(jdbc.queryForObject(
                        "SELECT to_regclass('public.notifications') IS NOT NULL", Boolean.class)),
                "V22 is not applied yet (restart the backend)");
        List<UUID> users = jdbc.queryForList("SELECT id FROM users ORDER BY id LIMIT 50", UUID.class);
        List<UUID> trio = unblockedTrio(users);
        assumeTrue(trio != null, "needs 3 users with no block between any two of them");
        recipient = trio.get(0);
        actor = trio.get(1);
        other = trio.get(2);
        service = new NotificationService(notifications, new AvatarPaths("https://x/avatars/"));
        postId = newPost(recipient);
        seconds = 0;
    }

    private boolean blocked(UUID a, UUID b) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM blocks WHERE "
                + "(blocker_id = ? AND blocked_id = ?) OR (blocker_id = ? AND blocked_id = ?))",
                Boolean.class, a, b, b, a));
    }

    /**
     * A recipient, an actor and another person, where the recipient is in no block with either of the other two
     * (the actor and the other person may be), so only the blocks a test adds filter the recipient's rows.
     */
    private List<UUID> unblockedTrio(List<UUID> users) {
        for (UUID r : users) {
            for (UUID a : users) {
                if (a.equals(r) || blocked(r, a)) {
                    continue;
                }
                for (UUID o : users) {
                    if (!o.equals(r) && !o.equals(a) && !blocked(r, o)) {
                        return List.of(r, a, o);
                    }
                }
            }
        }
        return null;
    }

    private UUID newPost(UUID userId) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO posts (id, user_id, video_path, video_poster_path, video_duration_seconds) "
                + "VALUES (?, ?, ?, ?, 10)", id, userId, userId + "/" + id + ".mp4", userId + "/" + id + ".jpg");
        return id;
    }

    private UUID newRecipe(UUID userId, String title) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO recipes (id, user_id, title, status, ever_approved) "
                + "VALUES (?, ?, ?, 'approved', true)", id, userId, title);
        return id;
    }

    private UUID newComment(UUID post, UUID recipe, UUID userId, String body) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO recipe_comments (id, post_id, recipe_id, user_id, body) VALUES (?, ?, ?, ?, ?)",
                id, post, recipe, userId, body);
        return id;
    }

    private void block(UUID blocker, UUID blocked) {
        jdbc.update("INSERT INTO blocks (blocker_id, blocked_id) VALUES (?, ?)", blocker, blocked);
    }

    /** A notification dated a day ahead, each one a second newer than the last, so fixtures are the newest rows. */
    private UUID notify(UUID to, NotificationType type, UUID from, int actorCount,
                        UUID post, UUID recipe, UUID comment) {
        UUID id = UUID.randomUUID();
        seconds++;
        jdbc.update("INSERT INTO notifications (id, recipient_id, type, actor_id, actor_count, post_id, recipe_id, "
                        + "comment_id, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, "
                        + "now() + interval '1 day' + make_interval(secs => ?))",
                id, to, type.name(), from, actorCount, post, recipe, comment, seconds);
        return id;
    }

    private UUID follow(UUID to, UUID from) {
        return notify(to, NotificationType.FOLLOW, from, 1, null, null, null);
    }

    private List<UUID> firstPageIds(UUID who) {
        return service.list(who, 0).items().stream().map(NotificationDto::id).toList();
    }

    private NotificationDto find(UUID who, UUID id) {
        return service.list(who, 0).items().stream().filter(n -> n.id().equals(id)).findFirst().orElseThrow();
    }

    @Test
    void onlyOwnRows() {
        UUID mine = follow(recipient, actor);
        UUID theirs = follow(actor, recipient);

        assertThat(firstPageIds(recipient)).contains(mine).doesNotContain(theirs);
        assertThat(firstPageIds(actor)).contains(theirs).doesNotContain(mine);

        // marking read touches only the caller's rows
        NotificationDto newest = find(actor, theirs);
        service.markRead(recipient, newest.createdAt().plusSeconds(60));
        assertThat(find(actor, theirs).read()).isFalse();
        assertThat(find(recipient, mine).read()).isTrue();
    }

    @Test
    void blockedLatestActorHidden() {
        UUID fromOther = notify(recipient, NotificationType.POST_LIKE, other, 3, postId, null, null);
        UUID fromActor = follow(recipient, actor);
        assertThat(firstPageIds(recipient)).contains(fromOther, fromActor);

        // the recipient blocks the grouped row's latest actor: the whole row goes, the others' likes too
        block(recipient, other);
        assertThat(firstPageIds(recipient)).contains(fromActor).doesNotContain(fromOther);

        // and the other direction
        jdbc.update("DELETE FROM blocks WHERE blocker_id = ? AND blocked_id = ?", recipient, other);
        assertThat(firstPageIds(recipient)).contains(fromOther);
        block(other, recipient);
        assertThat(firstPageIds(recipient)).contains(fromActor).doesNotContain(fromOther);
    }

    @Test
    void adminRecipientAlsoFiltered() {
        List<UUID> admins = jdbc.queryForList("SELECT id FROM users WHERE is_admin ORDER BY id LIMIT 1", UUID.class);
        assumeTrue(!admins.isEmpty(), "needs an admin");
        UUID admin = admins.get(0);
        // its own actor: anyone not in a block with the admin
        UUID by = jdbc.queryForList("SELECT id FROM users WHERE id <> ? ORDER BY id", UUID.class, admin).stream()
                .filter(u -> !blocked(admin, u)).findFirst().orElse(null);
        assumeTrue(by != null, "needs someone not in a block with the admin");
        UUID row = follow(admin, by);
        long before = service.unreadCount(admin).count();
        assertThat(firstPageIds(admin)).contains(row);

        block(by, admin);

        assertThat(firstPageIds(admin)).doesNotContain(row);
        // at least the fixture drops out (live rows from the same actor, if any, drop out too)
        assertThat(service.unreadCount(admin).count()).isLessThanOrEqualTo(before - 1);
    }

    @Test
    void hiddenCommentHidden() {
        UUID comment = newComment(postId, null, actor, "  Lovely clip  ");
        UUID onComment = notify(recipient, NotificationType.POST_COMMENT, actor, 1, postId, null, comment);
        UUID myComment = newComment(postId, null, recipient, "Thanks");
        UUID onMyComment = notify(recipient, NotificationType.COMMENT_LIKE, actor, 2, null, null, myComment);

        NotificationDto shown = find(recipient, onComment);
        assertThat(shown.target().kind()).isEqualTo(Kind.POST);
        assertThat(shown.target().id()).isEqualTo(postId);
        assertThat(shown.target().commentId()).isEqualTo(comment);
        assertThat(shown.target().excerpt()).isEqualTo("Lovely clip");
        assertThat(firstPageIds(recipient)).contains(onMyComment);

        jdbc.update("UPDATE recipe_comments SET hidden_at = now() WHERE id IN (?, ?)", comment, myComment);

        assertThat(firstPageIds(recipient)).doesNotContain(onComment, onMyComment);
        // a hidden post does not hide its notifications (the owner still sees their own post)
        UUID like = notify(recipient, NotificationType.POST_LIKE, actor, 1, postId, null, null);
        jdbc.update("UPDATE posts SET hidden_at = now() WHERE id = ?", postId);
        assertThat(firstPageIds(recipient)).contains(like);
    }

    @Test
    void everyTypeMapsItsTarget() {
        UUID recipe = newRecipe(recipient, "Plum cake");
        UUID recipeComment = newComment(null, recipe, actor, "x".repeat(100));
        UUID postComment = newComment(postId, null, recipient, "My clip");
        UUID recipeCommentByMe = newComment(null, recipe, recipient, "My note");
        UUID followRow = follow(recipient, actor);
        UUID recipeCommentRow = notify(recipient, NotificationType.RECIPE_COMMENT, actor, 1, null, recipe,
                recipeComment);
        UUID ratingRow = notify(recipient, NotificationType.RECIPE_RATING, actor, 4, null, recipe, null);
        UUID postLikeOnComment = notify(recipient, NotificationType.COMMENT_LIKE, actor, 1, null, null,
                postComment);
        UUID recipeLikeOnComment = notify(recipient, NotificationType.COMMENT_LIKE, actor, 1, null, null,
                recipeCommentByMe);

        NotificationDto f = find(recipient, followRow);
        assertThat(f.target().kind()).isEqualTo(Kind.USER);
        assertThat(f.target().id()).isEqualTo(actor);
        assertThat(f.actor().id()).isEqualTo(actor);
        assertThat(f.othersCount()).isZero();
        assertThat(f.read()).isFalse();

        NotificationDto rc = find(recipient, recipeCommentRow);
        assertThat(rc.target().kind()).isEqualTo(Kind.RECIPE);
        assertThat(rc.target().id()).isEqualTo(recipe);
        assertThat(rc.target().title()).isEqualTo("Plum cake");
        assertThat(rc.target().commentId()).isEqualTo(recipeComment);
        assertThat(rc.target().excerpt()).isEqualTo("x".repeat(80) + "…");

        NotificationDto r = find(recipient, ratingRow);
        assertThat(r.target().kind()).isEqualTo(Kind.RECIPE);
        assertThat(r.target().title()).isEqualTo("Plum cake");
        assertThat(r.othersCount()).isEqualTo(3);
        assertThat(r.target().commentId()).isNull();

        NotificationDto pl = find(recipient, postLikeOnComment);
        assertThat(pl.target().kind()).isEqualTo(Kind.POST);
        assertThat(pl.target().id()).isEqualTo(postId);
        assertThat(pl.target().commentId()).isEqualTo(postComment);
        assertThat(pl.target().excerpt()).isNull();

        NotificationDto rl = find(recipient, recipeLikeOnComment);
        assertThat(rl.target().kind()).isEqualTo(Kind.RECIPE);
        assertThat(rl.target().id()).isEqualTo(recipe);
        assertThat(rl.target().commentId()).isEqualTo(recipeCommentByMe);
    }

    @Test
    void paging20AndHasMore() {
        List<UUID> made = new ArrayList<>();
        for (int i = 0; i < 21; i++) {
            made.add(follow(recipient, actor));
        }
        List<UUID> newestFirst = made.reversed();

        NotificationPageDto first = service.list(recipient, 0);
        assertThat(first.items()).hasSize(20);
        assertThat(first.hasMore()).isTrue();
        assertThat(first.items().stream().map(NotificationDto::id).toList()).isEqualTo(newestFirst.subList(0, 20));

        NotificationPageDto second = service.list(recipient, 1);
        assertThat(second.items().get(0).id()).isEqualTo(newestFirst.get(20));
        assertThat(service.list(recipient, -5).items()).isEqualTo(first.items());
    }

    @Test
    void markReadUpToLeavesNewerUnread() {
        UUID oldest = follow(recipient, actor);
        UUID middle = follow(recipient, actor);
        UUID newest = follow(recipient, actor);
        long before = service.unreadCount(recipient).count();

        // upTo is the createdAt the list answered, sent back as is (microseconds survive the round trip)
        service.markRead(recipient, find(recipient, middle).createdAt());

        assertThat(find(recipient, oldest).read()).isTrue();
        assertThat(find(recipient, middle).read()).isTrue();
        assertThat(find(recipient, newest).read()).isFalse();
        assertThat(service.unreadCount(recipient).count()).isEqualTo(1);
        assertThat(before).isGreaterThanOrEqualTo(3);

        // idempotent
        service.markRead(recipient, find(recipient, middle).createdAt());
        assertThat(service.unreadCount(recipient).count()).isEqualTo(1);
    }

    @Test
    void unreadCountMatchesFilters() {
        block(recipient, other);
        UUID hiddenComment = newComment(postId, null, actor, "Reported");
        jdbc.update("UPDATE recipe_comments SET hidden_at = now() WHERE id = ?", hiddenComment);
        long baseline = service.unreadCount(recipient).count();

        follow(recipient, actor);
        notify(recipient, NotificationType.POST_LIKE, actor, 2, postId, null, null);
        UUID read = follow(recipient, actor);
        jdbc.update("UPDATE notifications SET read_at = now() WHERE id = ?", read);
        follow(recipient, other);                                                            // blocked
        notify(recipient, NotificationType.POST_COMMENT, actor, 1, postId, null, hiddenComment); // hidden
        follow(actor, recipient);                                                            // someone else's

        assertThat(service.unreadCount(recipient).count()).isEqualTo(baseline + 2);
        long unreadOnFirstPage = service.list(recipient, 0).items().stream()
                .filter(n -> !n.read()).count();
        assertThat(unreadOnFirstPage).isGreaterThanOrEqualTo(2);
    }

    @Test
    void retentionDeletesOlderThan90Days() {
        UUID old = follow(recipient, actor);
        UUID recent = follow(recipient, actor);
        jdbc.update("UPDATE notifications SET created_at = now() - interval '91 days' WHERE id = ?", old);
        jdbc.update("UPDATE notifications SET created_at = now() - interval '89 days' WHERE id = ?", recent);

        int deleted = notifications.deleteOlderThan90Days();

        assertThat(deleted).isGreaterThanOrEqualTo(1);
        assertThat(notifications.existsById(old)).isFalse();
        assertThat(notifications.existsById(recent)).isTrue();
    }
}
