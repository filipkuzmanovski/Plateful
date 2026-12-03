package mk.ukim.finki.wp.recipeappbackend.service;

import mk.ukim.finki.wp.recipeappbackend.profile.UsernameGuard;
import mk.ukim.finki.wp.recipeappbackend.exception.ReportException;
import mk.ukim.finki.wp.recipeappbackend.exception.ResourceNotFoundException;
import mk.ukim.finki.wp.recipeappbackend.model.ReportReason;
import mk.ukim.finki.wp.recipeappbackend.model.createDTO.ReportCreateDto;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.MyReportsDto;
import mk.ukim.finki.wp.recipeappbackend.model.entities.ContentReport;
import mk.ukim.finki.wp.recipeappbackend.model.entities.Post;
import mk.ukim.finki.wp.recipeappbackend.model.entities.Recipe;
import mk.ukim.finki.wp.recipeappbackend.model.entities.RecipeComment;
import mk.ukim.finki.wp.recipeappbackend.model.entities.User;
import mk.ukim.finki.wp.recipeappbackend.repository.ContentReportRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.PostRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.RecipeRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.UserRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Reports of recipes, posts, comments and profiles (spec 3.3, video-posts 4.6, follows 4.7). One transaction per report, inside the
 * item's row lock: the recipe's ({@code findForReviewById}, shared with edits and admin removal) or the post's
 * ({@code findForUpdateById}), and for a comment its parent's first and then the comment's
 * ({@link CommentParents#lockParentThenComment}), so the lock order matches an admin removing the parent and
 * cannot deadlock.
 * <p>
 * Checks run in this order: the request itself (400 {@code invalid_report}), the item exists and is live
 * (the plain 404, for everyone, authors and admins included), a post or comment is not by someone in a block
 * with the reporter (the same 404, spec 4.5; admins exempt), not your own (403 {@code own_content}), the
 * rolling daily limit (429 {@code report_limit}), not reported before in any state (409
 * {@code already_reported}). Then the report is inserted and the item's open reports from distinct people
 * are counted; at {@value #HIDE_AT} the item is hidden. Nothing here ever un-hides an item.
 * <p>
 * A profile report runs under a shared lock on the reported person's row ({@code findForShareById}), so it
 * serializes with an admin's Remove photo, Reset username and Dismiss (which lock the row for update). Its order:
 * not yourself (400 {@code invalid_report}), the person exists (404), they have not blocked the reporter (the same
 * 404, as their profile answers; a reporter who blocked them may still report; admins exempt), the daily limit,
 * no OPEN report by the same reporter on them (409 {@code already_reported}; a closed one does not count, so a new
 * photo or name can be reported again). It stores the name and photo path they have now. It never hides anything.
 */
@Service
public class ReportService {

    static final int HIDE_AT = 3;
    static final int MAX_NOTE = 500;
    static final int DAILY_LIMIT = 20;
    static final int MAX_ASKED_COMMENTS = 100;

    // Postgres' default names for the UNIQUE (reporter_id, recipe_id), (reporter_id, comment_id) (V15) and
    // (reporter_id, post_id) (V16) pairs, and V17's partial unique index on open profile reports.
    private static final List<String> UNIQUE_PAIRS = List.of(
            "content_reports_reporter_id_recipe_id_key",
            "content_reports_reporter_id_comment_id_key",
            "content_reports_reporter_id_post_id_key",
            "content_reports_open_user_per_reporter");

    private final ContentReportRepository reportRepository;
    private final RecipeRepository recipeRepository;
    private final PostRepository postRepository;
    private final UserRepository userRepository;
    private final CommentParents commentParents;
    private final Clock clock;
    private final UsernameGuard usernameGuard;
    private final Blocks blocks;

    @Autowired
    public ReportService(ContentReportRepository reportRepository,
                         RecipeRepository recipeRepository,
                         PostRepository postRepository,
                         UserRepository userRepository,
                         CommentParents commentParents,
                         UsernameGuard usernameGuard,
                         Blocks blocks) {
        this(reportRepository, recipeRepository, postRepository, userRepository, commentParents, usernameGuard,
                blocks, Clock.systemUTC());
    }

    ReportService(ContentReportRepository reportRepository,
                  RecipeRepository recipeRepository,
                  PostRepository postRepository,
                  UserRepository userRepository,
                  CommentParents commentParents,
                  UsernameGuard usernameGuard,
                  Blocks blocks,
                  Clock clock) {
        this.reportRepository = reportRepository;
        this.recipeRepository = recipeRepository;
        this.postRepository = postRepository;
        this.userRepository = userRepository;
        this.commentParents = commentParents;
        this.clock = clock;
        this.usernameGuard = usernameGuard;
        this.blocks = blocks;
    }

    @Transactional
    public void report(UUID reporterId, ReportCreateDto dto) {
        usernameGuard.require(reporterId);
        int targets = (dto.recipeId() != null ? 1 : 0) + (dto.commentId() != null ? 1 : 0)
                + (dto.postId() != null ? 1 : 0) + (dto.userId() != null ? 1 : 0);
        if (targets != 1) {
            throw ReportException.invalid("Report one recipe, one post, one comment or one person.");
        }
        if (reporterId.equals(dto.userId())) {
            throw ReportException.invalid("You can't report yourself.");
        }
        ReportReason reason = validReason(dto.reason());
        String note = validNote(dto.note());

        if (dto.recipeId() != null) {
            reportRecipe(reporterId, dto.recipeId(), reason, note);
        } else if (dto.postId() != null) {
            reportPost(reporterId, dto.postId(), reason, note);
        } else if (dto.userId() != null) {
            reportUser(reporterId, dto.userId(), reason, note);
        } else {
            reportComment(reporterId, dto.commentId(), reason, note);
        }
    }

    private void reportPost(UUID reporterId, UUID postId, ReportReason reason, String note) {
        Post post = lockLivePost(postId);
        if (inBlock(reporterId, post.getUser())) {
            throw new ResourceNotFoundException("Post", postId);
        }
        if (isOwner(post.getUser(), reporterId)) {
            throw ReportException.ownContent();
        }
        requireUnderDailyLimit(reporterId);
        if (reportRepository.existsByReporterIdAndPostId(reporterId, postId)) {
            throw ReportException.alreadyReported();
        }

        insert(ContentReport.builder().reporterId(reporterId).postId(postId).reason(reason).note(note).build());

        if (post.getHiddenAt() == null
                && reportRepository.countOpenDistinctReportersForPost(postId) >= HIDE_AT) {
            post.setHiddenAt(OffsetDateTime.now(clock));
        }
    }

    /** A profile: the name and photo path are snapshotted; nothing is ever hidden automatically (spec 4.7). */
    private void reportUser(UUID reporterId, UUID userId, ReportReason reason, String note) {
        User reported = userRepository.findForShareById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User", userId));
        if (blocks.blockedBy(reporterId, userId)) {
            throw new ResourceNotFoundException("User", userId); // they blocked the reporter: as their profile answers
        }
        requireUnderDailyLimit(reporterId);
        if (reportRepository.existsByReporterIdAndReportedUserIdAndState(reporterId, userId, ContentReport.OPEN)) {
            throw ReportException.alreadyReported();
        }

        insert(ContentReport.builder().reporterId(reporterId).reportedUserId(userId)
                .reportedUsername(reported.getUsername()).reportedAvatarPath(reported.getAvatarPath())
                .reason(reason).note(note).build());
    }

    private void reportRecipe(UUID reporterId, UUID recipeId, ReportReason reason, String note) {
        Recipe recipe = lockLiveRecipe(recipeId);
        if (isOwner(recipe.getUser(), reporterId)) {
            throw ReportException.ownContent();
        }
        requireUnderDailyLimit(reporterId);
        if (reportRepository.existsByReporterIdAndRecipeId(reporterId, recipeId)) {
            throw ReportException.alreadyReported();
        }

        insert(ContentReport.builder().reporterId(reporterId).recipeId(recipeId).reason(reason).note(note).build());

        if (recipe.getHiddenAt() == null
                && reportRepository.countOpenDistinctReportersForRecipe(recipeId) >= HIDE_AT) {
            recipe.setHiddenAt(OffsetDateTime.now(clock));
        }
    }

    private void reportComment(UUID reporterId, UUID commentId, ReportReason reason, String note) {
        // The parent (recipe or post) is locked first, then the comment. A comment on a parent that is not live
        // is the plain 404, like a hidden comment.
        RecipeComment comment = commentParents.lockParentThenComment(commentId);
        boolean parentLive = comment.getPost() != null ? comment.getPost().isLive() : comment.getRecipe().isLive();
        if (!parentLive || comment.getHiddenAt() != null) {
            throw new ResourceNotFoundException("Comment", commentId);
        }
        // Across a block the comment, or the post it sits on, does not exist for the reporter (spec 4.5). Recipes
        // stay visible across a block, so a recipe owner in a block does not hide its comments.
        if (inBlock(reporterId, comment.getUser())
                || (comment.getPost() != null && inBlock(reporterId, comment.getPost().getUser()))) {
            throw new ResourceNotFoundException("Comment", commentId);
        }
        if (isOwner(comment.getUser(), reporterId)) {
            throw ReportException.ownContent();
        }
        requireUnderDailyLimit(reporterId);
        if (reportRepository.existsByReporterIdAndCommentId(reporterId, commentId)) {
            throw ReportException.alreadyReported();
        }

        insert(ContentReport.builder().reporterId(reporterId).commentId(commentId).reason(reason).note(note).build());

        if (comment.getHiddenAt() == null
                && reportRepository.countOpenDistinctReportersForComment(commentId) >= HIDE_AT) {
            comment.setHiddenAt(OffsetDateTime.now(clock));
        }
    }

    /**
     * Which of the asked-about items the caller has reported: recipes, posts and comments in any state, a person
     * only while the report is open. At most {@value #MAX_ASKED_COMMENTS} comment ids per request; they may be
     * recipe or post comments.
     */
    @Transactional(readOnly = true)
    public MyReportsDto mine(UUID reporterId, UUID recipeId, UUID postId, UUID userId, List<UUID> commentIds) {
        List<UUID> asked = commentIds == null ? List.of()
                : commentIds.stream().filter(Objects::nonNull).distinct().toList();
        if (commentIds != null && commentIds.size() > MAX_ASKED_COMMENTS) {
            throw ReportException.invalid("Ask about at most " + MAX_ASKED_COMMENTS + " comments at a time.");
        }

        List<UUID> recipes = recipeId != null && reportRepository.existsByReporterIdAndRecipeId(reporterId, recipeId)
                ? List.of(recipeId) : List.of();
        List<UUID> posts = postId != null && reportRepository.existsByReporterIdAndPostId(reporterId, postId)
                ? List.of(postId) : List.of();
        List<UUID> comments = asked.isEmpty() ? List.of()
                : List.copyOf(reportRepository.findReportedCommentIds(reporterId, asked));
        List<UUID> users = userId != null && reportRepository.existsByReporterIdAndReportedUserIdAndState(
                reporterId, userId, ContentReport.OPEN) ? List.of(userId) : List.of();
        return new MyReportsDto(recipes, comments, posts, users);
    }

    /** The row-locked recipe, or the plain 404 when it is missing or not live, whoever asks. */
    private Recipe lockLiveRecipe(UUID recipeId) {
        return recipeRepository.findForReviewById(recipeId)
                .filter(Recipe::isLive)
                .orElseThrow(() -> new ResourceNotFoundException("Recipe", recipeId));
    }

    /** The row-locked post, or the plain 404 when it is missing or hidden, whoever asks. */
    private Post lockLivePost(UUID postId) {
        return postRepository.findForUpdateById(postId)
                .filter(Post::isLive)
                .orElseThrow(() -> new ResourceNotFoundException("Post", postId));
    }

    /** A block either way between the reporter and this person; admins are exempt (see {@link Blocks#between}). */
    private boolean inBlock(UUID reporterId, User other) {
        return other != null && blocks.between(reporterId, other.getId());
    }

    private static boolean isOwner(User owner, UUID userId) {
        return owner != null && userId.equals(owner.getId());
    }

    /** Every report in the last 24 hours counts, open or dismissed. */
    private void requireUnderDailyLimit(UUID reporterId) {
        OffsetDateTime since = OffsetDateTime.now(clock).minusHours(24);
        if (reportRepository.countByReporterIdAndCreatedAtAfter(reporterId, since) >= DAILY_LIMIT) {
            throw ReportException.limit();
        }
    }

    /**
     * The explicit "already reported" check runs inside the item's lock, so two reports of one item by one
     * person cannot both pass it. The unique pair is still the real guarantee; its violation gives the same
     * 409. Any other integrity failure is not a duplicate and is rethrown.
     */
    private void insert(ContentReport report) {
        try {
            reportRepository.saveAndFlush(report);
        } catch (DataIntegrityViolationException ex) {
            String message = String.valueOf(ex.getMostSpecificCause().getMessage());
            if (UNIQUE_PAIRS.stream().anyMatch(message::contains)) {
                throw ReportException.alreadyReported();
            }
            throw ex;
        }
    }

    private static ReportReason validReason(String reason) {
        try {
            return ReportReason.fromText(reason);
        } catch (IllegalArgumentException ex) {
            throw ReportException.invalid("Pick one of the reasons.");
        }
    }

    /** Trimmed; blank means no note. */
    private static String validNote(String note) {
        if (note == null || note.isBlank()) {
            return null;
        }
        String trimmed = note.trim();
        if (trimmed.length() > MAX_NOTE) {
            throw ReportException.invalid("The note can be at most " + MAX_NOTE + " characters.");
        }
        return trimmed;
    }
}
