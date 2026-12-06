package mk.ukim.finki.wp.recipeappbackend.notification;

import mk.ukim.finki.wp.recipeappbackend.model.entities.NotificationType;

import java.util.UUID;

/**
 * Published by a service inside the action's transaction when it really created something new. The
 * {@link NotificationListener} writes the notification after that transaction commits.
 * <p>
 * Ids that do not apply are null. A COMMENT_LIKE carries only {@code commentId}: the grouping key of a grouped
 * row is coalesce(post_id, recipe_id, comment_id), so a post or recipe id there would merge every comment like
 * on that post into one row. A POST_COMMENT carries the comment and post ids, a RECIPE_COMMENT the comment and
 * recipe ids.
 */
public record NotificationEvent(UUID recipientId, NotificationType type, UUID actorId,
                                UUID postId, UUID recipeId, UUID commentId) {
}
