package mk.ukim.finki.wp.recipeappbackend.model.displayDTO;

import java.util.List;
import java.util.UUID;

/**
 * Which of the asked-about items the caller has already reported: recipes, comments and posts in any state, a
 * person only while the caller's report on them is still open (they may report again once it is closed).
 */
public record MyReportsDto(List<UUID> recipeIds, List<UUID> commentIds, List<UUID> postIds, List<UUID> userIds) {
}
