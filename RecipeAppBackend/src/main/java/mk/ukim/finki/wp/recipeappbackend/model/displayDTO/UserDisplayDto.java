package mk.ukim.finki.wp.recipeappbackend.model.displayDTO;

import mk.ukim.finki.wp.recipeappbackend.model.entities.User;
import mk.ukim.finki.wp.recipeappbackend.profile.AvatarPaths;

import java.util.UUID;

/**
 * What shows publicly next to a recipe, rating, comment or post: the username (null until the person sets
 * one; the frontend shows "Plateful cook") and the avatar URL (null when there is none). Never a real name
 * (spec 4.2). id is included so the frontend can link to the profile or tell "this is you".
 */
public record UserDisplayDto(
        UUID id,
        String username,
        String avatarUrl
) {
    public static UserDisplayDto of(User user, AvatarPaths paths) {
        return new UserDisplayDto(user.getId(), user.getUsername(), paths.publicUrl(user.getAvatarPath()));
    }
}
