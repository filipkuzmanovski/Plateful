package mk.ukim.finki.wp.recipeappbackend.model.displayDTO;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.UUID;

/**
 * What a notification links to. {@code kind} USER (a follow: id is the follower), POST or RECIPE (id is the post or
 * recipe). {@code title} is set for recipe likes, ratings and comments; {@code commentId} for comments and comment
 * likes; {@code excerpt} (the comment's first 80 characters) for comments. Fields that do not apply are left out.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record NotificationTargetDto(Kind kind, UUID id, String title, UUID commentId, String excerpt) {

    public enum Kind { USER, POST, RECIPE }
}
