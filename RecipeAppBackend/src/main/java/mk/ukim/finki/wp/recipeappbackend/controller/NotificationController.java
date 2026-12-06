package mk.ukim.finki.wp.recipeappbackend.controller;

import jakarta.validation.Valid;
import mk.ukim.finki.wp.recipeappbackend.model.createDTO.MarkReadRequest;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.NotificationPageDto;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.UnreadCountDto;
import mk.ukim.finki.wp.recipeappbackend.notification.NotificationService;
import mk.ukim.finki.wp.recipeappbackend.security.CurrentUserId;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * The signed-in person's notifications. Signed in only (SecurityConfig's deny-by-default covers /api/notifications),
 * and deliberately not behind UsernameGuard: the bell must work while someone has not picked a username yet.
 */
@RestController
@RequestMapping("/api/notifications")
public class NotificationController {

    private final NotificationService notificationService;

    public NotificationController(NotificationService notificationService) {
        this.notificationService = notificationService;
    }

    /** 20 a page, newest first; a client-sent size is ignored. */
    @GetMapping
    public NotificationPageDto list(@CurrentUserId UUID userId, @RequestParam(defaultValue = "0") int page) {
        return notificationService.list(userId, page);
    }

    @GetMapping("/unread-count")
    public UnreadCountDto unreadCount(@CurrentUserId UUID userId) {
        return notificationService.unreadCount(userId);
    }

    /** Body {@code { "upTo": "<createdAt of the newest item shown>" }}; 400 without it. */
    @PostMapping("/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void markRead(@CurrentUserId UUID userId, @Valid @RequestBody MarkReadRequest body) {
        notificationService.markRead(userId, body.upTo());
    }
}
