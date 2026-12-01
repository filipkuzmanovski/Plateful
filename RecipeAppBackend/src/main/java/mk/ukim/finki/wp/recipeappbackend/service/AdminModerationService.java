package mk.ukim.finki.wp.recipeappbackend.service;

import mk.ukim.finki.wp.recipeappbackend.exception.InvalidReviewReasonException;
import mk.ukim.finki.wp.recipeappbackend.exception.ResourceNotFoundException;
import mk.ukim.finki.wp.recipeappbackend.model.entities.Post;
import mk.ukim.finki.wp.recipeappbackend.model.entities.Recipe;
import mk.ukim.finki.wp.recipeappbackend.model.entities.RecipeComment;
import mk.ukim.finki.wp.recipeappbackend.model.entities.User;
import mk.ukim.finki.wp.recipeappbackend.repository.PostRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.RecipeCommentRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.RecipeRepository;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/**
 * An admin removes any recipe, post or comment, whatever its review status, with a reason that is emailed
 * to the author. The caller has already passed {@link mk.ukim.finki.wp.recipeappbackend.security.AdminGuard}.
 * The reason is checked first, (trimmed, 1-500 characters); the event is published inside the
 * transaction, so the email goes out only if the delete commits.
 */
@Service
public class AdminModerationService {

    static final int MAX_REASON = 500;

    private final RecipeRepository recipeRepository;
    private final PostRepository postRepository;
    private final RecipeCommentRepository commentRepository;
    private final CommentParents commentParents;
    private final ApplicationEventPublisher events;

    public AdminModerationService(RecipeRepository recipeRepository,
                                  PostRepository postRepository,
                                  RecipeCommentRepository commentRepository,
                                  CommentParents commentParents,
                                  ApplicationEventPublisher events) {
        this.recipeRepository = recipeRepository;
        this.postRepository = postRepository;
        this.commentRepository = commentRepository;
        this.commentParents = commentParents;
        this.events = events;
    }

    /** Takes the same row lock as an edit or a review, so none of them races the delete. Children cascade. */
    @Transactional
    public void removeRecipe(UUID adminId, UUID recipeId, String reason) {
        String trimmed = validReason(reason);
        Recipe recipe = recipeRepository.findForReviewById(recipeId)
                .orElseThrow(() -> new ResourceNotFoundException("Recipe", recipeId));
        User author = recipe.getUser();
        RecipeRemovedEvent event = new RecipeRemovedEvent(
                recipe.getId(),
                recipe.getTitle(),
                trimmed,
                author != null ? author.getEmail() : null,
                author != null ? author.getId() : null,
                adminId);
        recipeRepository.delete(recipe);
        events.publishEvent(event);
    }

    /**
     * Takes the post's row lock (the one reports, dismissals and the author's own delete take), emails the
     * reason and deletes the files after commit. Comments, likes and saves cascade.
     */
    @Transactional
    public void removePost(UUID adminId, UUID postId, String reason) {
        String trimmed = validReason(reason);
        Post post = postRepository.findForUpdateById(postId)
                .orElseThrow(() -> new ResourceNotFoundException("Post", postId));
        User author = post.getUser();
        PostRemovedEvent removed = new PostRemovedEvent(
                post.getId(),
                post.getCaption(),
                trimmed,
                author != null ? author.getEmail() : null,
                author != null ? author.getId() : null,
                adminId);
        postRepository.delete(post);
        events.publishEvent(removed);
        events.publishEvent(new PostFilesDeletedEvent(post.getVideoPath(), post.getVideoPosterPath()));
    }

    /**
     * No approved-recipe check: an admin can remove a comment on a recipe in any status too. Locks the
     * comment's recipe or post first and then the comment, the order reports and dismissals use, so a removal and a
     * dismissal or report of the same comment serialize.
     */
    @Transactional
    public void removeComment(UUID adminId, UUID commentId, String reason) {
        String trimmed = validReason(reason);
        RecipeComment comment = commentParents.lockParentThenComment(commentId);
        User author = comment.getUser();
        CommentRemovedEvent event = new CommentRemovedEvent(
                comment.getId(),
                parentTitle(comment),
                comment.getBody(),
                trimmed,
                author != null ? author.getEmail() : null,
                author != null ? author.getId() : null,
                adminId,
                comment.getPost() != null);
        commentRepository.delete(comment);
        events.publishEvent(event);
    }

    /** The recipe title, or the post caption (null when blank: the email then just says "a post"). */
    private static String parentTitle(RecipeComment comment) {
        if (comment.getPost() == null) {
            return comment.getRecipe().getTitle();
        }
        String caption = comment.getPost().getCaption();
        return caption == null || caption.isBlank() ? null : caption;
    }

    static String validReason(String reason) {
        String trimmed = reason == null ? "" : reason.trim();
        if (trimmed.isEmpty()) {
            throw new InvalidReviewReasonException("A reason is required");
        }
        if (trimmed.length() > MAX_REASON) {
            throw new InvalidReviewReasonException("The reason must be at most " + MAX_REASON + " characters");
        }
        return trimmed;
    }
}
