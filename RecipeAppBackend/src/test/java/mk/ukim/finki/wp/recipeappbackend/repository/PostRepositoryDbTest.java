package mk.ukim.finki.wp.recipeappbackend.repository;

import mk.ukim.finki.wp.recipeappbackend.model.entities.PostSave;
import mk.ukim.finki.wp.recipeappbackend.model.projection.FeedRow;
import mk.ukim.finki.wp.recipeappbackend.model.projection.PostCount;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase.Replace.NONE;

/**
 * Checks the V16 video-post tables against the real Postgres: the duration check, the comment and report
 * one-parent checks, the cascades, the recipe link clearing, and that post comments never reach the recipe
 * comment queries. Opt-in: skipped unless SUPABASE_DB_PASSWORD is set, and skipped until V16 is applied (the
 * backend applies it on its next start; Flyway is disabled here so a test can never migrate the real database).
 * Every write stays in the rolled-back test transaction. A constraint violation aborts the Postgres
 * transaction, so each test that expects one makes it its last statement.
 */
@Tag("db")
@EnabledIfEnvironmentVariable(named = "SUPABASE_DB_PASSWORD", matches = ".+")
@DataJpaTest
@AutoConfigureTestDatabase(replace = NONE)
@TestPropertySource(properties = "spring.flyway.enabled=false")
class PostRepositoryDbTest {

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private RecipeCommentRepository comments;
    @Autowired
    private CommentReactionRepository reactions;
    @Autowired
    private PostRepository posts;
    @Autowired
    private PostSaveRepository saves;

    private UUID authorId;
    private UUID otherId;
    private UUID recipeId;
    private UUID postId;

    @BeforeEach
    void seed() {
        assumeTrue(Boolean.TRUE.equals(jdbc.queryForObject("SELECT to_regclass('public.posts') IS NOT NULL",
                Boolean.class)), "V16 is not applied yet (restart the backend)");

        authorId = newUser("Author");
        otherId = newUser("Other");
        recipeId = newRecipe();
        postId = newPost(authorId, recipeId, 30);
    }

