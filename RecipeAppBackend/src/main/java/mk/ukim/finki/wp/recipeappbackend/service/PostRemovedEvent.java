package mk.ukim.finki.wp.recipeappbackend.service;

import java.util.UUID;

/**
 * Published inside the transaction in which an admin removes a post. The caption is captured here because the
 * post is gone by the time the listener runs. authorEmail and authorId are null for a post without an author.
 */
public record PostRemovedEvent(
        UUID postId,
        String caption,
        String reason,
        String authorEmail,
        UUID authorId,
        UUID adminId
) {
}
