package mk.ukim.finki.wp.recipeappbackend.model.displayDTO;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * A post as the feed shows it. {@code recipeId} and {@code recipeTitle} are null unless the recipe is live
 * right now. {@code hidden} is true only for the author or an admin looking at a hidden post.
 */
public record PostDto(
        UUID id,
        String caption,
        String videoUrl,
        String posterUrl,
        int durationSeconds,
        UUID authorId,
        String authorUsername,
        String authorAvatarUrl,
        OffsetDateTime postedAt,
        long likeCount,
        long commentCount,
        boolean likedByMe,
        boolean savedByMe,
        UUID recipeId,
        String recipeTitle,
        boolean mine,
        boolean hidden
) {
}