    // users.id references auth.users(id), so a throwaway user needs a row in both.
    private UUID newUser(String name) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO auth.users (id) VALUES (?)", id);
        jdbc.update("INSERT INTO users (id, first_name, last_name, email) VALUES (?, ?, 'Posts', ?)",
                id, name, name + "-" + id + "@example.test");
        return id;
    }

    private UUID newRecipe() {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO recipes (id, user_id, title, status, ever_approved) VALUES (?, ?, 'Post fixture', "
                + "'approved', true)", id, authorId);
        return id;
    }

    private UUID newPost(UUID userId, UUID recipe, int seconds) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO posts (id, user_id, video_path, video_poster_path, video_duration_seconds, recipe_id) "
                + "VALUES (?, ?, ?, ?, ?, ?)", id, userId, userId + "/" + id + ".mp4", userId + "/" + id + ".jpg",
                seconds, recipe);
        return id;
    }

    private UUID newPostComment(UUID post, UUID userId, boolean hidden) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO recipe_comments (id, post_id, user_id, body, hidden_at) "
                + "VALUES (?, ?, ?, 'Post comment', CASE WHEN ? THEN now() END)", id, post, userId, hidden);
        return id;
    }

    private UUID newRecipeComment(UUID recipe, UUID userId) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO recipe_comments (id, recipe_id, user_id, body) VALUES (?, ?, ?, 'Recipe comment')",
                id, recipe, userId);
        return id;
    }

    private int count(String table, String column, UUID id) {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE " + column + " = ?",
                Integer.class, id);
        return n == null ? 0 : n;
    }

    @Test
    void insertPost_withDurationOutOfRange_isRejected() {
        assertThatThrownBy(() -> newPost(authorId, null, 61))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("posts_video_duration_seconds_check");
    }

    @Test
    void comment_withBothParents_isRejected() {
        assertThatThrownBy(() -> jdbc.update("INSERT INTO recipe_comments (recipe_id, post_id, user_id, body) "
                + "VALUES (?, ?, ?, 'Both')", recipeId, postId, authorId))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("recipe_comments_one_parent");
    }

    @Test
    void comment_withNeitherParent_isRejected() {
        assertThatThrownBy(() -> jdbc.update("INSERT INTO recipe_comments (user_id, body) VALUES (?, 'Neither')",
                authorId))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("recipe_comments_one_parent");
    }

    @Test
    void report_withTwoTargets_isRejected() {
        assertThatThrownBy(() -> jdbc.update("INSERT INTO content_reports (reporter_id, recipe_id, post_id, reason) "
                + "VALUES (?, ?, ?, 'spam')", otherId, recipeId, postId))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("content_reports_check");
    }

    @Test
    void deletingPost_cascadesLikesSavesViewsCommentsReports() {
        UUID commentId = newPostComment(postId, otherId, false);
        jdbc.update("INSERT INTO post_likes (user_id, post_id) VALUES (?, ?)", otherId, postId);
        jdbc.update("INSERT INTO post_saves (user_id, post_id) VALUES (?, ?)", otherId, postId);
        jdbc.update("INSERT INTO post_views (user_id, post_id) VALUES (?, ?)", otherId, postId);
        jdbc.update("INSERT INTO content_reports (reporter_id, post_id, reason) VALUES (?, ?, 'spam')",
                otherId, postId);

        jdbc.update("DELETE FROM posts WHERE id = ?", postId);

        assertThat(count("post_likes", "post_id", postId)).isZero();
        assertThat(count("post_saves", "post_id", postId)).isZero();
        assertThat(count("post_views", "post_id", postId)).isZero();
        assertThat(count("recipe_comments", "id", commentId)).isZero();
        assertThat(count("content_reports", "post_id", postId)).isZero();
    }

    @Test
    void deletingRecipe_setsPostRecipeIdNull() {
        jdbc.update("DELETE FROM recipes WHERE id = ?", recipeId);

        assertThat(count("posts", "id", postId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT recipe_id FROM posts WHERE id = ?", UUID.class, postId)).isNull();
    }

    @Test
    void recipeComments_neverIncludePostComments() {
        UUID recipeComment = newRecipeComment(recipeId, authorId);
        UUID postComment = newPostComment(postId, authorId, false);
        jdbc.update("INSERT INTO comment_reactions (comment_id, user_id, is_like) VALUES (?, ?, true)",
                recipeComment, otherId);
        jdbc.update("INSERT INTO comment_reactions (comment_id, user_id, is_like) VALUES (?, ?, true)",
                postComment, otherId);

        var shown = comments.findShownByRecipeId(recipeId, otherId, otherId, PageRequest.of(0, 50));
        var mine = reactions.findMyReactionsForRecipe(recipeId, otherId);

        assertThat(shown.getContent()).extracting(c -> c.getId()).containsExactly(recipeComment);
        assertThat(mine).extracting(r -> r.commentId()).containsExactly(recipeComment);
    }

    @Test
    void storageUsed_ignoresNullMetadata() {
        // read-only on purpose: storage.objects is Supabase's, so the test never inserts into it
        long total = new StorageUsageRepository(jdbc).totalBytes();

        assertThat(total).isGreaterThanOrEqualTo(0);
    }

    @Test
    void countLiveByPostIds_skipsHiddenComments() {
        UUID busyPost = newPost(authorId, null, 10);
        UUID quietPost = newPost(authorId, null, 10);
        newPostComment(busyPost, authorId, false);
        newPostComment(busyPost, otherId, false);
        newPostComment(busyPost, otherId, true);
        newPostComment(quietPost, otherId, true);

        List<PostCount> counts = comments.countLiveByPostIds(List.of(busyPost, quietPost));

        assertThat(counts).containsExactly(new PostCount(busyPost, 2));
    }

    // A feed fixture post, created `days` from now (negative: in the past), optionally hidden. The fixtures sit
    // in the future so they are the newest rows, whatever real posts the database already holds.
    private UUID newFeedPost(int days, boolean hidden) {
        return newFeedPostBy(authorId, days, hidden);
    }

    private UUID newFeedPostBy(UUID author, int days, boolean hidden) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO posts (id, user_id, video_path, video_poster_path, video_duration_seconds, "
                + "created_at, hidden_at) VALUES (?, ?, ?, ?, 10, now() + make_interval(days => ?), "
                + "CASE WHEN ? THEN now() END)", id, author, author + "/" + id + ".mp4",
                author + "/" + id + ".jpg", days, hidden);
        return id;
    }

    private void viewAt(UUID viewer, UUID post, OffsetDateTime seenAt) {
        jdbc.update("INSERT INTO post_views (user_id, post_id, seen_at) VALUES (?, ?, ?)", viewer, post, seenAt);
    }

    private static OffsetDateTime inDays(int days) {
        return OffsetDateTime.now(ZoneOffset.UTC).plusDays(days);
    }

    // Group 0 rows of the first page, keeping only fixture ids; real posts are older, so fixtures lead the page.
    // The group filter matters when the live table holds few posts: then watched (group 1) rows fit on the page too.
    private List<UUID> firstPage(UUID viewer, OffsetDateTime session, List<UUID> mine) {
        return posts.feedPage(viewer, null, viewer, session, false, 0, OffsetDateTime.ofInstant(Instant.EPOCH, ZoneOffset.UTC),
                new UUID(0, 0), 11).stream().filter(row -> row.getGrp() == 0)
                .map(FeedRow::getId).filter(mine::contains).toList();
    }

    // Everything after the last possible unwatched row, so only watched (group 1) rows come back.
    private List<FeedRow> watchedOnly(UUID viewer, OffsetDateTime session) {
        return posts.feedPage(viewer, null, viewer, session, true, 0, OffsetDateTime.ofInstant(Instant.EPOCH, ZoneOffset.UTC),
                new UUID(0, 0), 11);
    }

    @Test
    void followingFeed_onlyFollowedAuthors_sameOrder() {
        UUID viewer = newUser("following-viewer");
        UUID aNewest = newFeedPostBy(authorId, 3, false);
        UUID aWatched = newFeedPostBy(authorId, 2, false);
        UUID aOlder = newFeedPostBy(authorId, 1, false);
        UUID bPost = newFeedPostBy(otherId, 4, false);
        List<UUID> mine = List.of(aNewest, aWatched, aOlder, bPost);
        OffsetDateTime session = inDays(10);
        jdbc.update("INSERT INTO follows (follower_id, followee_id) VALUES (?, ?)", viewer, authorId);
        viewAt(viewer, aWatched, OffsetDateTime.now(ZoneOffset.UTC)); // before the session

        List<FeedRow> rows = posts.feedPage(viewer, viewer, null, session, false, 0,
                OffsetDateTime.ofInstant(Instant.EPOCH, ZoneOffset.UTC), new UUID(0, 0), 50);

        // unwatched newest first, then watched; the unfollowed author's post is absent
        assertThat(rows).filteredOn(r -> mine.contains(r.getId())).extracting(FeedRow::getId)
                .containsExactly(aNewest, aOlder, aWatched);
        // and the unfiltered feed does include it
        assertThat(firstPage(viewer, session, mine)).contains(bPost);
    }

    @Test
    void feedQuery_ordersUnwatchedFirstThenNewest() {
        UUID newest = newFeedPost(3, false);
        UUID watched = newFeedPost(2, false);
        UUID older = newFeedPost(1, false);
        UUID hidden = newFeedPost(4, true);
        UUID afterSession = newFeedPost(20, false);
        List<UUID> mine = List.of(newest, watched, older, hidden, afterSession);
        OffsetDateTime session = inDays(10);
        viewAt(otherId, watched, OffsetDateTime.now(ZoneOffset.UTC)); // before the session

        // a viewer who watched one post: unwatched newest first, hidden and after-session posts left out
        assertThat(firstPage(otherId, session, mine)).containsExactly(newest, older);
        List<FeedRow> watchedRows = watchedOnly(otherId, session);
        assertThat(watchedRows).extracting(FeedRow::getId).containsExactly(watched);
        assertThat(watchedRows.get(0).getGrp()).isEqualTo(1);
        // someone with no views: plain newest first
        assertThat(firstPage(authorId, session, mine)).containsExactly(newest, watched, older);
    }

    @Test
    void feedQuery_viewAfterSession_staysUnwatched() {
        UUID first = newFeedPost(3, false);
        UUID second = newFeedPost(2, false);
        OffsetDateTime session = inDays(10);
        // watched during the visit: seen_at is at or after the session, so it must not change group
        viewAt(otherId, first, session.plusHours(1));

        assertThat(firstPage(otherId, session, List.of(first, second))).containsExactly(first, second);
        assertThat(watchedOnly(otherId, session)).isEmpty();
    }

    @Test
    void feedQuery_viewExactlyAtSession_staysUnwatched() {
        UUID post = newFeedPost(3, false);
        OffsetDateTime session = inDays(10).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        viewAt(otherId, post, session); // seen_at == session counts as unwatched (spec: >= session)

        assertThat(firstPage(otherId, session, List.of(post))).containsExactly(post);
        assertThat(watchedOnly(otherId, session)).isEmpty();
    }

    @Test
    void savedPostsQuery_leavesOutHiddenPosts() {
        UUID live = newFeedPost(1, false);
        UUID hidden = newFeedPost(2, true);
        jdbc.update("INSERT INTO post_saves (user_id, post_id) VALUES (?, ?)", otherId, live);
        jdbc.update("INSERT INTO post_saves (user_id, post_id) VALUES (?, ?)", otherId, hidden);

        var page = saves.findLiveByUserId(otherId, otherId, PageRequest.of(0, 12));

        assertThat(page.getContent()).extracting(PostSave::getPost).extracting(p -> p.getId())
                .containsExactly(live);
        assertThat(page.getTotalElements()).isEqualTo(1);
    }
}
