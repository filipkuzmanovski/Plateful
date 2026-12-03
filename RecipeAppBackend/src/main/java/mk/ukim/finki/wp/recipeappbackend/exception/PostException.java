package mk.ukim.finki.wp.recipeappbackend.exception;

import org.springframework.http.HttpStatus;

/**
 * A post the rules refuse. Carries the HTTP status and the machine-readable code the client branches on;
 * GlobalExceptionHandler turns it into a ProblemDetail with both.
 */
public class PostException extends RuntimeException {

    public static final String INVALID_POST = "invalid_post";
    public static final String INVALID_RECIPE = "invalid_recipe";
    public static final String POST_LIMIT = "post_limit";
    public static final String STORAGE_FULL = "storage_full";

    private final HttpStatus status;
    private final String code;

    private PostException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public static PostException invalid(String message) {
        return new PostException(HttpStatus.BAD_REQUEST, INVALID_POST, message);
    }

    public static PostException invalidRecipe() {
        return new PostException(HttpStatus.BAD_REQUEST, INVALID_RECIPE, "Pick a recipe that is live on Plateful.");
    }

    public static PostException limit() {
        return new PostException(HttpStatus.TOO_MANY_REQUESTS, POST_LIMIT,
                "You've posted 5 times today. You can post again tomorrow.");
    }

    public static PostException storageFull() {
        return new PostException(HttpStatus.INSUFFICIENT_STORAGE, STORAGE_FULL,
                "Posting is paused while we free up space.");
    }

    public static PostException photoStorageFull() {
        return new PostException(HttpStatus.INSUFFICIENT_STORAGE, STORAGE_FULL,
                "Photo uploads are paused while we free up space.");
    }

    public HttpStatus getStatus() {
        return status;
    }

    public String getCode() {
        return code;
    }
}
