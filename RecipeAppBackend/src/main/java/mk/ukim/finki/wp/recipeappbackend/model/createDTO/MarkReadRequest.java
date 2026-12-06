package mk.ukim.finki.wp.recipeappbackend.model.createDTO;

import jakarta.validation.constraints.NotNull;

import java.time.Instant;

/** Marks the caller's notifications created at or before {@code upTo} (the newest one shown) read. */
public record MarkReadRequest(@NotNull Instant upTo) {
}
