package mk.ukim.finki.wp.recipeappbackend.service;

import mk.ukim.finki.wp.recipeappbackend.profile.UsernameGuard;
import mk.ukim.finki.wp.recipeappbackend.exception.ForbiddenOperationException;
import mk.ukim.finki.wp.recipeappbackend.exception.PostException;
import mk.ukim.finki.wp.recipeappbackend.exception.ResourceNotFoundException;
import mk.ukim.finki.wp.recipeappbackend.model.createDTO.PostCreateDto;
import mk.ukim.finki.wp.recipeappbackend.model.createDTO.PostUpdateDto;
import mk.ukim.finki.wp.recipeappbackend.model.createDTO.RecipeVideoCreateDto;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.CanPostDto;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.PostDto;
import mk.ukim.finki.wp.recipeappbackend.model.entities.Post;
import mk.ukim.finki.wp.recipeappbackend.model.entities.Recipe;
import mk.ukim.finki.wp.recipeappbackend.model.entities.User;
import mk.ukim.finki.wp.recipeappbackend.model.projection.PostCount;
import mk.ukim.finki.wp.recipeappbackend.photo.RecipeVideoPaths;
import mk.ukim.finki.wp.recipeappbackend.profile.AvatarPaths;
import mk.ukim.finki.wp.recipeappbackend.repository.FollowRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.PostLikeRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.PostRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.PostSaveRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.RecipeCommentRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.RecipeRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.UserRepository;
import mk.ukim.finki.wp.recipeappbackend.storage.StorageGuard;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Video posts (spec 4.1 to 4.3, 4.7): creating, editing, deleting and reading, plus the batched
 * {@link #toDtos} that the feed, profile and saved lists reuse.
 * <p>
 * {@code create} checks, in this order: the caption (400 {@code invalid_post}), the video paths
 * ({@code InvalidVideoException}), the recipe (400 {@code invalid_recipe}), the rolling daily limit (429
 * {@code post_limit}), then the storage budget (507 {@code storage_full}). Edit and delete take the post's row
 * lock first. Delete publishes {@link PostFilesDeletedEvent} inside the transaction; the files go after commit.
 */
@Service
@Transactional
public class PostService {

    static final int MAX_CAPTION = 300;
    static final int DAILY_LIMIT = 5;

    private final PostRepository postRepository;
    private final PostLikeRepository likeRepository;
    private final PostSaveRepository saveRepository;
    private final RecipeCommentRepository commentRepository;
    private final RecipeRepository recipeRepository;
    private final UserRepository userRepository;
    private final FollowRepository followRepository;
    private final RecipeVideoPaths videoPaths;
    private final AvatarPaths avatarPaths;
    private final PostVisibility visibility;
    private final StorageGuard storageGuard;
    private final ApplicationEventPublisher events;
    private final UsernameGuard usernameGuard;
    private final Clock clock;

    @Autowired
    public PostService(PostRepository postRepository,
                       PostLikeRepository likeRepository,
                       PostSaveRepository saveRepository,
                       RecipeCommentRepository commentRepository,
                       RecipeRepository recipeRepository,
                       UserRepository userRepository,
                       FollowRepository followRepository,
                       RecipeVideoPaths videoPaths,
                       AvatarPaths avatarPaths,
                       PostVisibility visibility,
                       StorageGuard storageGuard,
                       ApplicationEventPublisher events,
                       UsernameGuard usernameGuard) {
        this(postRepository, likeRepository, saveRepository, commentRepository, recipeRepository, userRepository,
                followRepository, videoPaths, avatarPaths, visibility, storageGuard, events, usernameGuard, Clock.systemUTC());
    }

    PostService(PostRepository postRepository,
                PostLikeRepository likeRepository,
                PostSaveRepository saveRepository,
                RecipeCommentRepository commentRepository,
                RecipeRepository recipeRepository,
                UserRepository userRepository,
                FollowRepository followRepository,
                RecipeVideoPaths videoPaths,
                AvatarPaths avatarPaths,
                PostVisibility visibility,
                StorageGuard storageGuard,
                ApplicationEventPublisher events,
                UsernameGuard usernameGuard,
                Clock clock) {
        this.postRepository = postRepository;
        this.likeRepository = likeRepository;
        this.saveRepository = saveRepository;
        this.commentRepository = commentRepository;
        this.recipeRepository = recipeRepository;
        this.userRepository = userRepository;
        this.followRepository = followRepository;
        this.videoPaths = videoPaths;
        this.avatarPaths = avatarPaths;
        this.visibility = visibility;
        this.storageGuard = storageGuard;
        this.events = events;
        this.usernameGuard = usernameGuard;
        this.clock = clock;
    }

    public PostDto create(UUID userId, PostCreateDto dto) {
        usernameGuard.require(userId);
        String caption = cleanCaption(dto.caption());
        RecipeVideoCreateDto video = videoPaths.validate(userId, dto.video());
        Recipe recipe = liveRecipeOrNull(dto.recipeId());
        if (dailyCount(userId) >= DAILY_LIMIT) {
            throw PostException.limit();
        }
        if (storageGuard.isFull()) {
            throw PostException.storageFull();
        }
        User author = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User", userId));
        Post post = postRepository.save(Post.builder()
                .user(author)
                .caption(caption)
                .videoPath(video.path())
                .videoPosterPath(video.posterPath())
                .videoDurationSeconds(video.durationSeconds())
                .recipe(recipe)
                .build());
        return toDtos(List.of(post), userId).get(0);
    }

    public PostDto update(UUID userId, UUID postId, PostUpdateDto dto) {
        usernameGuard.require(userId);
        Post post = lockedPost(postId);
        requireAuthor(post, userId);
        post.setCaption(cleanCaption(dto.caption()));
        // PostDto hides a recipe that is no longer live, so the client sends null for it: keep that link then.
        boolean keepHiddenLink = dto.recipeId() == null && post.getRecipe() != null && !post.getRecipe().isLive();
        if (!keepHiddenLink) {
            post.setRecipe(liveRecipeOrNull(dto.recipeId()));
        }
        // hiddenAt is left alone: an edit never un-hides a post
        return toDtos(List.of(postRepository.save(post)), userId).get(0);
    }

    public void delete(UUID userId, UUID postId) {
        Post post = lockedPost(postId);
        requireAuthor(post, userId);
        events.publishEvent(new PostFilesDeletedEvent(post.getVideoPath(), post.getVideoPosterPath()));
        postRepository.delete(post);
    }

    @Transactional(readOnly = true)
    public PostDto get(UUID viewerId, UUID postId) {
        Post post = postRepository.findById(postId)
                .orElseThrow(() -> new ResourceNotFoundException("Post", postId));
        visibility.requireVisible(post, viewerId);
        return toDtos(List.of(post), viewerId).get(0);
    }

    /** Runs the storage guard and the daily limit without creating anything. Storage is reported first. */
    @Transactional(readOnly = true)
    public CanPostDto canPost(UUID userId) {
        if (storageGuard.isFull()) {
            return new CanPostDto(false, PostException.STORAGE_FULL);
        }
        if (dailyCount(userId) >= DAILY_LIMIT) {
            return new CanPostDto(false, PostException.POST_LIMIT);
        }
        return new CanPostDto(true, null);
    }

    /**
     * Posts (already visible to the viewer) as the feed shows them, with one query each for like counts,
     * comment counts, liked ids, saved ids and the followed authors. A null viewer is anonymous. The recipe link is kept only
     * while that recipe is live.
     */
    @Transactional(readOnly = true)
    public List<PostDto> toDtos(List<Post> posts, UUID viewerId) {
        if (posts.isEmpty()) {
            return List.of();
        }
        List<UUID> ids = posts.stream().map(Post::getId).toList();
        Map<UUID, Long> likeCounts = toMap(likeRepository.countByPostIds(ids));
        Map<UUID, Long> commentCounts = toMap(commentRepository.countLiveByPostIds(ids));
        Set<UUID> liked = viewerId == null ? Set.of() : new HashSet<>(likeRepository.findLikedPostIds(viewerId, ids));
        Set<UUID> saved = viewerId == null ? Set.of() : new HashSet<>(saveRepository.findSavedPostIds(viewerId, ids));
        Set<UUID> followed = followedAuthors(posts, viewerId);
        return posts.stream()
                .map(p -> toDto(p, viewerId, likeCounts, commentCounts, liked, saved, followed))
                .toList();
    }

    /** The authors of {@code posts} the viewer follows, in one query; none signed out, and never the viewer. */
    private Set<UUID> followedAuthors(List<Post> posts, UUID viewerId) {
        if (viewerId == null) {
            return Set.of();
        }
        Set<UUID> authorIds = posts.stream()
                .map(Post::getUser)
                .filter(u -> u != null && !viewerId.equals(u.getId()))
                .map(User::getId)
                .collect(Collectors.toSet());
        return authorIds.isEmpty() ? Set.of() : new HashSet<>(followRepository.findFolloweeIds(viewerId, authorIds));
    }

    private PostDto toDto(Post post, UUID viewerId, Map<UUID, Long> likeCounts, Map<UUID, Long> commentCounts,
                          Set<UUID> liked, Set<UUID> saved, Set<UUID> followed) {
        User author = post.getUser();
        Recipe recipe = post.getRecipe();
        boolean linked = recipe != null && recipe.isLive();
        boolean mine = viewerId != null && author != null && viewerId.equals(author.getId());
        return new PostDto(
                post.getId(),
                post.getCaption(),
                videoPaths.publicUrl(post.getVideoPath()),
                videoPaths.publicUrl(post.getVideoPosterPath()),
                post.getVideoDurationSeconds(),
                author == null ? null : author.getId(),
                author == null ? null : author.getUsername(),
                author == null ? null : avatarPaths.publicUrl(author.getAvatarPath()),
                post.getCreatedAt(),
                likeCounts.getOrDefault(post.getId(), 0L),
                commentCounts.getOrDefault(post.getId(), 0L),
                liked.contains(post.getId()),
                saved.contains(post.getId()),
                linked ? recipe.getId() : null,
                linked ? recipe.getTitle() : null,
                mine,
                !post.isLive() && visibility.canSee(post, viewerId),
                !mine && author != null && followed.contains(author.getId()));
    }

    private static Map<UUID, Long> toMap(Collection<PostCount> counts) {
        return counts.stream().collect(Collectors.toMap(PostCount::postId, PostCount::count, Long::sum));
    }

    private Post lockedPost(UUID postId) {
        return postRepository.findForUpdateById(postId)
                .orElseThrow(() -> new ResourceNotFoundException("Post", postId));
    }

    private static void requireAuthor(Post post, UUID userId) {
        if (post.getUser() == null || !post.getUser().getId().equals(userId)) {
            throw new ForbiddenOperationException("Only the author can change a post");
        }
    }

    private static String cleanCaption(String caption) {
        if (caption == null) {
            return null;
        }
        String trimmed = caption.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.length() > MAX_CAPTION) {
            throw PostException.invalid("Captions can be up to " + MAX_CAPTION + " characters.");
        }
        return trimmed;
    }

    private Recipe liveRecipeOrNull(UUID recipeId) {
        if (recipeId == null) {
            return null;
        }
        return recipeRepository.findById(recipeId).filter(Recipe::isLive).orElseThrow(PostException::invalidRecipe);
    }

    private long dailyCount(UUID userId) {
        return postRepository.countByUserIdAndCreatedAtAfter(userId, OffsetDateTime.now(clock).minusHours(24));
    }
}
