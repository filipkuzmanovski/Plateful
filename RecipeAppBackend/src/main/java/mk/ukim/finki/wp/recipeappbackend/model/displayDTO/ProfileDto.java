package mk.ukim.finki.wp.recipeappbackend.model.displayDTO;

import mk.ukim.finki.wp.recipeappbackend.model.entities.User;
import mk.ukim.finki.wp.recipeappbackend.profile.AvatarPaths;

import java.util.UUID;

/**
 * Someone's public profile (GET /api/users/{id}): username and avatar only, never a real name. The counts
 * and the two viewer flags are filled in later; until then they are 0 and false.
 */
public record ProfileDto(
        UUID id,
        String username,
        String avatarUrl,
        long followerCount,
        long followingCount,
        boolean followedByMe,
        boolean blockedByMe
) {
    public static ProfileDto of(User user, AvatarPaths paths) {
        return new ProfileDto(user.getId(), user.getUsername(), paths.publicUrl(user.getAvatarPath()),
                0, 0, false, false);
    }
}
