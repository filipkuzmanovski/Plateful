package mk.ukim.finki.wp.recipeappbackend.model.projection;

import java.util.UUID;

/** One row of a batched per-post count (likes, live comments). Posts with a zero count do not appear. */
public record PostCount(UUID postId, long count) {
}
