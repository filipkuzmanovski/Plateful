package mk.ukim.finki.wp.recipeappbackend.controller;

import mk.ukim.finki.wp.recipeappbackend.config.SecurityConfig;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.CommentReactionDisplayDto;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.FeedPageDto;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.PostDto;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.ProfileDto;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.RecipeCommentDisplayDto;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.RecipeDisplayDto;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.RecipeRatingDisplayDto;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.UserDisplayDto;
import mk.ukim.finki.wp.recipeappbackend.model.entities.Recipe;
import mk.ukim.finki.wp.recipeappbackend.model.entities.User;
import mk.ukim.finki.wp.recipeappbackend.profile.AvatarPaths;
import mk.ukim.finki.wp.recipeappbackend.security.MfaFactorLookup;
import mk.ukim.finki.wp.recipeappbackend.service.CommentService;
import mk.ukim.finki.wp.recipeappbackend.service.FeedService;
import mk.ukim.finki.wp.recipeappbackend.service.PostEngagementService;
import mk.ukim.finki.wp.recipeappbackend.service.PostService;
import mk.ukim.finki.wp.recipeappbackend.service.RatingService;
import mk.ukim.finki.wp.recipeappbackend.service.ReactionService;
import mk.ukim.finki.wp.recipeappbackend.service.RecipeService;
import mk.ukim.finki.wp.recipeappbackend.service.AvatarService;
import mk.ukim.finki.wp.recipeappbackend.service.UserService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * No public answer may carry a real name (spec 4.2): every public GET returns a username (null until the
 * person sets one) and an avatar URL, built here through the real {@code UserDisplayDto.of}.
 */
@WebMvcTest({RecipeController.class, CommentController.class, RatingController.class, ReactionController.class,
        PostController.class, PostEngagementController.class, UserController.class})
@Import(SecurityConfig.class)
class PublicNamesTest {

    @Autowired
    MockMvc mockMvc;

    @MockitoBean RecipeService recipeService;
    @MockitoBean CommentService commentService;
    @MockitoBean RatingService ratingService;
    @MockitoBean ReactionService reactionService;
    @MockitoBean PostService postService;
    @MockitoBean FeedService feedService;
    @MockitoBean PostEngagementService engagementService;
    @MockitoBean UserService userService;
    @MockitoBean AvatarService avatarService;
    @MockitoBean JwtDecoder jwtDecoder;
    @MockitoBean MfaFactorLookup mfaFactorLookup;

    private static final AvatarPaths AVATARS = new AvatarPaths("https://x/avatars/");
    private static final UUID ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final OffsetDateTime NOW = OffsetDateTime.parse("2026-12-03T10:00:00Z");

    private static User person(String username, String avatarPath) {
        User u = User.builder().id(ID).firstName("Realfirst").lastName("Reallast").email("r@x.y").build();
        u.setUsername(username);
        u.setAvatarPath(avatarPath);
        return u;
    }

    private static UserDisplayDto anonymousAuthor() {
        return UserDisplayDto.of(person(null, null), AVATARS);
    }

    private static UserDisplayDto ana() {
        return UserDisplayDto.of(person("ana", ID + "/a.jpg"), AVATARS);
    }

    private static PostDto post(UserDisplayDto author) {
        return new PostDto(ID, "yum", "v", "p", 30, author.id(), author.username(), author.avatarUrl(), NOW,
                0, 0, false, false, null, null, false, false, false);
    }

    private static RecipeDisplayDto recipe(User author) {
        Recipe recipe = Recipe.builder().id(ID).title("Soup").user(author).build();
        return RecipeDisplayDto.fromEntity(recipe, List.of(), List.of(), null, 0, 0, 0, null, AVATARS);
    }

