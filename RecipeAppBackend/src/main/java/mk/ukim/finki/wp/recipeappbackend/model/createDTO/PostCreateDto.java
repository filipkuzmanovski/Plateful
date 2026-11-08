package mk.ukim.finki.wp.recipeappbackend.model.createDTO;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

import java.util.UUID;

/** A new post: optional caption (trimmed, up to 300 characters, checked in the service), optional live recipe, and the uploaded video. */
public record PostCreateDto(
        String caption,
        UUID recipeId,
        @NotNull @Valid RecipeVideoCreateDto video
) {
}
