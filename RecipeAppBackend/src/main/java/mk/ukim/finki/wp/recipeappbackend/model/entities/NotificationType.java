package mk.ukim.finki.wp.recipeappbackend.model.entities;

/**
 * What a notification is about. Stored by name in notifications.type (V22). Likes and ratings are grouped: one
 * row per recipient and target, bumped by each new person; follows and comments get one row each.
 */
public enum NotificationType {
    FOLLOW(false),
    POST_COMMENT(false),
    RECIPE_COMMENT(false),
    POST_LIKE(true),
    RECIPE_LIKE(true),
    RECIPE_RATING(true),
    COMMENT_LIKE(true);

    private final boolean grouped;

    NotificationType(boolean grouped) {
        this.grouped = grouped;
    }

    /** True for the types kept as one row per (recipient, type, target): the V22 partial unique index. */
    public boolean grouped() {
        return grouped;
    }
}
