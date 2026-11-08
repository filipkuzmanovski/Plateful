package mk.ukim.finki.wp.recipeappbackend.model.createDTO;

import java.util.UUID;

/** An edit of a post: the caption and the linked recipe. The video never changes. */
public record PostUpdateDto(
        String caption,
        UUID recipeId
) {
}
