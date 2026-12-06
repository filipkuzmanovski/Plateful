package mk.ukim.finki.wp.recipeappbackend.controller;

import mk.ukim.finki.wp.recipeappbackend.config.SecurityConfig;
import mk.ukim.finki.wp.recipeappbackend.security.MfaFactorLookup;
import mk.ukim.finki.wp.recipeappbackend.exception.InvalidUsernameException;
import mk.ukim.finki.wp.recipeappbackend.exception.ResourceNotFoundException;
import mk.ukim.finki.wp.recipeappbackend.model.createDTO.UserCreateDto;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.MyProfileDto;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.ProfileDto;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.UsernameAvailabilityDto;
import mk.ukim.finki.wp.recipeappbackend.exception.InvalidAvatarException;
import mk.ukim.finki.wp.recipeappbackend.exception.UsernameRequiredException;
import mk.ukim.finki.wp.recipeappbackend.service.AvatarService;
import mk.ukim.finki.wp.recipeappbackend.service.RecipeService;
import mk.ukim.finki.wp.recipeappbackend.service.UserService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.Page;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(UserController.class)
@Import(SecurityConfig.class)
class UserControllerTest {

    @Autowired
    MockMvc mockMvc;

    @MockitoBean
    UserService userService;
    @MockitoBean
    RecipeService recipeService;
    @MockitoBean
    AvatarService avatarService;
    @MockitoBean
    JwtDecoder jwtDecoder; // satisfies SecurityConfig's resource-server wiring
    @MockitoBean
    MfaFactorLookup mfaFactorLookup; // SecurityConfig's MFA filter; the default false keeps these tests unaffected

    private static final UUID USER_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");

    private static RequestPostProcessor authed() {
        return jwt().jwt(j -> j.subject(USER_ID.toString()).claim("email", "jane@example.com"));
    }

