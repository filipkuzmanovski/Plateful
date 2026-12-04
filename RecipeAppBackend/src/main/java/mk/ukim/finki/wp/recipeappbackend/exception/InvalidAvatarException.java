package mk.ukim.finki.wp.recipeappbackend.exception;

/** An avatar path that is not the caller's own uploaded image: 400 with code "invalid_avatar". */
public class InvalidAvatarException extends RuntimeException {

    public InvalidAvatarException(String message) {
        super(message);
    }
}
