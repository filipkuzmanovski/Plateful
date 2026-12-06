package mk.ukim.finki.wp.recipeappbackend.service;

import mk.ukim.finki.wp.recipeappbackend.profile.UsernameGuard;
import mk.ukim.finki.wp.recipeappbackend.exception.CommentBlockedException;
import mk.ukim.finki.wp.recipeappbackend.exception.ForbiddenOperationException;
import mk.ukim.finki.wp.recipeappbackend.exception.ResourceNotFoundException;
import mk.ukim.finki.wp.recipeappbackend.model.createDTO.RecipeCommentCreateDto;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.RecipeCommentDisplayDto;
import mk.ukim.finki.wp.recipeappbackend.model.entities.Post;
import mk.ukim.finki.wp.recipeappbackend.model.entities.Recipe;
import mk.ukim.finki.wp.recipeappbackend.model.entities.RecipeComment;
import mk.ukim.finki.wp.recipeappbackend.model.entities.User;
import mk.ukim.finki.wp.recipeappbackend.model.projection.CommentReactionSummary;
import mk.ukim.finki.wp.recipeappbackend.model.projection.MyCommentReaction;
import mk.ukim.finki.wp.recipeappbackend.model.entities.NotificationType;
import mk.ukim.finki.wp.recipeappbackend.notification.NotificationEvent;
import mk.ukim.finki.wp.recipeappbackend.repository.CommentReactionRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.PostRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.RecipeCommentRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.RecipeRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.UserRepository;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import mk.ukim.finki.wp.recipeappbackend.profile.AvatarPaths;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Comments. Moderation policy (product decision): a comment can be deleted
 * by its AUTHOR or by the OWNER of the recipe it sits on ("my recipe, my
 * comment section"). Every write needs an approved recipe and every read a visible one (spec 4.2); a comment
 * on a recipe that is hidden stays as it is until the recipe is visible again. Editing stays author-only — moderators remove content,
 * they don't rewrite other people's words.
 * <p>
 * A comment hidden by reports (spec 3.2) is listed only for its author and admins, and cannot be edited;
 * its author can still delete it.
 */
@Service
public class CommentService {

    private final RecipeCommentRepository commentRepository;
    private final CommentReactionRepository reactionRepository;
    private final RecipeRepository recipeRepository;
    private final PostRepository postRepository;
    private final UserRepository userRepository;
    private final RecipeVisibility visibility;
    private final PostVisibility postVisibility;
    private final CommentParents parents;
    private final AvatarPaths avatarPaths;
    private final UsernameGuard usernameGuard;
    private final Blocks blocks;
    private final ApplicationEventPublisher events;

    public CommentService(RecipeCommentRepository commentRepository,
                          CommentReactionRepository reactionRepository,
                          RecipeRepository recipeRepository,
                          PostRepository postRepository,
                          UserRepository userRepository,
                          RecipeVisibility visibility,
                          PostVisibility postVisibility,
                          CommentParents parents,
                          AvatarPaths avatarPaths,
                          UsernameGuard usernameGuard,
                          Blocks blocks,
                          ApplicationEventPublisher events) {
        this.commentRepository = commentRepository;
        this.reactionRepository = reactionRepository;
        this.recipeRepository = recipeRepository;
        this.postRepository = postRepository;
        this.userRepository = userRepository;
        this.visibility = visibility;
        this.postVisibility = postVisibility;
        this.parents = parents;
        this.avatarPaths = avatarPaths;
        this.usernameGuard = usernameGuard;
        this.blocks = blocks;
        this.events = events;
    }

    @Transactional
    public RecipeCommentDisplayDto add(UUID userId, UUID recipeId, RecipeCommentCreateDto dto) {
        usernameGuard.require(userId);
        Recipe recipe = recipeRepository.findById(recipeId)
                .orElseThrow(() -> new ResourceNotFoundException("Recipe", recipeId));
        requireNoBlockWithOwner(recipe.getUser(), userId);
        visibility.requireApprovedForInteraction(recipe, userId);
        User author = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User", userId));
        RecipeComment saved = commentRepository.save(dto.toEntity(recipe, author));
        notifyOwner(recipe.getUser(), NotificationType.RECIPE_COMMENT, userId, null, recipeId, saved.getId());
        return RecipeCommentDisplayDto.fromEntity(saved, 0, 0, avatarPaths); // brand new: no reactions yet
    }

    @Transactional
    public RecipeCommentDisplayDto addToPost(UUID userId, UUID postId, RecipeCommentCreateDto dto) {
        usernameGuard.require(userId);
        Post post = postRepository.findById(postId)
                .orElseThrow(() -> new ResourceNotFoundException("Post", postId));
        // Before the live check: that check also refuses a block, as the plain 404, and the spec wants the 403.
        requireNoBlockWithOwner(post.getUser(), userId);
        postVisibility.requireLiveForInteraction(post, userId);
        User author = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User", userId));
        RecipeComment saved = commentRepository.save(dto.toEntity(post, author));
        notifyOwner(post.getUser(), NotificationType.POST_COMMENT, userId, postId, null, saved.getId());
        return RecipeCommentDisplayDto.fromEntity(saved, 0, 0, avatarPaths);
    }

    /** A new comment or reply tells the owner of the recipe or post; an imported recipe has no owner. */
    private void notifyOwner(User owner, NotificationType type, UUID actorId, UUID postId, UUID recipeId,
                             UUID commentId) {
        if (owner != null && !owner.getId().equals(actorId)) {
            events.publishEvent(new NotificationEvent(owner.getId(), type, actorId, postId, recipeId, commentId));
        }
    }

    /**
     * Spec 4.5: nobody comments on the recipe or post of someone in a block with them (403 comment_blocked).
     * Admins are exempt ({@link Blocks#between}); an imported recipe has no owner, so it never blocks.
     */
    private void requireNoBlockWithOwner(User owner, UUID commenterId) {
        if (owner != null && blocks.between(commenterId, owner.getId())) {
            throw new CommentBlockedException();
        }
    }

    /** Author-only. */
    @Transactional
    public RecipeCommentDisplayDto edit(UUID userId, UUID commentId, RecipeCommentCreateDto dto) {
        usernameGuard.require(userId);
        // Row lock: a report hiding this comment must not be overwritten by the edit's write, or the reverse.
        RecipeComment comment = commentRepository.findForUpdateById(commentId)
                .orElseThrow(() -> new ResourceNotFoundException("Comment", commentId));
        // Spec 4.5: no commenting on the content of someone in a block with you, and an edit is commenting. Before
        // the interaction check, as in addToPost, so a post answers the 403 rather than the plain 404. Delete stays allowed.
        requireNoBlockWithOwner(parents.ownerOf(comment), userId);
        parents.requireInteractable(comment, userId);
        if (!comment.getUser().getId().equals(userId)) {
            throw new ForbiddenOperationException("Only the author can edit a comment");
        }
        if (comment.getHiddenAt() != null) {
            throw new ForbiddenOperationException("A hidden comment can't be edited");
        }
        comment.setBody(dto.body()); // @UpdateTimestamp bumps updated_at
        RecipeComment savedComment=commentRepository.save(comment);
        return RecipeCommentDisplayDto.fromEntity(savedComment,
                reactionRepository.countLikesByCommentId(commentId),
                reactionRepository.countDislikesByCommentId(commentId),
                avatarPaths);
    }

    /**
     * Author OR recipe owner (moderation). For imported recipes the owner
     * is null, so those comment sections are author-moderated only.
     * Reactions on the comment vanish via ON DELETE CASCADE.
     */
    @Transactional
    public void delete(UUID userId, UUID commentId) {
        RecipeComment comment = commentRepository.findById(commentId)
                .orElseThrow(() -> new ResourceNotFoundException("Comment", commentId));
        parents.requireDeletable(comment, userId);

        boolean isAuthor = comment.getUser().getId().equals(userId);
        User owner = parents.ownerOf(comment);
        boolean isOwner = owner != null && owner.getId().equals(userId);

        if (!isAuthor && !isOwner) {
            throw new ForbiddenOperationException(
                    "Only the comment's author or the owner of what it sits on can delete it");
        }
        commentRepository.delete(comment);
    }

    /**
     * Paged comments with like/dislike counts. Fixed query count per page:
     * comments (+authors via @EntityGraph) in one, reaction summary GROUP BY
     * in one — never per-comment queries (see N+1 BUGFIX notes in the repos).
     * Admins get every comment; anyone else gets the shown ones plus their own hidden ones, minus those by
     * people in a block with them (spec 4.5). The owner of the recipe or post is the exception to the block
     * filter: they see every comment on their own content, so they can still delete old ones from people in a
     * block with them.
     */
    @Transactional(readOnly = true)
    public Page<RecipeCommentDisplayDto> getForRecipe(UUID viewerId, UUID recipeId, Pageable pageable) {
        Recipe recipe = requireVisibleRecipe(viewerId, recipeId);
        Page<RecipeComment> page = visibility.isAdmin(viewerId)
                ? commentRepository.findByRecipeIdOrderByCreatedAtDesc(recipeId, pageable)
                : commentRepository.findShownByRecipeId(recipeId, viewerId,
                        blockViewerFor(viewerId, recipe.getUser()), pageable);

        return withCounts(viewerId, page);
    }

    private Page<RecipeCommentDisplayDto> withCounts(UUID viewerId, Page<RecipeComment> page) {
        List<UUID> ids = page.getContent().stream().map(RecipeComment::getId).toList();
        Map<UUID, CommentReactionSummary> summaries = ids.isEmpty() ? Map.of()
                : reactionRepository.findReactionSummaries(ids).stream()
                        .collect(Collectors.toMap(CommentReactionSummary::commentId, Function.identity()));

        // One query for the whole page: which authors are in a block with the viewer (never admins, anonymous, or self).
        Set<UUID> inBlock = blocks.inBlockWith(viewerId,
                page.getContent().stream().map(c -> c.getUser().getId()).collect(Collectors.toSet()));

        return page.map(comment -> {
            CommentReactionSummary s = summaries.get(comment.getId());
            // absent from GROUP BY result = zero reactions
            return RecipeCommentDisplayDto.fromEntity(comment,
                    s != null ? s.likeCount() : 0L,
                    s != null ? s.dislikeCount() : 0L,
                    avatarPaths,
                    inBlock.contains(comment.getUser().getId()));
        });
    }

    /** Same as {@link #getForRecipe}, for a post's comments. */
    @Transactional(readOnly = true)
    public Page<RecipeCommentDisplayDto> getForPost(UUID viewerId, UUID postId, Pageable pageable) {
        Post post = requireVisiblePost(viewerId, postId);
        Page<RecipeComment> page = visibility.isAdmin(viewerId)
                ? commentRepository.findByPostIdOrderByCreatedAtDesc(postId, pageable)
                : commentRepository.findShownByPostId(postId, viewerId,
                        blockViewerFor(viewerId, post.getUser()), pageable);
        return withCounts(viewerId, page);
    }

    /** Comment id to isLike for the current user's reactions on a post's comments. */
    @Transactional(readOnly = true)
    public Map<UUID, Boolean> getMyReactionsForPost(UUID userId, UUID postId) {
        requireVisiblePost(userId, postId);
        return reactionRepository.findMyReactionsForPost(postId, userId).stream()
                .collect(Collectors.toMap(MyCommentReaction::commentId, MyCommentReaction::isLike));
    }

    /**
     * The current user's reactions on this recipe's comments, as
     * commentId -> isLike. Comments they haven't reacted to are absent.
     */
    @Transactional(readOnly = true)
    public Map<UUID, Boolean> getMyReactions(UUID userId, UUID recipeId) {
        requireVisibleRecipe(userId, recipeId);
        return reactionRepository.findMyReactionsForRecipe(recipeId, userId).stream()
                .collect(Collectors.toMap(MyCommentReaction::commentId, MyCommentReaction::isLike));
    }

    private Post requireVisiblePost(UUID viewerId, UUID postId) {
        Post post = postRepository.findById(postId)
                .orElseThrow(() -> new ResourceNotFoundException("Post", postId));
        postVisibility.requireVisible(post, viewerId);
        return post;
    }

    private Recipe requireVisibleRecipe(UUID viewerId, UUID recipeId) {
        Recipe recipe = recipeRepository.findById(recipeId)
                .orElseThrow(() -> new ResourceNotFoundException("Recipe", recipeId));
        visibility.requireVisible(recipe, viewerId);
        return recipe;
    }

    /** Null (no block filter) when the viewer owns the content, so its owner sees every comment on it. */
    private UUID blockViewerFor(UUID viewerId, User owner) {
        if (viewerId != null && owner != null && owner.getId().equals(viewerId)) {
            return null;
        }
        return blocks.viewerForQueries(viewerId);
    }
}
