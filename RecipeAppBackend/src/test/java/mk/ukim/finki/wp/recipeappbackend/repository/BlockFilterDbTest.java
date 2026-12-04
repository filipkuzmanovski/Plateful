package mk.ukim.finki.wp.recipeappbackend.repository;

import mk.ukim.finki.wp.recipeappbackend.model.entities.CommentReaction;
import mk.ukim.finki.wp.recipeappbackend.model.entities.Post;
import mk.ukim.finki.wp.recipeappbackend.model.entities.PostSave;
import mk.ukim.finki.wp.recipeappbackend.model.entities.RecipeComment;
import mk.ukim.finki.wp.recipeappbackend.model.entities.RecipeRating;
import mk.ukim.finki.wp.recipeappbackend.model.projection.FeedRow;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase.Replace.NONE;

/**
 * Spec 4.5: the block condition inside the listing queries, against the real Postgres. Viewer V, author A and
 * a third person O; posts, comments, ratings, reactions and saves by A and O. Each test runs once with V
 * blocking A and once with A blocking V: either way V's lists leave A out, and a null block viewer (admins,
 * anonymous) leaves everything in. Every write stays in the rolled-back test transaction, and assertions keep
 * only fixture ids, whatever the live tables hold.
 */
@Tag("db")
@EnabledIfEnvironmentVariable(named = "SUPABASE_DB_PASSWORD", matches = ".+")
@DataJpaTest
@AutoConfigureTestDatabase(replace = NONE)
@TestPropertySource(properties = "spring.flyway.enabled=false")
class BlockFilterDbTest {

    private static final int FEED_LIMIT = 11; // a page of ten plus the lookahead row, as FeedService asks

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PostRepository posts;
    @Autowired
    private PostSaveRepository saves;
    @Autowired
    private RecipeCommentRepository comments;
    @Autowired
    private RecipeRatingRepository ratings;
    @Autowired
    private CommentReactionRepository reactions;

    private UUID viewer;
    private UUID author;
    private UUID other;
    // fixture post id -> created_at offset in minutes, so the expected feed order can be derived
    private final Map<UUID, Integer> minuteOf = new HashMap<>();

    @BeforeEach
    void seed() {
        viewer = newUser("V");
        author = newUser("A");
        other = newUser("O");
    }

