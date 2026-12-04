package mk.ukim.finki.wp.recipeappbackend.profile;

import mk.ukim.finki.wp.recipeappbackend.exception.InvalidAvatarException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.UUID;

/** Turns a stored avatar path into its public URL; a person with no avatar has none (null in, null out). */
@Component
public class AvatarPaths {

    private final String publicBaseUrl;

    public AvatarPaths(@Value("${app.storage.avatars-public-base-url}") String publicBaseUrl) {
        this.publicBaseUrl = publicBaseUrl.endsWith("/")
                ? publicBaseUrl.substring(0, publicBaseUrl.length() - 1)
                : publicBaseUrl;
    }

    /** An avatar must sit in the caller's own folder: {userId}/{uuid}.webp or .jpg. */
    public void validate(UUID userId, String path) {
        if (path == null || !path.matches("^" + userId + "/[0-9a-f-]{36}\\.(webp|jpg)$")) {
            throw new InvalidAvatarException("Pick a photo you uploaded.");
        }
    }

    public String publicUrl(String pathOrNull) {
        return pathOrNull == null ? null : publicBaseUrl + "/" + pathOrNull;
    }
}
