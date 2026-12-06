package mk.ukim.finki.wp.recipeappbackend.service;

import mk.ukim.finki.wp.recipeappbackend.exception.InvalidReviewReasonException;
import mk.ukim.finki.wp.recipeappbackend.exception.ReportException;
import mk.ukim.finki.wp.recipeappbackend.exception.ResourceNotFoundException;
import mk.ukim.finki.wp.recipeappbackend.model.entities.ContentReport;
import mk.ukim.finki.wp.recipeappbackend.model.entities.Post;
import mk.ukim.finki.wp.recipeappbackend.model.entities.Recipe;
import mk.ukim.finki.wp.recipeappbackend.model.entities.RecipeComment;
import mk.ukim.finki.wp.recipeappbackend.model.entities.RetiredUsername;
import mk.ukim.finki.wp.recipeappbackend.profile.UsernameRules;
import mk.ukim.finki.wp.recipeappbackend.model.entities.User;
import mk.ukim.finki.wp.recipeappbackend.repository.ContentReportRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.PostRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.RecipeCommentRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.RecipeRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.RetiredUsernameRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.UserRepository;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/**
 * An admin removes any recipe, post or comment, whatever its review status, with a reason that is emailed
 * to the author. The caller has already passed {@link mk.ukim.finki.wp.recipeappbackend.security.AdminGuard}.
 * The reason is checked first, (trimmed, 1-500 characters); the event is published inside the
 * transaction, so the email goes out only if the delete commits.
 * <p>
 * After a profile report (spec 4.7) an admin removes the person's photo or resets their username. Both lock the
 * person's row first ({@code findForUpdateById}) and read and write only that locked entity, so a concurrent
 * rename or photo change cannot be lost, and a concurrent report (which holds a shared lock on the row) is either
 * closed by the action or made after it. Neither needs the person to have a username.
 */
@Service
public class AdminModerationService {

    static final int MAX_REASON = 500;

    private final RecipeRepository recipeRepository;
    private final PostRepository postRepository;
    private final RecipeCommentRepository commentRepository;
    private final UserRepository userRepository;
    private final ContentReportRepository reportRepository;
    private final RetiredUsernameRepository retiredUsernameRepository;
    private final CommentParents commentParents;
    private final ApplicationEventPublisher events;

    public AdminModerationService(RecipeRepository recipeRepository,
                                  PostRepository postRepository,
                                  RecipeCommentRepository commentRepository,
                                  UserRepository userRepository,
                                  ContentReportRepository reportRepository,
                                  RetiredUsernameRepository retiredUsernameRepository,
                                  CommentParents commentParents,
                                  ApplicationEventPublisher events) {
        this.recipeRepository = recipeRepository;
        this.postRepository = postRepository;
        this.commentRepository = commentRepository;
        this.userRepository = userRepository;
        this.reportRepository = reportRepository;
        this.retiredUsernameRepository = retiredUsernameRepository;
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

    /**
     * Remove photo: only when the person's current photo is still the one the newest open report saw; otherwise 409
     * {@code photo_changed} and nothing changes (the admin can Dismiss or look again). Clears the path, deletes the
     * file after commit, marks the open reports {@code actioned} and emails the reason. No open report is 404.
     */
    @Transactional
    public void removeAvatar(UUID adminId, UUID userId, String reason) {
        String trimmed = validReason(reason);
        User user = lockUser(userId);
        ContentReport newest = reportRepository
                .findFirstByReportedUserIdAndStateOrderByCreatedAtDescIdDesc(userId, ContentReport.OPEN)
                .orElseThrow(() -> noOpenReport(userId));
        String current = user.getAvatarPath();
        if (current == null || !current.equals(newest.getReportedAvatarPath())) {
            throw ReportException.photoChanged();
        }
        user.setAvatarPath(null);
        reportRepository.actionOpenForUser(userId); // flushes the cleared path first
        events.publishEvent(new AvatarFileDeletedEvent(current));
        events.publishEvent(new ProfileActionedEvent(userId, ProfileActionedEvent.Action.PHOTO_REMOVED,
                user.getUsername(), trimmed, user.getEmail(), adminId));
    }

    /**
     * Reset username: the name goes into retired_usernames (nobody can pick it again, them included), the
     * person's username becomes null (they pick a new one on their next visit), the open reports are marked
     * {@code actioned} and the reason is emailed. No open report is 404.
     * <p>
     * The name the newest open report saw is retired too when the person has renamed since and nobody holds it
     * now, so an offender who renamed before the admin acted cannot pick the reported name again.
     */
    @Transactional
    public void resetUsername(UUID adminId, UUID userId, String reason) {
        String trimmed = validReason(reason);
        User user = lockUser(userId);
        ContentReport newest = reportRepository
                .findFirstByReportedUserIdAndStateOrderByCreatedAtDescIdDesc(userId, ContentReport.OPEN)
                .orElseThrow(() -> noOpenReport(userId)); // nothing was changed yet
        reportRepository.actionOpenForUser(userId);
        String oldName = user.getUsername();
        if (oldName != null) {
            retire(oldName);
            user.setUsername(null);
        }
        String reportedName = newest.getReportedUsername();
        if (reportedName != null && !reportedName.equalsIgnoreCase(oldName)
                && userRepository.findByUsername(reportedName).isEmpty()
                && !retiredUsernameRepository.existsById(UsernameRules.key(reportedName))) {
            retire(reportedName);
        }
        events.publishEvent(new ProfileActionedEvent(userId, ProfileActionedEvent.Action.USERNAME_RESET,
                oldName, trimmed, user.getEmail(), adminId));
    }

    private void retire(String username) {
        RetiredUsername retired = new RetiredUsername();
        retired.setUsername(UsernameRules.key(username));
        retiredUsernameRepository.save(retired);
    }

    /** Row-locked before anything about the person is read (see the class comment). */
    private User lockUser(UUID userId) {
        return userRepository.findForUpdateById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User", userId));
    }

    private static ResourceNotFoundException noOpenReport(UUID userId) {
        return new ResourceNotFoundException("No open reports on user " + userId);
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