    private String body(String url) throws Exception {
        return mockMvc.perform(get(url)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    private static void assertNoRealName(String json) {
        assertThat(json).doesNotContain("firstName", "lastName", "Realfirst", "Reallast");
    }

    @Test
    void recipeDetailAndLists_showUsernameOnly() throws Exception {
        when(recipeService.getById(eq(ID), any())).thenReturn(recipe(person(null, null)));
        when(recipeService.browse(any(), any(), any()))
                .thenReturn(new PageImpl<>(List.of(recipe(person("ana", null)))));
        when(recipeService.getByAuthor(eq(ID), any(), any()))
                .thenReturn(new PageImpl<>(List.of(recipe(person(null, null)))));

        String detail = body("/api/recipes/" + ID);
        assertNoRealName(detail);
        assertThat(detail).contains("\"username\":null");
        String browse = body("/api/recipes");
        assertNoRealName(browse);
        assertThat(browse).contains("\"username\":\"ana\"");
        String byAuthor = body("/api/users/" + ID + "/recipes");
        assertNoRealName(byAuthor);
        assertThat(byAuthor).contains("\"username\":null");
    }

    @Test
    void comments_showUsernameOnly() throws Exception {
        RecipeCommentDisplayDto nameless = new RecipeCommentDisplayDto(ID, anonymousAuthor(), "hi", 0, 0, NOW, false, false);
        RecipeCommentDisplayDto named = new RecipeCommentDisplayDto(ID, ana(), "hi", 0, 0, NOW, false, false);
        when(commentService.getForRecipe(any(), eq(ID), any())).thenReturn(new PageImpl<>(List.of(nameless, named)));
        when(commentService.getForPost(any(), eq(ID), any())).thenReturn(new PageImpl<>(List.of(nameless)));

        for (String url : List.of("/api/recipes/" + ID + "/comments", "/api/posts/" + ID + "/comments")) {
            String json = body(url);
            assertNoRealName(json);
            assertThat(json).contains("\"username\":null");
        }
        assertThat(body("/api/recipes/" + ID + "/comments"))
                .contains("\"username\":\"ana\"", "\"avatarUrl\":\"https://x/avatars/" + ID + "/a.jpg\"");
    }

    @Test
    void ratings_showUsernameOnly() throws Exception {
        when(ratingService.getForRecipe(any(), eq(ID), any())).thenReturn(new PageImpl<>(List.of(
                new RecipeRatingDisplayDto(ID, anonymousAuthor(), 5, NOW))));

        String json = body("/api/recipes/" + ID + "/ratings");
        assertNoRealName(json);
        assertThat(json).contains("\"username\":null");
    }

    @Test
    void reactions_showUsernameOnly() throws Exception {
        when(reactionService.getForComment(any(), eq(ID), any())).thenReturn(new PageImpl<>(List.of(
                new CommentReactionDisplayDto(anonymousAuthor(), true, NOW))));

        String json = body("/api/comments/" + ID + "/reactions");
        assertNoRealName(json);
        assertThat(json).contains("\"username\":null");
    }

    @Test
    void posts_showAuthorUsernameOnly() throws Exception {
        when(postService.get(any(), eq(ID))).thenReturn(post(anonymousAuthor()));
        when(feedService.page(any(), any(), any(), anyBoolean()))
                .thenReturn(new FeedPageDto(List.of(post(ana()), post(anonymousAuthor())), null, NOW));
        when(engagementService.profilePosts(any(), eq(ID), any()))
                .thenReturn(new PageImpl<>(List.of(post(anonymousAuthor())), PageRequest.of(0, 12), 1));

        String single = body("/api/posts/" + ID);
        assertNoRealName(single);
        assertThat(single).contains("\"authorUsername\":null").doesNotContain("authorName");
        String feed = body("/api/posts/feed");
        assertNoRealName(feed);
        assertThat(feed).contains("\"authorUsername\":\"ana\"", "\"authorUsername\":null")
                .doesNotContain("authorName");
        String profile = body("/api/users/" + ID + "/posts");
        assertNoRealName(profile);
        assertThat(profile).contains("\"authorUsername\":null");
    }

    @Test
    void publicProfile_showsUsernameOnly() throws Exception {
        when(userService.getById(any(), eq(ID))).thenReturn(ProfileDto.of(person(null, null), AVATARS));

        String json = body("/api/users/" + ID);
        assertNoRealName(json);
        assertThat(json).contains("\"username\":null", "\"followerCount\":0", "\"blockedByMe\":false");
    }
}
