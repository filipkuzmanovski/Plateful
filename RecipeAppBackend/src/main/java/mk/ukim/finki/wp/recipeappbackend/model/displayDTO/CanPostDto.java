package mk.ukim.finki.wp.recipeappbackend.model.displayDTO;

/** Whether the caller may post right now; {@code reason} is null, "storage_full" or "post_limit". */
public record CanPostDto(boolean allowed, String reason) {
}
