package mk.ukim.finki.wp.recipeappbackend.exception;

/** A person with no username yet tried to write (post, comment, rate, react, report, set an avatar): 403. */
public class UsernameRequiredException extends RuntimeException {

    public UsernameRequiredException() {
        super("Pick a username first.");
    }
}
