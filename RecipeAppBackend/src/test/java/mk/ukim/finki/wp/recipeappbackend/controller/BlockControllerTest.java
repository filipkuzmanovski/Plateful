package mk.ukim.finki.wp.recipeappbackend.controller;

import mk.ukim.finki.wp.recipeappbackend.config.SecurityConfig;
import mk.ukim.finki.wp.recipeappbackend.exception.FollowException;
import mk.ukim.finki.wp.recipeappbackend.exception.ResourceNotFoundException;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.UserDisplayDto;
import mk.ukim.finki.wp.recipeappbackend.security.MfaFactorLookup;
import mk.ukim.finki.wp.recipeappbackend.service.BlockService;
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

@WebMvcTest(BlockController.class)
@Import(SecurityConfig.class)
class BlockControllerTest {

    @Autowired
    MockMvc mockMvc;

    @MockitoBean
    BlockService blockService;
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
    void putBlockBlocksWithTheJwtIdentity() throws Exception {
        mockMvc.perform(put("/api/users/" + OTHER_ID + "/block").with(authed()))
                .andExpect(status().isNoContent());

        verify(blockService).block(USER_ID, OTHER_ID);
    }

    @Test
    void deleteBlockUnblocks() throws Exception {
        mockMvc.perform(delete("/api/users/" + OTHER_ID + "/block").with(authed()))
                .andExpect(status().isNoContent());

        verify(blockService).unblock(USER_ID, OTHER_ID);
    }

    @Test
    void blockingYourselfAnswers400WithItsCode() throws Exception {
        doThrow(FollowException.invalidBlock()).when(blockService).block(USER_ID, USER_ID);

        mockMvc.perform(put("/api/users/" + USER_ID + "/block").with(authed()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("invalid_block"));
    }

    @Test
    void blockingAnUnknownUserAnswers404() throws Exception {
        doThrow(new ResourceNotFoundException("User", OTHER_ID)).when(blockService).block(USER_ID, OTHER_ID);

        mockMvc.perform(put("/api/users/" + OTHER_ID + "/block").with(authed()))
                .andExpect(status().isNotFound());
    }

    @Test
    void blockedListIsTwentyAPage() throws Exception {
        when(blockService.blocked(USER_ID, PageRequest.of(1, 20)))
                .thenReturn(new PageImpl<>(List.of(new UserDisplayDto(OTHER_ID, "bob", null)), PageRequest.of(1, 20), 21));

        mockMvc.perform(get("/api/users/me/blocked?page=1&size=500").with(authed()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].username").value("bob"))
                .andExpect(jsonPath("$.content[0].lastName").doesNotExist());
    }

    @Test
    void everythingNeedsASignedInUser() throws Exception {
        mockMvc.perform(put("/api/users/" + OTHER_ID + "/block")).andExpect(status().isUnauthorized());
        mockMvc.perform(delete("/api/users/" + OTHER_ID + "/block")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/users/me/blocked")).andExpect(status().isUnauthorized());
        verifyNoInteractions(blockService);
    }
}
