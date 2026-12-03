package mk.ukim.finki.wp.recipeappbackend.model.createDTO;

/** Body of PUT /api/users/me/avatar: the storage path of an image already uploaded to the avatars bucket. */
public record AvatarSetDto(String path) {
}
