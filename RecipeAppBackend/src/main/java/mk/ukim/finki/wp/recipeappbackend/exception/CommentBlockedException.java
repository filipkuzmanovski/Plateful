package mk.ukim.finki.wp.recipeappbackend.exception;

/** Commenting on a recipe or post whose owner is in a block with the commenter (spec 4.5): 403, code comment_blocked. */
public class CommentBlockedException extends RuntimeException {

    public CommentBlockedException() {
        super("You can't comment here.");
    }
}
