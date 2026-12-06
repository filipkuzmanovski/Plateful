package mk.ukim.finki.wp.recipeappbackend.model.displayDTO;

import mk.ukim.finki.wp.recipeappbackend.model.entities.NotificationType;

import java.time.Instant;
import java.util.UUID;

/**
 * One line on the notifications page. {@code othersCount} is how many people besides {@code actor} did the same
 * (0 for follows and comments). {@code createdAt} is what the client sends back as {@code upTo} to mark it read.
 */
public record NotificationDto(UUID id, NotificationType type, Instant createdAt, boolean read,
                              NotificationActorDto actor, int othersCount, NotificationTargetDto target) {
}
