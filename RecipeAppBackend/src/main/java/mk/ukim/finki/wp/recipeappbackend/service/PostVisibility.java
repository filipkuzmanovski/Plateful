package mk.ukim.finki.wp.recipeappbackend.service;

import mk.ukim.finki.wp.recipeappbackend.exception.PostUnavailableException;
import mk.ukim.finki.wp.recipeappbackend.model.entities.Post;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * The one visibility rule for posts: a post is visible to viewer V when it is live, or V is its author, or V
 * is an admin (same meaning as {@link RecipeVisibility#isAdmin}: admin flag and an aal2 session). A null
 * viewer is an anonymous request.
 */
@Component
public class PostVisibility {

    private final RecipeVisibility recipeVisibility;

    public PostVisibility(RecipeVisibility recipeVisibility) {
        this.recipeVisibility = recipeVisibility;
    }

    public boolean canSee(Post post, UUID viewerId) {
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
        if (!post.isLive()) {
            throw new PostUnavailableException();
        }
    }

    private static boolean isAuthor(Post post, UUID viewerId) {
        return post.getUser() != null && viewerId.equals(post.getUser().getId());
    }
}
