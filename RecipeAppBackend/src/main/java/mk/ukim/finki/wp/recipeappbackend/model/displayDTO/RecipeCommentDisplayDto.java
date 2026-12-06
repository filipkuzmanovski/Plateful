package mk.ukim.finki.wp.recipeappbackend.model.displayDTO;


import mk.ukim.finki.wp.recipeappbackend.model.entities.RecipeComment;
import mk.ukim.finki.wp.recipeappbackend.profile.AvatarPaths;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Same reasoning as ratings — no recipe field, comments are always viewed in
 * the context of the recipe you're already on.
 * likeCount/dislikeCount aren't columns on recipe_comments itself — they're
 * aggregated from comment_reactions, so fromEntity() takes them as separate
 * parameters rather than deriving them from the entity alone. The service
 * layer computes them (one GROUP BY query per page of comments, not one
 * query per comment) and passes them in here.
 * authorInBlock is true when the viewer (not an admin) is in a block with the comment's author; the owner of the
 * recipe or post still sees such a comment, but it takes no Like, Dislike or Report (they answer 404), only Delete.
 * hidden is true when reports hid the comment; only its author and admins are ever sent one (spec 3.2).
 */
public record RecipeCommentDisplayDto(
        UUID id,
        UserDisplayDto user,
        String body,
        long likeCount,
        long dislikeCount,
        OffsetDateTime createdAt,
        boolean hidden,
        boolean authorInBlock
) {
    public static RecipeCommentDisplayDto fromEntity(RecipeComment comment, long likeCount, long dislikeCount,
                                                     AvatarPaths avatarPaths) {
        return fromEntity(comment, likeCount, dislikeCount, avatarPaths, false);
    }

    public static RecipeCommentDisplayDto fromEntity(RecipeComment comment, long likeCount, long dislikeCount,
                                                     AvatarPaths avatarPaths, boolean authorInBlock) {
        return new RecipeCommentDisplayDto(
                comment.getId(),
                UserDisplayDto.of(comment.getUser(), avatarPaths),
                comment.getBody(),
                likeCount,
                dislikeCount,
                comment.getCreatedAt(),
                comment.getHiddenAt() != null,
                authorInBlock
        );
    }
}
