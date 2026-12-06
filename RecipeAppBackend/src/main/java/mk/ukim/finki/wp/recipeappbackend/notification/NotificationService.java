package mk.ukim.finki.wp.recipeappbackend.notification;

import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.NotificationActorDto;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.NotificationDto;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.NotificationPageDto;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.NotificationTargetDto;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.NotificationTargetDto.Kind;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.UnreadCountDto;
import mk.ukim.finki.wp.recipeappbackend.model.entities.NotificationType;
import mk.ukim.finki.wp.recipeappbackend.profile.AvatarPaths;
import mk.ukim.finki.wp.recipeappbackend.repository.NotificationRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.NotificationRepository.NotificationRow;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * The signed-in person's notifications: the list, the unread count and marking read. The repository's shared
 * filter leaves out other people's rows, rows whose actor is in a block with the reader and rows about a hidden
 * comment. No username is required: the bell must keep working during "Pick a username".
 */
@Service
public class NotificationService {

    static final int PAGE_SIZE = 20;
    static final int EXCERPT_LENGTH = 80;

    private final NotificationRepository notifications;
    private final AvatarPaths avatarPaths;

    public NotificationService(NotificationRepository notifications, AvatarPaths avatarPaths) {
        this.notifications = notifications;
        this.avatarPaths = avatarPaths;
    }

    /** Page {@code page} (from 0; a negative page reads as 0), 20 a page, newest first. */
    @Transactional(readOnly = true)
    public NotificationPageDto list(UUID me, int page) {
        long offset = (long) Math.max(page, 0) * PAGE_SIZE;
        List<NotificationRow> rows = notifications.page(me, PAGE_SIZE + 1, offset);
        boolean hasMore = rows.size() > PAGE_SIZE;
        List<NotificationDto> items = rows.stream().limit(PAGE_SIZE).map(this::toDto).toList();
        return new NotificationPageDto(items, hasMore);
    }

    @Transactional(readOnly = true)
    public UnreadCountDto unreadCount(UUID me) {
        return new UnreadCountDto(notifications.countUnread(me));
    }

    /** Marks the caller's unread notifications created at or before {@code upTo} read. Idempotent. */
    @Transactional
    public void markRead(UUID me, Instant upTo) {
        notifications.markRead(me, upTo);
    }

    private NotificationDto toDto(NotificationRow row) {
        NotificationType type = NotificationType.valueOf(row.getType());
        NotificationActorDto actor = new NotificationActorDto(
                row.getActorId(), row.getUsername(), avatarPaths.publicUrl(row.getAvatarPath()));
        return new NotificationDto(row.getId(), type, row.getCreatedAt(), row.getIsRead(), actor,
                Math.max(row.getActorCount() - 1, 0), target(type, row));
    }

    private static NotificationTargetDto target(NotificationType type, NotificationRow row) {
        return switch (type) {
            case FOLLOW -> new NotificationTargetDto(Kind.USER, row.getActorId(), null, null, null);
            case POST_LIKE -> new NotificationTargetDto(Kind.POST, row.getPostId(), null, null, null);
            case POST_COMMENT -> new NotificationTargetDto(Kind.POST, row.getPostId(), null, row.getCommentId(),
                    excerpt(row.getCommentBody()));
            case RECIPE_LIKE, RECIPE_RATING ->
                    new NotificationTargetDto(Kind.RECIPE, row.getRecipeId(), row.getRecipeTitle(), null, null);
            case RECIPE_COMMENT -> new NotificationTargetDto(Kind.RECIPE, row.getRecipeId(), row.getRecipeTitle(),
                    row.getCommentId(), excerpt(row.getCommentBody()));
            // the row stores only comment_id; the query took the post or recipe from the comment
            case COMMENT_LIKE -> row.getPostId() != null
                    ? new NotificationTargetDto(Kind.POST, row.getPostId(), null, row.getCommentId(), null)
                    : new NotificationTargetDto(Kind.RECIPE, row.getRecipeId(), null, row.getCommentId(), null);
        };
    }

    /** The comment's first 80 characters, trimmed, with "…" when it was cut. Counts code points, never halves one. */
    static String excerpt(String body) {
        if (body == null) {
            return null;
        }
        String text = body.strip();
        if (text.codePointCount(0, text.length()) <= EXCERPT_LENGTH) {
            return text;
        }
        return text.substring(0, text.offsetByCodePoints(0, EXCERPT_LENGTH)).stripTrailing() + "…";
    }
}
