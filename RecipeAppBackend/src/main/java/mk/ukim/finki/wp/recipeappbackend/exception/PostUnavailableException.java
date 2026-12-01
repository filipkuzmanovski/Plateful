package mk.ukim.finki.wp.recipeappbackend.exception;

/** A hidden post seen by someone who may not see it, or acted on while hidden: 404 with code "unavailable". */
public class PostUnavailableException extends RuntimeException {

    public PostUnavailableException() {
        super("This post is no longer available.");
    }
}
