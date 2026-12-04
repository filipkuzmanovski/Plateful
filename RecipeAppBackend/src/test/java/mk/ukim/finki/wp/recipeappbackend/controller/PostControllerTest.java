package mk.ukim.finki.wp.recipeappbackend.controller;

import mk.ukim.finki.wp.recipeappbackend.config.SecurityConfig;
import mk.ukim.finki.wp.recipeappbackend.exception.PostException;
import mk.ukim.finki.wp.recipeappbackend.exception.PostUnavailableException;
import mk.ukim.finki.wp.recipeappbackend.model.createDTO.PostCreateDto;
import mk.ukim.finki.wp.recipeappbackend.model.createDTO.RecipeVideoCreateDto;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.CanPostDto;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.PostDto;
import mk.ukim.finki.wp.recipeappbackend.security.MfaFactorLookup;
import mk.ukim.finki.wp.recipeappbackend.service.FeedService;
import mk.ukim.finki.wp.recipeappbackend.service.PostService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.time.OffsetDateTime;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(PostController.class)
@Import(SecurityConfig.class)
class PostControllerTest {

    @Autowired
    MockMvc mockMvc;

    @MockitoBean
    PostService postService;
    @MockitoBean
    FeedService feedService;
    @MockitoBean
    JwtDecoder jwtDecoder;
    @MockitoBean
    MfaFactorLookup mfaFactorLookup;

    private static final UUID USER_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID POST_ID = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private static final String BODY = "{\"caption\":\"yum\",\"video\":{\"path\":\"" + USER_ID
            + "/aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa.mp4\",\"posterPath\":\"" + USER_ID
            + "/aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa.jpg\",\"durationSeconds\":30}}";

    private static RequestPostProcessor authed() {
        return jwt().jwt(j -> j.subject(USER_ID.toString()).claim("aal", "aal1"));
    }

    private static PostDto dto() {
        return new PostDto(POST_ID, "yum", "v", "p", 30, USER_ID, "ana", null, OffsetDateTime.now(),
                0, 0, false, false, null, null, true, false, false);
    }

