package mk.ukim.finki.wp.recipeappbackend.service;

import java.util.UUID;

/**
 * Published inside the transaction in which an admin removes a person's photo or resets their username after a
 * profile report (spec 4.7); the email goes out after commit. {@code oldUsername} is the name before a reset (null
 * when they had none) and, for a photo removal, simply their current name.
 */
public record ProfileActionedEvent(
        UUID userId,
        Action action,
        String oldUsername,
        String reason,
        String email,
        UUID adminId
) {

    public enum Action { PHOTO_REMOVED, USERNAME_RESET }
}
