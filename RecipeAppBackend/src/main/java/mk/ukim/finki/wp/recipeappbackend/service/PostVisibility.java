package mk.ukim.finki.wp.recipeappbackend.service;

import mk.ukim.finki.wp.recipeappbackend.exception.PostUnavailableException;
import mk.ukim.finki.wp.recipeappbackend.model.entities.Post;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * The one visibility rule for posts: a post is visible to viewer V when it is live, or V is its author, or V
 * is an admin (same meaning as {@link RecipeVisibility#isAdmin}: admin flag and an aal2 session). A null
 * viewer is an anonymous request. Whatever else holds, a post whose author is in a block with V is unavailable
 * (admins exempt).
 */
@Component
public class PostVisibility {

    private final RecipeVisibility recipeVisibility;
    private final Blocks blocks;

    public PostVisibility(RecipeVisibility recipeVisibility, Blocks blocks) {
        this.recipeVisibility = recipeVisibility;
        this.blocks = blocks;
    }

    public boolean canSee(Post post, UUID viewerId) {
        if (blockedWithAuthor(post, viewerId)) {
            return false;
        }
        if (post.isLive()) {
            return true;
        }
        if (viewerId == null) {
            return false;
        }
        return isAuthor(post, viewerId) || recipeVisibility.isAdmin(viewerId);
    }

    /** Throws {@link PostUnavailableException} (404, code unavailable) when the viewer may not see the post. */
    public void requireVisible(Post post, UUID viewerId) {
        if (!canSee(post, viewerId)) {
            throw new PostUnavailableException();
        }
    }

    /** Guard for likes, saves, comments and reactions: a hidden post is refused for everyone, author and admins included. */
    public void requireLiveForInteraction(Post post, UUID viewerId) {
        if (!post.isLive() || blockedWithAuthor(post, viewerId)) {
            throw new PostUnavailableException();
        }
    }

    /** Deleting a comment: the live rule only, because a block never takes away the right to delete. */
    public void requireLiveIgnoringBlocks(Post post) {
        if (!post.isLive()) {
            throw new PostUnavailableException();
        }
    }

    /** A block in either direction between the viewer and the author hides the post (admins are exempt). */
    private boolean blockedWithAuthor(Post post, UUID viewerId) {
        return post.getUser() != null && blocks.between(viewerId, post.getUser().getId());
    }

    private static boolean isAuthor(Post post, UUID viewerId) {
        return post.getUser() != null && viewerId.equals(post.getUser().getId());
    }
}
