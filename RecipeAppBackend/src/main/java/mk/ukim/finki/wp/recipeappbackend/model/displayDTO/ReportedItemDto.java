package mk.ukim.finki.wp.recipeappbackend.model.displayDTO;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * A reported recipe, comment or post in the admin queue. {@code kind} is "recipe", "comment" or "post";
 * {@code recipeId} is the recipe itself for a recipe and the parent recipe for a recipe comment, null otherwise;
 * {@code postId} is the post itself for a post and the parent post for a post comment, null otherwise;
 * {@code text} is the title, the body or the caption; {@code posterUrl} is set for a post only;
 * {@code authorName} (the real name, for admins only) and {@code authorUsername} are null for an imported recipe. {@code reports} are the open ones, oldest first.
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
                              List<OpenReportDto> reports) {
}
