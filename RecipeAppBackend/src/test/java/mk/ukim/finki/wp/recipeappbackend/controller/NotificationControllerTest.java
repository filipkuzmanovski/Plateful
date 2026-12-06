package mk.ukim.finki.wp.recipeappbackend.controller;

import mk.ukim.finki.wp.recipeappbackend.config.SecurityConfig;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.NotificationActorDto;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.NotificationDto;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.NotificationPageDto;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.NotificationTargetDto;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.NotificationTargetDto.Kind;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.UnreadCountDto;
import mk.ukim.finki.wp.recipeappbackend.model.entities.NotificationType;
import mk.ukim.finki.wp.recipeappbackend.notification.NotificationService;
import mk.ukim.finki.wp.recipeappbackend.security.MfaFactorLookup;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(NotificationController.class)
@Import(SecurityConfig.class)
class NotificationControllerTest {

    @Autowired
    MockMvc mockMvc;

    @MockitoBean
    NotificationService notificationService;
    @MockitoBean
    JwtDecoder jwtDecoder; // satisfies SecurityConfig's resource-server wiring
    @MockitoBean
    MfaFactorLookup mfaFactorLookup; // SecurityConfig's MFA filter

    private static final UUID USER_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID ACTOR_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID RECIPE_ID = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private static final UUID COMMENT_ID = UUID.fromString("44444444-4444-4444-4444-444444444444");
    private static final UUID N1 = UUID.fromString("55555555-5555-5555-5555-555555555555");
    private static final UUID N2 = UUID.fromString("66666666-6666-6666-6666-666666666666");
    private static final Instant AT = Instant.parse("2026-12-06T10:15:30.123456Z");

    private static RequestPostProcessor authed() {
        return jwt().jwt(j -> j.subject(USER_ID.toString()));
    }

    @Test
    void listRequiresSignIn() throws Exception {
        mockMvc.perform(get("/api/notifications")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/notifications/unread-count")).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/notifications/read").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"upTo\":\"2026-12-06T10:15:30Z\"}"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(notificationService);
    }

    @Test
    void listShape() throws Exception {
        NotificationActorDto actor = new NotificationActorDto(ACTOR_ID, "ana", "https://x/avatars/a.webp");
        when(notificationService.list(USER_ID, 1)).thenReturn(new NotificationPageDto(List.of(
                new NotificationDto(N1, NotificationType.RECIPE_COMMENT, AT, false, actor, 0,
                        new NotificationTargetDto(Kind.RECIPE, RECIPE_ID, "Soup", COMMENT_ID, "So good")),
                new NotificationDto(N2, NotificationType.FOLLOW, AT, true,
                        new NotificationActorDto(ACTOR_ID, null, null), 0,
                        new NotificationTargetDto(Kind.USER, ACTOR_ID, null, null, null))), true));

        mockMvc.perform(get("/api/notifications?page=1&size=500").with(authed()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hasMore").value(true))
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].id").value(N1.toString()))
                .andExpect(jsonPath("$.items[0].type").value("RECIPE_COMMENT"))
                .andExpect(jsonPath("$.items[0].createdAt").value("2026-12-06T10:15:30.123456Z"))
                .andExpect(jsonPath("$.items[0].read").value(false))
                .andExpect(jsonPath("$.items[0].actor.id").value(ACTOR_ID.toString()))
                .andExpect(jsonPath("$.items[0].actor.username").value("ana"))
                .andExpect(jsonPath("$.items[0].actor.avatarUrl").value("https://x/avatars/a.webp"))
                .andExpect(jsonPath("$.items[0].actor.firstName").doesNotExist())
                .andExpect(jsonPath("$.items[0].actor.lastName").doesNotExist())
                .andExpect(jsonPath("$.items[0].othersCount").value(0))
                .andExpect(jsonPath("$.items[0].target.kind").value("RECIPE"))
                .andExpect(jsonPath("$.items[0].target.id").value(RECIPE_ID.toString()))
                .andExpect(jsonPath("$.items[0].target.title").value("Soup"))
                .andExpect(jsonPath("$.items[0].target.commentId").value(COMMENT_ID.toString()))
                .andExpect(jsonPath("$.items[0].target.excerpt").value("So good"))
                // a person with no username: the key is there, null; target fields that do not apply are left out
                .andExpect(jsonPath("$.items[1].read").value(true))
                .andExpect(jsonPath("$.items[1].actor.username").isEmpty())
                .andExpect(jsonPath("$.items[1].actor.avatarUrl").isEmpty())
                .andExpect(jsonPath("$.items[1].target.kind").value("USER"))
                .andExpect(jsonPath("$.items[1].target.id").value(ACTOR_ID.toString()))
                .andExpect(jsonPath("$.items[1].target.title").doesNotExist())
                .andExpect(jsonPath("$.items[1].target.commentId").doesNotExist())
                .andExpect(jsonPath("$.items[1].target.excerpt").doesNotExist())
                .andExpect(jsonPath("$..firstName").isEmpty())
                .andExpect(jsonPath("$..lastName").isEmpty());
    }

    @Test
    void listDefaultsToPageZero() throws Exception {
        when(notificationService.list(USER_ID, 0)).thenReturn(new NotificationPageDto(List.of(), false));

        mockMvc.perform(get("/api/notifications").with(authed()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(0))
                .andExpect(jsonPath("$.hasMore").value(false));
    }

    // The controller never consults UsernameGuard, so someone who has not picked a username yet gets the count.
    @Test
    void unreadCountWithoutUsername() throws Exception {
        when(notificationService.unreadCount(USER_ID)).thenReturn(new UnreadCountDto(3));

        mockMvc.perform(get("/api/notifications/unread-count").with(authed()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.count").value(3));
    }

    @Test
    void markReadReturns204() throws Exception {
        mockMvc.perform(post("/api/notifications/read").with(authed()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"upTo\":\"2026-12-06T10:15:30.123456Z\"}"))
                .andExpect(status().isNoContent());

        verify(notificationService).markRead(USER_ID, AT);
    }

    @Test
    void markReadNeedsUpTo() throws Exception {
        mockMvc.perform(post("/api/notifications/read").with(authed()).contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/notifications/read").with(authed()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"upTo\":\"yesterday\"}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/notifications/read").with(authed()))
                .andExpect(status().isBadRequest());

        verify(notificationService, never()).markRead(any(), any());
        verify(notificationService, never()).list(any(), anyInt());
    }
}
