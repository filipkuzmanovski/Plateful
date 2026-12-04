package mk.ukim.finki.wp.recipeappbackend.controller;

import mk.ukim.finki.wp.recipeappbackend.config.SecurityConfig;
import mk.ukim.finki.wp.recipeappbackend.exception.PostUnavailableException;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.PostDto;
import mk.ukim.finki.wp.recipeappbackend.security.MfaFactorLookup;
import mk.ukim.finki.wp.recipeappbackend.service.PostEngagementService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(PostEngagementController.class)
@Import(SecurityConfig.class)
class PostEngagementControllerTest {

    @Autowired
    MockMvc mockMvc;

    @MockitoBean
    PostEngagementService engagement;
    @MockitoBean
    JwtDecoder jwtDecoder;
    @MockitoBean
    MfaFactorLookup mfaFactorLookup;

    private static final UUID USER_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID POST_ID = UUID.fromString("33333333-3333-3333-3333-333333333333");

    private static RequestPostProcessor authed() {
        return jwt().jwt(j -> j.subject(USER_ID.toString()).claim("aal", "aal1"));
    }

    private static PostDto dto() {
        return new PostDto(POST_ID, "yum", "v", "p", 30, USER_ID, "ana", null, OffsetDateTime.now(),
                0, 0, false, false, null, null, true, false, false);
    }

    @Test
    void like_signedOut_is401() throws Exception {
        mockMvc.perform(put("/api/posts/" + POST_ID + "/like")).andExpect(status().isUnauthorized());
        mockMvc.perform(put("/api/posts/" + POST_ID + "/view")).andExpect(status().isUnauthorized());
        mockMvc.perform(delete("/api/posts/" + POST_ID + "/save")).andExpect(status().isUnauthorized());

        verifyNoInteractions(engagement);
    }

    @Test
    void likeSaveAndView_return204() throws Exception {
        mockMvc.perform(put("/api/posts/" + POST_ID + "/like").with(authed())).andExpect(status().isNoContent());
        mockMvc.perform(delete("/api/posts/" + POST_ID + "/like").with(authed())).andExpect(status().isNoContent());
        mockMvc.perform(put("/api/posts/" + POST_ID + "/save").with(authed())).andExpect(status().isNoContent());
        mockMvc.perform(delete("/api/posts/" + POST_ID + "/save").with(authed())).andExpect(status().isNoContent());
        mockMvc.perform(put("/api/posts/" + POST_ID + "/view").with(authed())).andExpect(status().isNoContent());

        verify(engagement).like(USER_ID, POST_ID);
        verify(engagement).unlike(USER_ID, POST_ID);
        verify(engagement).save(USER_ID, POST_ID);
        verify(engagement).unsave(USER_ID, POST_ID);
        verify(engagement).view(USER_ID, POST_ID);
    }

    @Test
    void like_hiddenPost_is404() throws Exception {
        doThrow(new PostUnavailableException()).when(engagement).like(USER_ID, POST_ID);

        mockMvc.perform(put("/api/posts/" + POST_ID + "/like").with(authed())).andExpect(status().isNotFound());
    }

    @Test
    void savedPosts_returnsPage() throws Exception {
        when(engagement.savedPosts(eq(USER_ID), any()))
                .thenReturn(new PageImpl<>(List.of(dto()), PageRequest.of(0, 20), 1));

        mockMvc.perform(get("/api/users/me/saved-posts").with(authed()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].id").value(POST_ID.toString()));
    }

    @Test
    void savedPosts_signedOut_is401() throws Exception {
        mockMvc.perform(get("/api/users/me/saved-posts")).andExpect(status().isUnauthorized());

        verifyNoInteractions(engagement);
    }

    @Test
    void profilePosts_isPublic_andPagesByTwelve() throws Exception {
        when(engagement.profilePosts(isNull(), eq(USER_ID), any()))
                .thenReturn(new PageImpl<>(List.of(dto()), PageRequest.of(0, 12), 1));

        mockMvc.perform(get("/api/users/" + USER_ID + "/posts"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].id").value(POST_ID.toString()));

        ArgumentCaptor<Pageable> captor = ArgumentCaptor.forClass(Pageable.class);
        verify(engagement).profilePosts(isNull(), eq(USER_ID), captor.capture());
        assertThat(captor.getValue().getPageSize()).isEqualTo(12);
    }
}
