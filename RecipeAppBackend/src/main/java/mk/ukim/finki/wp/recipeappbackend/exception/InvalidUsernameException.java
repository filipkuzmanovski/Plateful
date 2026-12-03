package mk.ukim.finki.wp.recipeappbackend.exception;

/** A username that cannot be used: 400 with code "invalid_username" and reason format, reserved or taken. */
public class InvalidUsernameException extends RuntimeException {

    private final String reason;

    public InvalidUsernameException(String reason) {
        super(messageFor(reason));
        this.reason = reason;
    }

    public String getReason() {
        return reason;
    }

    private static String messageFor(String reason) {
        return switch (reason) {
            case "taken" -> "That username is taken.";
            case "reserved" -> "That username is not available.";
            default -> "Use 3 to 20 characters: lower-case letters, digits, dots and underscores.";
        };
    }
}
