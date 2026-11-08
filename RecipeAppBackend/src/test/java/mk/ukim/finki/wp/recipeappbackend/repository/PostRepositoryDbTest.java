package mk.ukim.finki.wp.recipeappbackend.repository;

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

        var shown = comments.findShownByRecipeId(recipeId, otherId, PageRequest.of(0, 50));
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
}
