package mk.ukim.finki.wp.recipeappbackend.service;

import mk.ukim.finki.wp.recipeappbackend.exception.PostUnavailableException;
import mk.ukim.finki.wp.recipeappbackend.exception.ResourceNotFoundException;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.PostDto;
import mk.ukim.finki.wp.recipeappbackend.model.entities.Post;
import mk.ukim.finki.wp.recipeappbackend.model.entities.PostLikeId;
import mk.ukim.finki.wp.recipeappbackend.model.entities.PostSave;
import mk.ukim.finki.wp.recipeappbackend.model.entities.PostSaveId;
import mk.ukim.finki.wp.recipeappbackend.model.entities.User;
import mk.ukim.finki.wp.recipeappbackend.repository.BlockRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.PostLikeRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.PostRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.PostSaveRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.PostViewRepository;
import mk.ukim.finki.wp.recipeappbackend.model.entities.NotificationType;
import mk.ukim.finki.wp.recipeappbackend.notification.NotificationEvent;
import org.springframework.context.ApplicationEventPublisher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@SuppressWarnings("unchecked")
class PostEngagementServiceTest {

    private static final UUID USER_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID OTHER_ID = UUID.fromString("99999999-9999-9999-9999-999999999999");
    private static final UUID ADMIN_ID = UUID.fromString("44444444-4444-4444-4444-444444444444");
    private static final UUID POST_ID = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private static final OffsetDateTime NOW = OffsetDateTime.of(2026, 11, 8, 12, 0, 0, 0, ZoneOffset.UTC);

    private PostRepository posts;
    private PostLikeRepository likes;
    private PostSaveRepository saves;
    private PostViewRepository views;
    private PostService postService;
    private BlockRepository blockRepository;
    private PostEngagementService service;
    private ApplicationEventPublisher events;
    private User author;

    @BeforeEach
    void setUp() {
        posts = mock(PostRepository.class);
        likes = mock(PostLikeRepository.class);
        saves = mock(PostSaveRepository.class);
        views = mock(PostViewRepository.class);
        postService = mock(PostService.class);
        author = User.builder().id(USER_ID).firstName("Ana").lastName("Petrova").build();
        blockRepository = mock(BlockRepository.class);
        RecipeVisibility recipeVisibility = mock(RecipeVisibility.class);
        when(recipeVisibility.isAdmin(ADMIN_ID)).thenReturn(true);
        Blocks blocks = new Blocks(blockRepository, recipeVisibility);
        events = mock(ApplicationEventPublisher.class);
        service = new PostEngagementService(posts, likes, saves, views,
                new PostVisibility(recipeVisibility, blocks), postService, blocks, events);
        when(postService.toDtos(any(), any())).thenAnswer(inv -> ((List<Post>) inv.getArgument(0)).stream()
                .map(p -> dto(p.getId())).toList());
    }

    private Post post(UUID id, boolean hidden) {
        return Post.builder().id(id).user(author).createdAt(NOW).hiddenAt(hidden ? NOW : null).build();
    }

    private static PostDto dto(UUID id) {
        return new PostDto(id, null, "v", "p", 5, USER_ID, "ana", null, NOW, 0, 0, false, false, null, null,
                false, false, false);
    }

    private void postExists(boolean hidden) {
        when(posts.findById(POST_ID)).thenReturn(Optional.of(post(POST_ID, hidden)));
    }

    @Test
    void like_isIdempotent() {
        postExists(false);

        service.like(OTHER_ID, POST_ID);
        service.like(OTHER_ID, POST_ID);
        service.unlike(OTHER_ID, POST_ID);
        service.unlike(OTHER_ID, POST_ID);

        // the insert is ON CONFLICT DO NOTHING and deleting a missing row is a no-op, so repeating is safe
        verify(likes, times(2)).insertIfAbsent(OTHER_ID, POST_ID);
        verify(likes, times(2)).deleteById(new PostLikeId(OTHER_ID, POST_ID));
    }

    @Test
    void save_andUnsave_workOnALivePost() {
        postExists(false);

        service.save(OTHER_ID, POST_ID);
        service.unsave(OTHER_ID, POST_ID);

        verify(saves).insertIfAbsent(OTHER_ID, POST_ID);
        verify(saves).deleteById(new PostSaveId(OTHER_ID, POST_ID));
    }

    @Test
    void like_hiddenPost_isUnavailable() {
        postExists(true);

        // refused even for the author
        assertThatThrownBy(() -> service.like(USER_ID, POST_ID)).isInstanceOf(PostUnavailableException.class);
        assertThatThrownBy(() -> service.unlike(USER_ID, POST_ID)).isInstanceOf(PostUnavailableException.class);
        assertThatThrownBy(() -> service.save(USER_ID, POST_ID)).isInstanceOf(PostUnavailableException.class);
        assertThatThrownBy(() -> service.unsave(USER_ID, POST_ID)).isInstanceOf(PostUnavailableException.class);

        verifyNoInteractions(likes, saves);
    }

    @Test
    void view_hiddenPost_isUnavailable() {
        postExists(true);

        assertThatThrownBy(() -> service.view(OTHER_ID, POST_ID)).isInstanceOf(PostUnavailableException.class);

        verifyNoInteractions(views);
    }

    @Test
    void view_livePost_recordsIt() {
        postExists(false);

        service.view(OTHER_ID, POST_ID);

        verify(views).insertIfAbsent(OTHER_ID, POST_ID);
    }

