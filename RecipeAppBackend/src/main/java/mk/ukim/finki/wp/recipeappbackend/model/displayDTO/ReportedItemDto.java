package mk.ukim.finki.wp.recipeappbackend.model.displayDTO;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * A reported recipe, comment, post or profile in the admin queue. {@code kind} is "recipe", "comment", "post" or
 * "profile"; {@code recipeId} is the recipe itself for a recipe and the parent recipe for a recipe comment, null
 * otherwise; {@code postId} is the post itself for a post and the parent post for a post comment, null otherwise;
 * {@code text} is the title, the body or the caption (null for a profile); {@code posterUrl} is set for a post only;
 * {@code authorName} (the real name, for admins only) and {@code authorUsername} are null for an imported recipe;
 * for a profile they are the reported person's. {@code reports} are the open ones, oldest first.
 * <p>
 * Profiles only (null for every other kind): {@code username} and {@code avatarUrl} are the person's current ones;
 * {@code reportedUsername} and {@code reportedAvatarUrl} are what the newest open report saw (the photo Remove photo
 * compares against), {@code reportedAvatarUrl} null when no photo was reported. The reported file may be gone.
 */
public record ReportedItemDto(String kind,
                              UUID id,
                              UUID recipeId,
                              UUID postId,
                              String text,
                              String posterUrl,
                              String authorName,
                              String authorUsername,
                              OffsetDateTime postedAt,
                              int openCount,
                              boolean hidden,
                              List<OpenReportDto> reports,
                              String username,
                              String avatarUrl,
                              String reportedUsername,
                              String reportedAvatarUrl) {
}
