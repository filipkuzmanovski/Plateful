package mk.ukim.finki.wp.recipeappbackend.profile;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Turns a stored avatar path into its public URL; a person with no avatar has none (null in, null out). */
@Component
public class AvatarPaths {

    private final String publicBaseUrl;

    public AvatarPaths(@Value("${app.storage.avatars-public-base-url}") String publicBaseUrl) {
        this.publicBaseUrl = publicBaseUrl.endsWith("/")
                ? publicBaseUrl.substring(0, publicBaseUrl.length() - 1)
                : publicBaseUrl;
    }

    public String publicUrl(String pathOrNull) {
        return pathOrNull == null ? null : publicBaseUrl + "/" + pathOrNull;
    }
}