    @Test
    void savedPosts_leaveOutHidden() {
        Pageable pageable = PageRequest.of(0, 12);
        PostSave liveSave = new PostSave();
        liveSave.setPost(post(POST_ID, false));
        PostSave hiddenSave = new PostSave();
        hiddenSave.setPost(post(UUID.randomUUID(), true)); // hidden since the query ran
        when(saves.findLiveByUserId(USER_ID, USER_ID, pageable))
                .thenReturn(new PageImpl<>(List.of(liveSave, hiddenSave), pageable, 2));

        Page<PostDto> page = service.savedPosts(USER_ID, pageable);

        assertThat(page.getContent()).extracting(PostDto::id).containsExactly(POST_ID);
    }

    @Test
    void profilePosts_authorSeesHiddenWithFlag_strangerDoesNot() {
        Pageable pageable = PageRequest.of(0, 12);
        when(posts.findByUserIdOrderByCreatedAtDescIdDesc(USER_ID, pageable))
                .thenReturn(new PageImpl<>(List.of(post(POST_ID, true)), pageable, 1));
        when(posts.findLiveByUserId(any(), any(), any())).thenReturn(new PageImpl<>(List.of(), pageable, 0));

        Page<PostDto> own = service.profilePosts(USER_ID, USER_ID, pageable);
        Page<PostDto> stranger = service.profilePosts(OTHER_ID, USER_ID, pageable);
        Page<PostDto> anonymous = service.profilePosts(null, USER_ID, pageable);

        assertThat(own.getContent()).extracting(PostDto::id).containsExactly(POST_ID);
        verify(postService).toDtos(any(), eq(USER_ID)); // the DTO builder flags hidden ones for the author
        assertThat(stranger.getContent()).isEmpty();
        assertThat(anonymous.getContent()).isEmpty();
        verify(posts, times(1)).findByUserIdOrderByCreatedAtDescIdDesc(USER_ID, pageable);
        verify(posts).findLiveByUserId(USER_ID, OTHER_ID, pageable);
        verify(posts).findLiveByUserId(USER_ID, null, pageable);
    }

    // ---- blocks (spec 4.5) ----

    @Test
    void likeSaveAndView_acrossABlock_areUnavailable() {
        postExists(false);
        when(blockRepository.existsBetween(OTHER_ID, USER_ID)).thenReturn(true);

        assertThatThrownBy(() -> service.like(OTHER_ID, POST_ID)).isInstanceOf(PostUnavailableException.class);
        assertThatThrownBy(() -> service.save(OTHER_ID, POST_ID)).isInstanceOf(PostUnavailableException.class);
        assertThatThrownBy(() -> service.view(OTHER_ID, POST_ID)).isInstanceOf(PostUnavailableException.class);

        verifyNoInteractions(likes, saves, views);
    }

    @Test
    void savedPosts_filterBlocksForTheOwner_butNotForAnAdmin() {
        Pageable pageable = PageRequest.of(0, 12);
        when(saves.findLiveByUserId(any(), any(), any())).thenReturn(Page.empty());

        service.savedPosts(OTHER_ID, pageable);
        service.savedPosts(ADMIN_ID, pageable);

        verify(saves).findLiveByUserId(OTHER_ID, OTHER_ID, pageable);
        verify(saves).findLiveByUserId(ADMIN_ID, null, pageable);
    }

    @Test
    void profilePosts_acrossABlock_isNotFound_inEitherDirection() {
        Pageable pageable = PageRequest.of(0, 12);
        // one row covers both directions: existsBetween is symmetric
        when(blockRepository.existsBetween(OTHER_ID, USER_ID)).thenReturn(true);

        assertThatThrownBy(() -> service.profilePosts(OTHER_ID, USER_ID, pageable))
                .isInstanceOf(ResourceNotFoundException.class);
        verifyNoInteractions(postService);
    }

    @Test
    void profilePosts_forAnAdmin_ignoresBlocks() {
        Pageable pageable = PageRequest.of(0, 12);
        when(blockRepository.existsBetween(any(), any())).thenReturn(true);
        when(posts.findLiveByUserId(any(), any(), any())).thenReturn(Page.empty());

        service.profilePosts(ADMIN_ID, USER_ID, pageable);

        verify(posts).findLiveByUserId(USER_ID, null, pageable);
    }

    @Test
    void like_newLike_publishesAPostLikeEventForTheAuthor() {
        postExists(false);
        when(likes.insertIfAbsent(OTHER_ID, POST_ID)).thenReturn(1);

        service.like(OTHER_ID, POST_ID);

        verify(events).publishEvent(new NotificationEvent(USER_ID, NotificationType.POST_LIKE, OTHER_ID,
                POST_ID, null, null));
    }

    @Test
    void like_alreadyLiked_publishesNothing() {
        postExists(false);
        when(likes.insertIfAbsent(OTHER_ID, POST_ID)).thenReturn(0);

        service.like(OTHER_ID, POST_ID);

        verifyNoInteractions(events);
    }

    @Test
    void like_ownPost_publishesNothing() {
        postExists(false);
        when(likes.insertIfAbsent(USER_ID, POST_ID)).thenReturn(1);

        service.like(USER_ID, POST_ID);

        verifyNoInteractions(events);
    }
}
