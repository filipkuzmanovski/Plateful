package mk.ukim.finki.wp.recipeappbackend.model.displayDTO;

import java.util.UUID;

/** The (latest) person behind a notification: username (null until set; "Plateful cook") and avatar, never a real name. */
public record NotificationActorDto(UUID id, String username, String avatarUrl) {
}
