package mk.ukim.finki.wp.recipeappbackend.mail;

/** The exact author-facing copy for admin removals. Pure text, no I/O. */
final class RemovalEmails {

    static final int MAX_EXCERPT = 200;

    private RemovalEmails() {
    }

    static ReviewEmails.Email recipeRemoved(String title, String reason) {
        return new ReviewEmails.Email(
                "Your recipe \"" + ReviewEmails.withoutLineBreaks(title) + "\" was removed from Plateful",
                "Your recipe \"" + title + "\" was removed from Plateful by an admin.\n"
                        + "\n"
                        + "Reason: " + reason + "\n"
                        + "\n"
                        + "If you think this was a mistake, reply to this email.\n"
                        + "\n"
                        + ReviewEmails.SIGN_OFF);
    }

    /** A blank caption reads as "your post". */
    static ReviewEmails.Email postRemoved(String caption, String reason) {
        boolean named = caption != null && !caption.isBlank();
        String shown = named ? ReviewEmails.withoutLineBreaks(excerpt(caption)) : null;
        return new ReviewEmails.Email(
                named ? "Your post \"" + shown + "\" was removed from Plateful"
                        : "Your post was removed from Plateful",
                (named ? "Your post \"" + shown + "\"" : "Your post")
                        + " was removed from Plateful by an admin.\n"
                        + "\n"
                        + "Reason: " + reason + "\n"
                        + "\n"
                        + "If you think this was a mistake, reply to this email.\n"
                        + "\n"
                        + ReviewEmails.SIGN_OFF);
    }

    /**
     * A comment on a post. Its author is usually not the post's author, so a blank caption reads as "a post",
     * never "your post".
     */
    static ReviewEmails.Email postCommentRemoved(String caption, String reason, String commentText) {
        boolean named = caption != null && !caption.isBlank();
        String parent = named ? "\"" + ReviewEmails.withoutLineBreaks(excerpt(caption)) + "\"" : "a post";
        return new ReviewEmails.Email(
                "Your comment on " + parent + " was removed",
                "Your comment on " + parent + " was removed from Plateful by an admin.\n"
                        + "\n"
                        + "Reason: " + reason + "\n"
                        + "\n"
                        + "Your comment: \"" + excerpt(commentText) + "\"\n"
                        + "\n"
                        + "If you think this was a mistake, reply to this email.\n"
                        + "\n"
                        + ReviewEmails.SIGN_OFF);
    }

    static ReviewEmails.Email commentRemoved(String recipeTitle, String reason, String commentText) {
        return new ReviewEmails.Email(
                "Your comment on \"" + ReviewEmails.withoutLineBreaks(recipeTitle) + "\" was removed",
                "Your comment on \"" + recipeTitle + "\" was removed from Plateful by an admin.\n"
                        + "\n"
                        + "Reason: " + reason + "\n"
                        + "\n"
                        + "Your comment: \"" + excerpt(commentText) + "\"\n"
                        + "\n"
                        + "If you think this was a mistake, reply to this email.\n"
                        + "\n"
                        + ReviewEmails.SIGN_OFF);
    }

    /** The first 200 characters (whole code points), with an ellipsis when something was cut. */
    private static String excerpt(String text) {
        if (text.codePointCount(0, text.length()) <= MAX_EXCERPT) {
            return text;
        }
        return text.substring(0, text.offsetByCodePoints(0, MAX_EXCERPT)) + "…";
    }
}