    // users.id references auth.users(id), so a throwaway user needs a row in both.
    private UUID newUser(String name) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO auth.users (id) VALUES (?)", id);
        jdbc.update("INSERT INTO users (id, first_name, last_name, email) VALUES (?, ?, 'Blocks', ?)",
                id, name, "blocks-" + id + "@example.test");
        return id;
    }

    private void block(boolean viewerBlocksAuthor) {
        if (viewerBlocksAuthor) {
            jdbc.update("INSERT INTO blocks (blocker_id, blocked_id) VALUES (?, ?)", viewer, author);
        } else {
            jdbc.update("INSERT INTO blocks (blocker_id, blocked_id) VALUES (?, ?)", author, viewer);
        }
    }

    // Fixture posts sit far in the future so they are the newest rows, whatever real posts the database holds.
    private UUID newPost(UUID userId, int minute) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO posts (id, user_id, video_path, video_poster_path, video_duration_seconds, created_at) "
                + "VALUES (?, ?, ?, ?, 10, now() + interval '1000 days' + make_interval(mins => ?))",
                id, userId, userId + "/" + id + ".mp4", userId + "/" + id + ".jpg", minute);
        minuteOf.put(id, minute);
        return id;
    }

    private UUID newRecipe(UUID owner) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO recipes (id, user_id, title, status, ever_approved) VALUES (?, ?, 'Block fixture', "
                + "'approved', true)", id, owner);
        return id;
    }

    private UUID newRecipeComment(UUID recipe, UUID userId, int minute) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO recipe_comments (id, recipe_id, user_id, body, created_at) "
                + "VALUES (?, ?, ?, 'Recipe comment', now() + make_interval(mins => ?))", id, recipe, userId, minute);
        return id;
    }

    private UUID newPostComment(UUID post, UUID userId, int minute) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO recipe_comments (id, post_id, user_id, body, created_at) "
                + "VALUES (?, ?, ?, 'Post comment', now() + make_interval(mins => ?))", id, post, userId, minute);
        return id;
    }

    private List<UUID> feed(UUID blockViewer) {
        OffsetDateTime session = OffsetDateTime.now(ZoneOffset.UTC).plusDays(2000);
        return posts.feedPage(viewer, null, blockViewer, session, false, 0,
                        OffsetDateTime.ofInstant(Instant.EPOCH, ZoneOffset.UTC), new UUID(0, 0), FEED_LIMIT)
                .stream().map(FeedRow::getId).filter(minuteOf::containsKey).toList();
    }

    private List<UUID> newestFirst(List<UUID> ids) {
        return ids.stream().sorted(Comparator.comparing(minuteOf::get).reversed()).toList();
    }

    @ParameterizedTest(name = "viewer blocks author: {0}")
    @ValueSource(booleans = {true, false})
    void feed_leavesOutTheBlockedAuthor_andStillFillsThePageInOrder(boolean viewerBlocksAuthor) {
        List<UUID> byOther = new ArrayList<>();
        List<UUID> all = new ArrayList<>();
        for (int i = 0; i < FEED_LIMIT; i++) {
            UUID a = newPost(author, 2 * i + 1); // interleaved with O's posts, so A's would land inside the page
            UUID o = newPost(other, 2 * i);
            byOther.add(o);
            all.add(a);
            all.add(o);
        }
        block(viewerBlocksAuthor);

        assertThat(feed(viewer)).containsExactlyElementsOf(newestFirst(byOther));
        assertThat(feed(null)).containsExactlyElementsOf(newestFirst(all).subList(0, FEED_LIMIT));
    }

    @ParameterizedTest(name = "viewer blocks author: {0}")
    @ValueSource(booleans = {true, false})
    void recipeComments_leaveOutTheBlockedAuthor_andTheCountMatches(boolean viewerBlocksAuthor) {
        UUID recipe = newRecipe(other);
        UUID o1 = newRecipeComment(recipe, other, 1);
        UUID a1 = newRecipeComment(recipe, author, 2);
        UUID o2 = newRecipeComment(recipe, other, 3);
        UUID a2 = newRecipeComment(recipe, author, 4);
        UUID o3 = newRecipeComment(recipe, other, 5);
        block(viewerBlocksAuthor);

        Page<RecipeComment> firstTwo = comments.findShownByRecipeId(recipe, viewer, viewer, PageRequest.of(0, 2));
        Page<RecipeComment> all = comments.findShownByRecipeId(recipe, viewer, viewer, PageRequest.of(0, 50));
        Page<RecipeComment> unfiltered = comments.findShownByRecipeId(recipe, viewer, null, PageRequest.of(0, 50));

        // the recipe is a fixture, so every comment on it is one of ours
        assertThat(firstTwo.getContent()).extracting(RecipeComment::getId).containsExactly(o3, o2);
        assertThat(firstTwo.getTotalElements()).isEqualTo(3);
        assertThat(all.getContent()).extracting(RecipeComment::getId).containsExactly(o3, o2, o1);
        assertThat(unfiltered.getContent()).extracting(RecipeComment::getId).containsExactly(o3, a2, o2, a1, o1);
        assertThat(unfiltered.getTotalElements()).isEqualTo(5);
    }

    @ParameterizedTest(name = "viewer blocks author: {0}")
    @ValueSource(booleans = {true, false})
    void postComments_leaveOutTheBlockedAuthor_andTheCountMatches(boolean viewerBlocksAuthor) {
        UUID post = newPost(other, 0);
        UUID o1 = newPostComment(post, other, 1);
        UUID a1 = newPostComment(post, author, 2);
        UUID o2 = newPostComment(post, other, 3);
        block(viewerBlocksAuthor);

        Page<RecipeComment> filtered = comments.findShownByPostId(post, viewer, viewer, PageRequest.of(0, 1));
        Page<RecipeComment> unfiltered = comments.findShownByPostId(post, viewer, null, PageRequest.of(0, 50));

        assertThat(filtered.getContent()).extracting(RecipeComment::getId).containsExactly(o2);
        assertThat(filtered.getTotalElements()).isEqualTo(2);
        assertThat(unfiltered.getContent()).extracting(RecipeComment::getId).containsExactly(o2, a1, o1);
    }

    @ParameterizedTest(name = "viewer blocks author: {0}")
    @ValueSource(booleans = {true, false})
    void ratings_leaveOutTheBlockedAuthor(boolean viewerBlocksAuthor) {
        UUID recipe = newRecipe(other);
        jdbc.update("INSERT INTO recipe_ratings (recipe_id, user_id, rating) VALUES (?, ?, 5)", recipe, author);
        jdbc.update("INSERT INTO recipe_ratings (recipe_id, user_id, rating) VALUES (?, ?, 4)", recipe, other);
        block(viewerBlocksAuthor);

        Page<RecipeRating> filtered = ratings.findShownByRecipeId(recipe, viewer, PageRequest.of(0, 20));
        Page<RecipeRating> unfiltered = ratings.findShownByRecipeId(recipe, null, PageRequest.of(0, 20));

        assertThat(filtered.getContent()).extracting(r -> r.getUser().getId()).containsExactly(other);
        assertThat(filtered.getTotalElements()).isEqualTo(1);
        assertThat(unfiltered.getContent()).extracting(r -> r.getUser().getId())
                .containsExactlyInAnyOrder(author, other);
        // the average stays global (spec 4.5)
        assertThat(ratings.findAverageRatingByRecipeId(recipe)).isEqualTo(4.5);
    }

    @ParameterizedTest(name = "viewer blocks author: {0}")
    @ValueSource(booleans = {true, false})
    void reactions_leaveOutTheBlockedAuthor(boolean viewerBlocksAuthor) {
        UUID recipe = newRecipe(other);
        UUID comment = newRecipeComment(recipe, other, 1);
        jdbc.update("INSERT INTO comment_reactions (comment_id, user_id, is_like) VALUES (?, ?, true)", comment, author);
        jdbc.update("INSERT INTO comment_reactions (comment_id, user_id, is_like) VALUES (?, ?, false)", comment, other);
        block(viewerBlocksAuthor);

        Page<CommentReaction> filtered = reactions.findShownByCommentId(comment, viewer, PageRequest.of(0, 20));
        Page<CommentReaction> unfiltered = reactions.findShownByCommentId(comment, null, PageRequest.of(0, 20));

        assertThat(filtered.getContent()).extracting(r -> r.getUser().getId()).containsExactly(other);
        assertThat(filtered.getTotalElements()).isEqualTo(1);
        assertThat(unfiltered.getContent()).extracting(r -> r.getUser().getId())
                .containsExactlyInAnyOrder(author, other);
    }

    @ParameterizedTest(name = "viewer blocks author: {0}")
    @ValueSource(booleans = {true, false})
    void savedPosts_leaveOutTheBlockedAuthorsPosts(boolean viewerBlocksAuthor) {
        UUID byAuthor = newPost(author, 1);
        UUID byOther = newPost(other, 2);
        jdbc.update("INSERT INTO post_saves (user_id, post_id) VALUES (?, ?)", viewer, byAuthor);
        jdbc.update("INSERT INTO post_saves (user_id, post_id) VALUES (?, ?)", viewer, byOther);
        block(viewerBlocksAuthor);

        // the viewer is a fixture, so every saved post is one of ours
        Page<PostSave> filtered = saves.findLiveByUserId(viewer, viewer, PageRequest.of(0, 12));
        Page<PostSave> unfiltered = saves.findLiveByUserId(viewer, null, PageRequest.of(0, 12));

        assertThat(filtered.getContent()).extracting(s -> s.getPost().getId()).containsExactly(byOther);
        assertThat(filtered.getTotalElements()).isEqualTo(1);
        assertThat(unfiltered.getContent()).extracting(s -> s.getPost().getId())
                .containsExactlyInAnyOrder(byAuthor, byOther);
        assertThat(unfiltered.getTotalElements()).isEqualTo(2);
    }

    @ParameterizedTest(name = "viewer blocks author: {0}")
    @ValueSource(booleans = {true, false})
    void profilePosts_ofTheBlockedAuthor_areEmpty(boolean viewerBlocksAuthor) {
        UUID first = newPost(author, 1);
        UUID second = newPost(author, 2);
        block(viewerBlocksAuthor);

        Page<Post> filtered = posts.findLiveByUserId(author, viewer, PageRequest.of(0, 12));
        Page<Post> unfiltered = posts.findLiveByUserId(author, null, PageRequest.of(0, 12));

        assertThat(filtered.getContent()).isEmpty();
        assertThat(filtered.getTotalElements()).isZero();
        assertThat(unfiltered.getContent()).extracting(Post::getId).containsExactly(second, first);
    }

    @Test
    void withoutABlock_theViewerSeesEveryone() {
        UUID byAuthor = newPost(author, 1);
        UUID byOther = newPost(other, 2);
        UUID recipe = newRecipe(other);
        UUID comment = newRecipeComment(recipe, author, 1);

        assertThat(feed(viewer)).containsExactly(byOther, byAuthor);
        assertThat(comments.findShownByRecipeId(recipe, viewer, viewer, PageRequest.of(0, 20)).getContent())
                .extracting(RecipeComment::getId).containsExactly(comment);
    }
}