    @Test
    void postMe_passesJwtIdentityToService() throws Exception {
        when(userService.getOrCreate(eq(USER_ID), eq("jane@example.com"), any()))
                .thenReturn(new MyProfileDto(USER_ID, "Jane", "Doe", "jane", null, false, 0, false));

        mockMvc.perform(post("/api/users/me")
                        .with(authed())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"firstName\":\"Jane\",\"lastName\":\"Doe\",\"username\":\"jane\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(USER_ID.toString()))
                .andExpect(jsonPath("$.firstName").value("Jane"));

        // identity came from the JWT, names from the body — the core contract
        verify(userService).getOrCreate(USER_ID, "jane@example.com", new UserCreateDto("Jane", "Doe", "jane"));
    }

    @Test
    void postMe_withoutToken_is401() throws Exception {
        mockMvc.perform(post("/api/users/me")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"firstName\":\"Jane\",\"lastName\":\"Doe\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void postMe_blankFirstName_is400WithFieldError() throws Exception {
        mockMvc.perform(post("/api/users/me")
                        .with(authed())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"firstName\":\"\",\"lastName\":\"Doe\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.firstName").exists());
    }

    @Test
    void getMe_notProvisioned_is404ProblemDetail() throws Exception {
        when(userService.myProfile(USER_ID)).thenThrow(new ResourceNotFoundException("User", USER_ID));

        mockMvc.perform(get("/api/users/me").with(authed()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("User with id " + USER_ID + " not found"));
    }

    @Test
    void getMe_withoutToken_is401() throws Exception {
        mockMvc.perform(get("/api/users/me"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void putMe_updatesNames() throws Exception {
        when(userService.updateProfile(eq(USER_ID), any()))
                .thenReturn(new MyProfileDto(USER_ID, "Janet", "Doe", "janet", null, false, 0, false));

        mockMvc.perform(put("/api/users/me")
                        .with(authed())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"firstName\":\"Janet\",\"lastName\":\"Doe\",\"username\":\"janet\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.firstName").value("Janet"))
                .andExpect(jsonPath("$.username").value("janet"));
    }

    @Test
    void myProfileIncludesIsAdminAndRejectedCount() throws Exception {
        when(userService.myProfile(USER_ID)).thenReturn(new MyProfileDto(USER_ID, "Jane", "Doe", "jane", null, false, 0, false));

        mockMvc.perform(get("/api/users/me").with(authed()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(USER_ID.toString()))
                .andExpect(jsonPath("$.isAdmin").value(false))
                .andExpect(jsonPath("$.admin").doesNotExist())
                .andExpect(jsonPath("$.rejectedCount").value(0));
    }

    @Test
    void myProfileIncludesHasPreferences() throws Exception {
        when(userService.myProfile(USER_ID)).thenReturn(new MyProfileDto(USER_ID, "Jane", "Doe", "jane", null, false, 0, true));

        mockMvc.perform(get("/api/users/me").with(authed()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hasPreferences").value(true));
    }

    @Test
    void myProfileReportsNoPreferencesYet() throws Exception {
        when(userService.myProfile(USER_ID)).thenReturn(new MyProfileDto(USER_ID, "Jane", "Doe", "jane", null, false, 0, false));

        mockMvc.perform(get("/api/users/me").with(authed()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hasPreferences").value(false));
    }

    @Test
    void updateMyProfileIgnoresIsAdmin() throws Exception {
        when(userService.updateProfile(eq(USER_ID), any()))
                .thenReturn(new MyProfileDto(USER_ID, "Janet", "Doe", "janet", null, false, 0, false));

        mockMvc.perform(put("/api/users/me")
                        .with(authed())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"firstName\":\"Janet\",\"lastName\":\"Doe\",\"isAdmin\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.isAdmin").value(false));

        // the flag in the body never reaches the service: its only inputs are the id and the DTO
        verify(userService).updateProfile(USER_ID, new UserCreateDto("Janet", "Doe", null));
        verifyNoMoreInteractions(userService);
    }

    @Test
    void usernameAvailable_withoutToken_is401() throws Exception {
        mockMvc.perform(get("/api/users/username-available").param("username", "x"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void usernameAvailable_authenticated_returnsAvailabilityAndReason() throws Exception {
        when(userService.checkAvailable("ana")).thenReturn(new UsernameAvailabilityDto(false, "taken"));

        mockMvc.perform(get("/api/users/username-available").param("username", "ana").with(authed()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.available").value(false))
                .andExpect(jsonPath("$.reason").value("taken"));
    }

    @Test
    void putMe_invalidUsername_is400WithCodeAndReason() throws Exception {
        when(userService.updateProfile(eq(USER_ID), any())).thenThrow(new InvalidUsernameException("taken"));

        mockMvc.perform(put("/api/users/me")
                        .with(authed())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"firstName\":\"Janet\",\"lastName\":\"Doe\",\"username\":\"ana\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("invalid_username"))
                .andExpect(jsonPath("$.reason").value("taken"))
                .andExpect(jsonPath("$.detail").value("That username is taken."));
    }

    @Test
    void getPublicProfile_anonymous_is200() throws Exception {
        UUID otherId = UUID.randomUUID();
        when(userService.getById(any(), eq(otherId))).thenReturn(new ProfileDto(otherId, "bob", null, 0, 0, false, false));

        mockMvc.perform(get("/api/users/" + otherId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value("bob"))
                .andExpect(jsonPath("$.firstName").doesNotExist());
    }

    @Test
    void getUserRecipes_anonymous_is200() throws Exception {
        UUID otherId = UUID.randomUUID();
        when(recipeService.getByAuthor(eq(otherId), isNull(), any())).thenReturn(Page.empty());

        mockMvc.perform(get("/api/users/" + otherId + "/recipes"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isArray());
    }

    @Test
    void getUserRecipes_withToken_passesViewerToService() throws Exception {
        UUID otherId = UUID.randomUUID();
        when(recipeService.getByAuthor(eq(otherId), eq(USER_ID), any())).thenReturn(Page.empty());

        mockMvc.perform(get("/api/users/" + otherId + "/recipes").with(authed()))
                .andExpect(status().isOk());

        verify(recipeService).getByAuthor(eq(otherId), eq(USER_ID), any());
    }

    @Test
    void putAvatar_passesPathAndReturnsProfile() throws Exception {
        when(avatarService.set(USER_ID, "p/a.webp"))
                .thenReturn(new MyProfileDto(USER_ID, "Jane", "Doe", "jane", "https://x/avatars/p/a.webp", false, 0, false));

        mockMvc.perform(put("/api/users/me/avatar").with(authed())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"path\":\"p/a.webp\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.avatarUrl").value("https://x/avatars/p/a.webp"));
    }

    @Test
    void putAvatar_invalid_is400WithCode() throws Exception {
        when(avatarService.set(eq(USER_ID), any())).thenThrow(new InvalidAvatarException("Pick a photo you uploaded."));

        mockMvc.perform(put("/api/users/me/avatar").with(authed())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"path\":\"nope\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("invalid_avatar"));
    }

    @Test
    void putAvatar_noUsername_is403WithCode() throws Exception {
        when(avatarService.set(eq(USER_ID), any())).thenThrow(new UsernameRequiredException());

        mockMvc.perform(put("/api/users/me/avatar").with(authed())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"path\":\"p/a.webp\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("username_required"))
                .andExpect(jsonPath("$.detail").value("Pick a username first."));
    }

    @Test
    void deleteAvatar_returnsProfile() throws Exception {
        when(avatarService.remove(USER_ID))
                .thenReturn(new MyProfileDto(USER_ID, "Jane", "Doe", "jane", null, false, 0, false));

        mockMvc.perform(delete("/api/users/me/avatar").with(authed()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.avatarUrl").doesNotExist());
    }

    @Test
    void avatarEndpoints_withoutToken_are401() throws Exception {
        mockMvc.perform(put("/api/users/me/avatar").contentType(MediaType.APPLICATION_JSON)
                .content("{\"path\":\"p/a.webp\"}")).andExpect(status().isUnauthorized());
        mockMvc.perform(delete("/api/users/me/avatar")).andExpect(status().isUnauthorized());
    }

    @Test
    void searchIsPublic_andPassesTheViewerAndQuery() throws Exception {
        UUID found = UUID.fromString("33333333-3333-3333-3333-333333333333");
        when(userService.search(null, "fil")).thenReturn(java.util.List.of(
                new mk.ukim.finki.wp.recipeappbackend.model.displayDTO.UserSearchResultDto(found, "Filip", null, 3)));

        mockMvc.perform(get("/api/users/search").param("q", "fil"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(found.toString()))
                .andExpect(jsonPath("$[0].username").value("Filip"))
                .andExpect(jsonPath("$[0].followerCount").value(3))
                .andExpect(jsonPath("$[0].firstName").doesNotExist());
    }

    @Test
    void searchSignedIn_passesTheJwtViewer() throws Exception {
        mockMvc.perform(get("/api/users/search").param("q", "fil").with(authed()))
                .andExpect(status().isOk());

        verify(userService).search(USER_ID, "fil");
    }

    @Test
    void searchWithAnEmptyOrTooLongQuery_answers400() throws Exception {
        for (String q : new String[]{"", "   ", "a".repeat(21)}) {
            when(userService.search(null, q)).thenThrow(new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.BAD_REQUEST, "Search for 1 to 20 characters."));

            mockMvc.perform(get("/api/users/search").param("q", q))
                    .andExpect(status().isBadRequest());
        }
    }
}
