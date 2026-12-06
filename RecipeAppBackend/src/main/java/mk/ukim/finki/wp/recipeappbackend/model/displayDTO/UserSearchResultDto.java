package mk.ukim.finki.wp.recipeappbackend.model.displayDTO;

import java.util.UUID;

/** One person in a people search (GET /api/users/search): username, avatar and follower count, never a real name. */
public record UserSearchResultDto(UUID id, String username, String avatarUrl, long followerCount) {
}
