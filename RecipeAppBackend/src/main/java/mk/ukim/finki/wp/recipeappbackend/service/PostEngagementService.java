package mk.ukim.finki.wp.recipeappbackend.service;

import mk.ukim.finki.wp.recipeappbackend.exception.ResourceNotFoundException;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.PostDto;
import mk.ukim.finki.wp.recipeappbackend.model.entities.Post;
import mk.ukim.finki.wp.recipeappbackend.model.entities.PostLikeId;
import mk.ukim.finki.wp.recipeappbackend.model.entities.PostSave;
import mk.ukim.finki.wp.recipeappbackend.model.entities.PostSaveId;
import mk.ukim.finki.wp.recipeappbackend.model.entities.NotificationType;
import mk.ukim.finki.wp.recipeappbackend.notification.NotificationEvent;
import mk.ukim.finki.wp.recipeappbackend.repository.PostLikeRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.PostRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.PostSaveRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.PostViewRepository;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

/**
 * Views, likes and saves on posts (spec 4.4, 4.5), plus the two post lists that hang off a person: their
 * saved posts and their profile posts. Every write refuses a hidden post for everyone, author and admins
 * included, and the writes are idempotent.
 */
@Service
@Transactional
public class PostEngagementService {

    private final PostRepository postRepository;
    private final PostLikeRepository likeRepository;
    private final PostSaveRepository saveRepository;
    private final PostViewRepository viewRepository;
    private final PostVisibility visibility;
    private final PostService postService;
    private final Blocks blocks;
    private final ApplicationEventPublisher events;

    public PostEngagementService(PostRepository postRepository,
                                 PostLikeRepository likeRepository,
                                 PostSaveRepository saveRepository,
                                 PostViewRepository viewRepository,
                                 PostVisibility visibility,
                                 PostService postService,
                                 Blocks blocks,
                                 ApplicationEventPublisher events) {
        this.postRepository = postRepository;
        this.likeRepository = likeRepository;
        this.saveRepository = saveRepository;
        this.viewRepository = viewRepository;
        this.visibility = visibility;
        this.postService = postService;
        this.blocks = blocks;
        this.events = events;
    }

    /** Records that the user saw the post; an existing view keeps its first seen_at. */
    public void view(UUID userId, UUID postId) {
        requireLive(userId, postId);
        viewRepository.insertIfAbsent(userId, postId);
    }

    public void like(UUID userId, UUID postId) {
        Post post = requireLive(userId, postId);
        int inserted = likeRepository.insertIfAbsent(userId, postId);
        // only a like that was really added tells the author; liking again changes nothing
        if (inserted > 0 && post.getUser() != null && !post.getUser().getId().equals(userId)) {
            events.publishEvent(new NotificationEvent(post.getUser().getId(), NotificationType.POST_LIKE,
                    userId, postId, null, null));
        }
    }

    public void unlike(UUID userId, UUID postId) {
        requireLive(userId, postId);
        likeRepository.deleteById(new PostLikeId(userId, postId));
    }

    public void save(UUID userId, UUID postId) {
        requireLive(userId, postId);
        saveRepository.insertIfAbsent(userId, postId);
    }

    public void unsave(UUID userId, UUID postId) {
        requireLive(userId, postId);
        saveRepository.deleteById(new PostSaveId(userId, postId));
    }

    /**
     * The user's saved posts, newest save first; a saved post that has since been hidden is left out, and so is
     * one whose author is in a block with the user, while the block lasts (spec 4.5; not for admins).
     */
    @Transactional(readOnly = true)
    public Page<PostDto> savedPosts(UUID userId, Pageable pageable) {
        Page<PostSave> page = saveRepository.findLiveByUserId(userId, blocks.viewerForQueries(userId), pageable);
        List<Post> posts = page.getContent().stream().map(PostSave::getPost).filter(Post::isLive).toList();
        return new PageImpl<>(postService.toDtos(posts, userId), pageable, page.getTotalElements());
    }

    /**
     * A person's posts, newest first. Their author also sees their hidden ones (flagged {@code hidden});
     * everyone else, signed in or not, sees live posts only. Across a block, in either direction, the list is a
     * 404 like the profile itself (spec 4.5; admins exempt): the blocker's stub lives on the profile endpoint.
     */
    @Transactional(readOnly = true)
    public Page<PostDto> profilePosts(UUID viewerId, UUID authorId, Pageable pageable) {
        if (blocks.between(viewerId, authorId)) {
            throw new ResourceNotFoundException("User", authorId);
        }
        Page<Post> page = authorId.equals(viewerId)
                ? postRepository.findByUserIdOrderByCreatedAtDescIdDesc(authorId, pageable)
                : postRepository.findLiveByUserId(authorId, blocks.viewerForQueries(viewerId), pageable);
        return new PageImpl<>(postService.toDtos(page.getContent(), viewerId), pageable, page.getTotalElements());
    }

    private Post requireLive(UUID userId, UUID postId) {
        Post post = postRepository.findById(postId).orElseThrow(() -> new ResourceNotFoundException("Post", postId));
        visibility.requireLiveForInteraction(post, userId);
        return post;
    }
}
