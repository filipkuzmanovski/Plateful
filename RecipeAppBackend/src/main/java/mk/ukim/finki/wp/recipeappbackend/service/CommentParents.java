package mk.ukim.finki.wp.recipeappbackend.service;

import mk.ukim.finki.wp.recipeappbackend.exception.ResourceNotFoundException;
import mk.ukim.finki.wp.recipeappbackend.model.entities.RecipeComment;
import mk.ukim.finki.wp.recipeappbackend.model.entities.User;
import mk.ukim.finki.wp.recipeappbackend.repository.PostRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.RecipeCommentRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.RecipeRepository;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.UUID;

/**
 * A comment sits on a recipe or on a post (exactly one). This is the one place that knows which, so the comment
 * and reaction services apply the matching visibility rule, find the owner for moderation, and lock in the
 * right order (parent row first, then the comment) without branching themselves.
 */
@Component
public class CommentParents {

    private final RecipeCommentRepository commentRepository;
    private final RecipeRepository recipeRepository;
    private final PostRepository postRepository;
    private final RecipeVisibility recipeVisibility;
    private final PostVisibility postVisibility;
    private final Blocks blocks;

    public CommentParents(RecipeCommentRepository commentRepository,
                          RecipeRepository recipeRepository,
                          PostRepository postRepository,
                          RecipeVisibility recipeVisibility,
                          PostVisibility postVisibility,
                          Blocks blocks) {
        this.commentRepository = commentRepository;
        this.recipeRepository = recipeRepository;
        this.postRepository = postRepository;
        this.recipeVisibility = recipeVisibility;
        this.postVisibility = postVisibility;
        this.blocks = blocks;
    }

    /** Writes: an approved recipe, or a live post; never a comment by someone in a block with the viewer. */
    public void requireInteractable(RecipeComment comment, UUID viewerId) {
        if (comment.getUser() != null && blocks.between(viewerId, comment.getUser().getId())) {
            throw new ResourceNotFoundException("Comment", comment.getId());
        }
        if (comment.getPost() != null) {
            postVisibility.requireLiveForInteraction(comment.getPost(), viewerId);
        } else {
            recipeVisibility.requireApprovedForInteraction(comment.getRecipe(), viewerId);
        }
    }

    /** Delete guard: the same live/approved rules as {@link #requireInteractable}, but blocks never apply. */
    public void requireDeletable(RecipeComment comment, UUID viewerId) {
        if (comment.getPost() != null) {
            postVisibility.requireLiveIgnoringBlocks(comment.getPost());
        } else {
            recipeVisibility.requireApprovedForInteraction(comment.getRecipe(), viewerId);
        }
    }

    /** Reads: a recipe or post the viewer may see. */
    public void requireVisible(RecipeComment comment, UUID viewerId) {
        if (comment.getPost() != null) {
            postVisibility.requireVisible(comment.getPost(), viewerId);
        } else {
            recipeVisibility.requireVisible(comment.getRecipe(), viewerId);
        }
    }

    /** The recipe's owner or the post's author; null for an imported recipe, which has no owner. */
    public User ownerOf(RecipeComment comment) {
        return comment.getPost() != null ? comment.getPost().getUser() : comment.getRecipe().getUser();
    }

    /**
     * Locks the parent row (recipe or post), then the comment row, and returns the comment. The parent id comes
     * from scalar queries so the later locked read of the comment is not answered from a stale copy.
     */
    public RecipeComment lockParentThenComment(UUID commentId) {
        Optional<UUID> recipeId = commentRepository.findRecipeIdById(commentId);
        if (recipeId.isPresent()) {
            recipeRepository.findForReviewById(recipeId.get())
                    .orElseThrow(() -> new ResourceNotFoundException("Recipe", recipeId.get()));
        } else {
            UUID postId = commentRepository.findPostIdById(commentId)
                    .orElseThrow(() -> new ResourceNotFoundException("Comment", commentId));
            postRepository.findForUpdateById(postId)
                    .orElseThrow(() -> new ResourceNotFoundException("Post", postId));
        }
        return commentRepository.findForUpdateById(commentId)
                .orElseThrow(() -> new ResourceNotFoundException("Comment", commentId));
    }
}
