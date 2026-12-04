package mk.ukim.finki.wp.recipeappbackend.exception;

import org.springframework.http.HttpStatus;

/**
 * A follow or block the rules refuse. Carries the HTTP status and the machine-readable code the client
 * branches on; GlobalExceptionHandler turns it into a ProblemDetail with both.
 */
public class FollowException extends RuntimeException {

    public static final String INVALID_FOLLOW = "invalid_follow";
    public static final String INVALID_BLOCK = "invalid_block";
    public static final String FOLLOW_LIMIT = "follow_limit";

    private final HttpStatus status;
    private final String code;

    private FollowException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public static FollowException invalidFollow() {
        return new FollowException(HttpStatus.BAD_REQUEST, INVALID_FOLLOW, "You can't follow yourself.");
    }

    public static FollowException invalidBlock() {
        return new FollowException(HttpStatus.BAD_REQUEST, INVALID_BLOCK, "You can't block yourself.");
    }

    public static FollowException limit() {
        return new FollowException(HttpStatus.TOO_MANY_REQUESTS, FOLLOW_LIMIT,
                "You've followed a lot of people today. Try again tomorrow.");
    }

    public HttpStatus getStatus() {
        return status;
    }

    public String getCode() {
        return code;
    }
}
