package mk.ukim.finki.wp.recipeappbackend.model.displayDTO;

import mk.ukim.finki.wp.recipeappbackend.model.entities.User;
import mk.ukim.finki.wp.recipeappbackend.profile.AvatarPaths;

import java.util.UUID;

/**
 * The signed-in user's own profile: the public name fields plus what only they
 * need. Public GET /api/users/{id} returns ProfileDto, which never exposes isAdmin or real names.
 */
public record MyProfileDto(
        UUID id,
        String firstName,
        String lastName,
        String username,
        String avatarUrl,
        boolean isAdmin,
        long rejectedCount,
        boolean hasPreferences
) {
    public static MyProfileDto of(User user, AvatarPaths paths, long rejectedCount, boolean hasPreferences) {
        return new MyProfileDto(user.getId(), user.getFirstName(), user.getLastName(),
                user.getUsername(), paths.publicUrl(user.getAvatarPath()), user.isAdmin(), rejectedCount, hasPreferences);
    }
}
