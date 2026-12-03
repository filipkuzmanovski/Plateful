package mk.ukim.finki.wp.recipeappbackend.model.displayDTO;

/** Answer of the live username check: reason is format, reserved, taken, or null when available. */
public record UsernameAvailabilityDto(boolean available, String reason) {
}