    @Test
    void create_signedOut_is401() throws Exception {
        mockMvc.perform(post("/api/posts").contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(postService);
    }

    @Test
    void create_returns201() throws Exception {
        when(postService.create(eq(USER_ID), any(PostCreateDto.class))).thenReturn(dto());

        mockMvc.perform(post("/api/posts").with(authed()).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(POST_ID.toString()))
                .andExpect(jsonPath("$.mine").value(true))
                .andExpect(jsonPath("$.authorFollowedByMe").value(false));

        verify(postService).create(USER_ID, new PostCreateDto("yum", null, new RecipeVideoCreateDto(
                USER_ID + "/aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa.mp4",
                USER_ID + "/aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa.jpg", 30)));
    }

    @Test
    void create_withoutVideo_is400() throws Exception {
        mockMvc.perform(post("/api/posts").with(authed()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"caption\":\"x\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void storageFull_is507WithCode() throws Exception {
        when(postService.create(any(), any())).thenThrow(PostException.storageFull());

        mockMvc.perform(post("/api/posts").with(authed()).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().is(507))
                .andExpect(jsonPath("$.code").value("storage_full"))
                .andExpect(jsonPath("$.detail").value("Posting is paused while we free up space."));
    }

    @Test
    void postLimit_is429WithCode() throws Exception {
        when(postService.create(any(), any())).thenThrow(PostException.limit());

        mockMvc.perform(post("/api/posts").with(authed()).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("post_limit"))
                .andExpect(jsonPath("$.detail").value("You've posted 5 times today. You can post again tomorrow."));
    }

    @Test
    void invalidPostAndRecipe_are400WithCodes() throws Exception {
        when(postService.create(any(), any())).thenThrow(PostException.invalid("Captions can be up to 300 characters."));
        mockMvc.perform(post("/api/posts").with(authed()).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("invalid_post"));

        doThrow(PostException.invalidRecipe()).when(postService).create(any(), any());
        mockMvc.perform(post("/api/posts").with(authed()).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("invalid_recipe"));
    }

    @Test
    void get_signedOut_isAllowed() throws Exception {
        when(postService.get(isNull(), eq(POST_ID))).thenReturn(dto());

        mockMvc.perform(get("/api/posts/" + POST_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(POST_ID.toString()));
    }

    @Test
    void get_signedIn_passesTheViewer() throws Exception {
        when(postService.get(USER_ID, POST_ID)).thenReturn(dto());

        mockMvc.perform(get("/api/posts/" + POST_ID).with(authed()))
                .andExpect(status().isOk());
    }

    @Test
    void hidden_is404Unavailable() throws Exception {
        when(postService.get(any(), eq(POST_ID))).thenThrow(new PostUnavailableException());

        mockMvc.perform(get("/api/posts/" + POST_ID))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("unavailable"))
                .andExpect(jsonPath("$.detail").value("This post is no longer available."));
    }

    @Test
    void canPost_needsSignIn_andAnswers() throws Exception {
        mockMvc.perform(get("/api/posts/can-post")).andExpect(status().isUnauthorized());

        when(postService.canPost(USER_ID)).thenReturn(new CanPostDto(false, "post_limit"));
        mockMvc.perform(get("/api/posts/can-post").with(authed()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.allowed").value(false))
                .andExpect(jsonPath("$.reason").value("post_limit"));
    }

    @Test
    void update_passesTheUserAndBody() throws Exception {
        when(postService.update(eq(USER_ID), eq(POST_ID), any())).thenReturn(dto());

        mockMvc.perform(put("/api/posts/" + POST_ID).with(authed()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"caption\":\"new\"}"))
                .andExpect(status().isOk());

        mockMvc.perform(put("/api/posts/" + POST_ID).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void delete_is204_andNeedsSignIn() throws Exception {
        mockMvc.perform(delete("/api/posts/" + POST_ID).with(authed())).andExpect(status().isNoContent());
        verify(postService).delete(USER_ID, POST_ID);

        mockMvc.perform(delete("/api/posts/" + POST_ID)).andExpect(status().isUnauthorized());
    }

    @Test
    void feed_isPublic_andPassesSessionAndCursor() throws Exception {
        OffsetDateTime session = OffsetDateTime.parse("2026-11-08T12:00:00Z");
        when(feedService.page(isNull(), eq(session), eq("abc"), eq(false)))
                .thenReturn(new mk.ukim.finki.wp.recipeappbackend.model.displayDTO.FeedPageDto(
                        java.util.List.of(dto()), "next", session));

        mockMvc.perform(get("/api/posts/feed").param("session", "2026-11-08T12:00:00Z").param("cursor", "abc"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(POST_ID.toString()))
                .andExpect(jsonPath("$.nextCursor").value("next"))
                .andExpect(jsonPath("$.session").exists());
    }

    @Test
    void feed_withoutSession_passesNullSoTheServerAnchorsIt() throws Exception {
        when(feedService.page(isNull(), isNull(), isNull(), eq(false)))
                .thenReturn(new mk.ukim.finki.wp.recipeappbackend.model.displayDTO.FeedPageDto(
                        java.util.List.of(), null, OffsetDateTime.parse("2026-11-08T12:00:00Z")));

        mockMvc.perform(get("/api/posts/feed")).andExpect(status().isOk())
                .andExpect(jsonPath("$.session").exists());
    }

    @Test
    void feed_badCursor_is400() throws Exception {
        when(feedService.page(any(), any(), eq("zzz"), anyBoolean())).thenThrow(PostException.invalid("Bad cursor."));

        mockMvc.perform(get("/api/posts/feed").param("cursor", "zzz")).andExpect(status().isBadRequest());
    }

    @Test
    void feed_followingSignedOut_is401_andNeverReachesTheService() throws Exception {
        mockMvc.perform(get("/api/posts/feed").param("following", "true")).andExpect(status().isUnauthorized());
        verifyNoInteractions(feedService);
    }

    @Test
    void feed_followingFalseSignedOut_is200() throws Exception {
        when(feedService.page(isNull(), isNull(), isNull(), eq(false)))
                .thenReturn(new mk.ukim.finki.wp.recipeappbackend.model.displayDTO.FeedPageDto(
                        java.util.List.of(), null, OffsetDateTime.parse("2026-11-08T12:00:00Z")));

        mockMvc.perform(get("/api/posts/feed").param("following", "false")).andExpect(status().isOk());
    }

    @Test
    void feed_followingSignedIn_passesTheViewer() throws Exception {
        when(feedService.page(eq(USER_ID), isNull(), isNull(), eq(true)))
                .thenReturn(new mk.ukim.finki.wp.recipeappbackend.model.displayDTO.FeedPageDto(
                        java.util.List.of(), null, OffsetDateTime.parse("2026-11-08T12:00:00Z")));

        mockMvc.perform(get("/api/posts/feed").param("following", "true").with(authed()))
                .andExpect(status().isOk());
    }
}
