package mk.ukim.finki.wp.recipeappbackend.controller;

import mk.ukim.finki.wp.recipeappbackend.config.SecurityConfig;
import mk.ukim.finki.wp.recipeappbackend.exception.FollowException;
import mk.ukim.finki.wp.recipeappbackend.exception.ResourceNotFoundException;
import mk.ukim.finki.wp.recipeappbackend.exception.UsernameRequiredException;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.UserDisplayDto;
import mk.ukim.finki.wp.recipeappbackend.security.MfaFactorLookup;
import mk.ukim.finki.wp.recipeappbackend.service.FollowService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.util.List;
import java.util.UUID;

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

@WebMvcTest(FollowController.class)
@Import(SecurityConfig.class)
class FollowControllerTest {

    @Autowired
    MockMvc mockMvc;

    @MockitoBean
    FollowService followService;
    @MockitoBean
    JwtDecoder jwtDecoder; // satisfies SecurityConfig's resource-server wiring
    @MockitoBean
    MfaFactorLookup mfaFactorLookup; // SecurityConfig's MFA filter

    private static final UUID USER_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID OTHER_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");

    private static RequestPostProcessor authed() {
        return jwt().jwt(j -> j.subject(USER_ID.toString()));
    }

    @Test
    void putFollowFollowsWithTheJwtIdentity() throws Exception {
        mockMvc.perform(put("/api/users/" + OTHER_ID + "/follow").with(authed()))
                .andExpect(status().isNoContent());

        verify(followService).follow(USER_ID, OTHER_ID);
    }

    @Test
    void deleteFollowUnfollows() throws Exception {
        mockMvc.perform(delete("/api/users/" + OTHER_ID + "/follow").with(authed()))
                .andExpect(status().isNoContent());

        verify(followService).unfollow(USER_ID, OTHER_ID);
    }

    @Test
    void followingYourselfAnswers400WithItsCode() throws Exception {
        doThrow(FollowException.invalidFollow()).when(followService).follow(USER_ID, USER_ID);

        mockMvc.perform(put("/api/users/" + USER_ID + "/follow").with(authed()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("invalid_follow"));
    }

    @Test
    void followLimitAnswers429() throws Exception {
        doThrow(FollowException.limit()).when(followService).follow(USER_ID, OTHER_ID);

        mockMvc.perform(put("/api/users/" + OTHER_ID + "/follow").with(authed()))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("follow_limit"))
                .andExpect(jsonPath("$.detail").value("You've followed a lot of people today. Try again tomorrow."));
    }

    @Test
    void followingAcrossABlockAnswers404() throws Exception {
        doThrow(new ResourceNotFoundException("User", OTHER_ID)).when(followService).follow(USER_ID, OTHER_ID);

        mockMvc.perform(put("/api/users/" + OTHER_ID + "/follow").with(authed()))
                .andExpect(status().isNotFound());
    }

    @Test
    void followWithoutAUsernameAnswers403() throws Exception {
        doThrow(new UsernameRequiredException()).when(followService).follow(USER_ID, OTHER_ID);

        mockMvc.perform(put("/api/users/" + OTHER_ID + "/follow").with(authed()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("username_required"));
    }

    @Test
    void followersAreListedTwentyAPageStartingAtPageZero() throws Exception {
        when(followService.followers(USER_ID, PageRequest.of(0, 20)))
                .thenReturn(new PageImpl<>(List.of(new UserDisplayDto(OTHER_ID, "bob", null)), PageRequest.of(0, 20), 1));

        mockMvc.perform(get("/api/users/me/followers").with(authed()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].id").value(OTHER_ID.toString()))
                .andExpect(jsonPath("$.content[0].username").value("bob"))
                .andExpect(jsonPath("$.content[0].firstName").doesNotExist());
    }

    @Test
    void followingHonoursThePageParamButNotASizeParam() throws Exception {
        when(followService.following(USER_ID, PageRequest.of(2, 20)))
                .thenReturn(new PageImpl<>(List.of(), PageRequest.of(2, 20), 40));

        mockMvc.perform(get("/api/users/me/following?page=2&size=500").with(authed()))
                .andExpect(status().isOk());

        verify(followService).following(USER_ID, PageRequest.of(2, 20));
    }

    @Test
    void aNegativePageIsTreatedAsTheFirst() throws Exception {
        when(followService.followers(USER_ID, PageRequest.of(0, 20)))
                .thenReturn(new PageImpl<>(List.of(), PageRequest.of(0, 20), 0));

        mockMvc.perform(get("/api/users/me/followers?page=-3").with(authed()))
                .andExpect(status().isOk());
    }

    @Test
    void everythingNeedsASignedInUser() throws Exception {
        mockMvc.perform(put("/api/users/" + OTHER_ID + "/follow")).andExpect(status().isUnauthorized());
        mockMvc.perform(delete("/api/users/" + OTHER_ID + "/follow")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/users/me/followers")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/users/me/following")).andExpect(status().isUnauthorized());
        verifyNoInteractions(followService);
    }
}
