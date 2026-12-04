package mk.ukim.finki.wp.recipeappbackend.service;

import mk.ukim.finki.wp.recipeappbackend.profile.UsernameGuard;
import mk.ukim.finki.wp.recipeappbackend.profile.AvatarPaths;
import mk.ukim.finki.wp.recipeappbackend.exception.ForbiddenOperationException;
import mk.ukim.finki.wp.recipeappbackend.exception.PostException;
import mk.ukim.finki.wp.recipeappbackend.exception.PostUnavailableException;
import mk.ukim.finki.wp.recipeappbackend.model.RecipeStatus;
import mk.ukim.finki.wp.recipeappbackend.model.createDTO.PostCreateDto;
import mk.ukim.finki.wp.recipeappbackend.model.createDTO.PostUpdateDto;
import mk.ukim.finki.wp.recipeappbackend.model.createDTO.RecipeVideoCreateDto;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.CanPostDto;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.PostDto;
import mk.ukim.finki.wp.recipeappbackend.model.entities.Post;
import mk.ukim.finki.wp.recipeappbackend.model.entities.Recipe;
import mk.ukim.finki.wp.recipeappbackend.model.entities.User;
import mk.ukim.finki.wp.recipeappbackend.model.projection.PostCount;
import mk.ukim.finki.wp.recipeappbackend.photo.InvalidVideoException;
import mk.ukim.finki.wp.recipeappbackend.photo.RecipeVideoPaths;
import mk.ukim.finki.wp.recipeappbackend.repository.FollowRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.PostLikeRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.PostRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.PostSaveRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.RecipeCommentRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.RecipeRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.UserRepository;
import mk.ukim.finki.wp.recipeappbackend.storage.StorageGuard;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Spec 4.1 to 4.3: posting rules and their order, editing, deleting, visibility and the batched DTOs. */
class PostServiceTest {
    private final UsernameGuard usernameGuard = org.mockito.Mockito.mock(UsernameGuard.class);


    private static final UUID USER_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID OTHER_ID = UUID.fromString("99999999-9999-9999-9999-999999999999");
    private static final UUID RECIPE_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID POST_ID = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private static final String CLIP = USER_ID + "/aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa.mp4";
    private static final String POSTER = USER_ID + "/aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa.jpg";
    private static final String BASE = "https://example.test/videos";
    private static final Instant NOW = Instant.parse("2026-11-08T12:00:00Z");

    private PostRepository posts;
    private PostLikeRepository likes;
    private PostSaveRepository saves;
    private RecipeCommentRepository comments;
    private RecipeRepository recipes;
    private UserRepository users;
    private FollowRepository follows;
    private StorageGuard storage;
    private RecipeVisibility recipeVisibility;
    private ApplicationEventPublisher events;
    private PostService service;
    private User author;

    @BeforeEach
    void setUp() {
        posts = mock(PostRepository.class);
        likes = mock(PostLikeRepository.class);
        saves = mock(PostSaveRepository.class);
        comments = mock(RecipeCommentRepository.class);
        recipes = mock(RecipeRepository.class);
        users = mock(UserRepository.class);
        follows = mock(FollowRepository.class);
        storage = mock(StorageGuard.class);
        recipeVisibility = mock(RecipeVisibility.class);
        events = mock(ApplicationEventPublisher.class);
        author = User.builder().id(USER_ID).firstName("Ana").lastName("Petrova").build();
        author.setUsername("ana");
        author.setAvatarPath(USER_ID + "/a.jpg");
        when(users.findById(USER_ID)).thenReturn(Optional.of(author));
        when(posts.save(any(Post.class))).thenAnswer(inv -> {
            Post p = inv.getArgument(0);
            if (p.getId() == null) {
                p.setId(POST_ID);
            }
            if (p.getCreatedAt() == null) {
                p.setCreatedAt(OffsetDateTime.ofInstant(NOW, ZoneOffset.UTC));
            }
            return p;
        });
        service = new PostService(posts, likes, saves, comments, recipes, users, follows, new RecipeVideoPaths(BASE), new AvatarPaths("https://x/avatars"),
                new PostVisibility(recipeVisibility, mock(Blocks.class)), storage, events, usernameGuard, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static RecipeVideoCreateDto video() {
        return new RecipeVideoCreateDto(CLIP, POSTER, 30);
    }

    private static Recipe liveRecipe() {
        return Recipe.builder().id(RECIPE_ID).title("Shopska").status(RecipeStatus.APPROVED).build();
    }

    private Post post(boolean hidden) {
        return Post.builder().id(POST_ID).user(author).caption("hi").videoPath(CLIP).videoPosterPath(POSTER)
                .videoDurationSeconds(30).createdAt(OffsetDateTime.ofInstant(NOW, ZoneOffset.UTC))
                .hiddenAt(hidden ? OffsetDateTime.ofInstant(NOW, ZoneOffset.UTC) : null).build();
    }

    @Test
    void create_trimsCaptionAndBlankIsNull() {
        service.create(USER_ID, new PostCreateDto("  tasty  ", null, video()));
        service.create(USER_ID, new PostCreateDto("   ", null, video()));

        ArgumentCaptor<Post> saved = ArgumentCaptor.forClass(Post.class);
        verify(posts, times(2)).save(saved.capture());
        assertThat(saved.getAllValues().get(0).getCaption()).isEqualTo("tasty");
        assertThat(saved.getAllValues().get(1).getCaption()).isNull();
    }

    @Test
    void create_captionOver300_isInvalidPost() {
        PostException ex = (PostException) catchThrowable(
                () -> service.create(USER_ID, new PostCreateDto("x".repeat(301), null, video())));

        assertThat(ex.getCode()).isEqualTo("invalid_post");
        assertThat(ex.getStatus().value()).isEqualTo(400);
        verify(posts, never()).save(any());
    }

    @Test
    void create_recipeNotLive_isInvalidRecipe() {
        Recipe pending = Recipe.builder().id(RECIPE_ID).title("x").status(RecipeStatus.PENDING).build();
        when(recipes.findById(RECIPE_ID)).thenReturn(Optional.of(pending));

        PostException ex = (PostException) catchThrowable(
                () -> service.create(USER_ID, new PostCreateDto(null, RECIPE_ID, video())));

        assertThat(ex.getCode()).isEqualTo("invalid_recipe");
    }

    @Test
    void create_missingRecipe_isInvalidRecipe() {
        when(recipes.findById(RECIPE_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.create(USER_ID, new PostCreateDto(null, RECIPE_ID, video())))
                .isInstanceOf(PostException.class);
    }

    @Test
    void create_sixthIn24h_isPostLimit() {
        when(posts.countByUserIdAndCreatedAtAfter(USER_ID, OffsetDateTime.ofInstant(NOW.minusSeconds(86400), ZoneOffset.UTC)))
                .thenReturn(5L);

        PostException ex = (PostException) catchThrowable(
                () -> service.create(USER_ID, new PostCreateDto(null, null, video())));

        assertThat(ex.getCode()).isEqualTo("post_limit");
        assertThat(ex.getStatus().value()).isEqualTo(429);
    }

    @Test
    void create_fifthIn24h_isAllowed() {
        when(posts.countByUserIdAndCreatedAtAfter(any(), any())).thenReturn(4L);

        assertThat(service.create(USER_ID, new PostCreateDto(null, null, video()))).isNotNull();
    }

    @Test
    void create_storageFull_isStorageFull() {
        when(storage.isFull()).thenReturn(true);

        PostException ex = (PostException) catchThrowable(
                () -> service.create(USER_ID, new PostCreateDto(null, null, video())));

        assertThat(ex.getCode()).isEqualTo("storage_full");
        assertThat(ex.getStatus().value()).isEqualTo(507);
        verify(posts, never()).save(any());
    }

    @Test
    void create_checksRunInOrder_limitBeforeStorage() {
        when(posts.countByUserIdAndCreatedAtAfter(any(), any())).thenReturn(5L);
        when(storage.isFull()).thenReturn(true);

        PostException ex = (PostException) catchThrowable(
                () -> service.create(USER_ID, new PostCreateDto(null, null, video())));

        assertThat(ex.getCode()).isEqualTo("post_limit");
    }

    @Test
    void create_badVideoPath_throwsInvalidVideo() {
        RecipeVideoCreateDto foreign = new RecipeVideoCreateDto(OTHER_ID + "/aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa.mp4",
                POSTER, 30);

        assertThatThrownBy(() -> service.create(USER_ID, new PostCreateDto(null, null, foreign)))
                .isInstanceOf(InvalidVideoException.class);
        verify(posts, never()).save(any());
    }

    @Test
    void create_returnsLiveDtoWithRecipeLink() {
        when(recipes.findById(RECIPE_ID)).thenReturn(Optional.of(liveRecipe()));

        PostDto dto = service.create(USER_ID, new PostCreateDto("yum", RECIPE_ID, video()));

        assertThat(dto.id()).isEqualTo(POST_ID);
        assertThat(dto.caption()).isEqualTo("yum");
        assertThat(dto.videoUrl()).isEqualTo(BASE + "/" + CLIP);
        assertThat(dto.posterUrl()).isEqualTo(BASE + "/" + POSTER);
        assertThat(dto.durationSeconds()).isEqualTo(30);
        assertThat(dto.authorId()).isEqualTo(USER_ID);
        assertThat(dto.authorUsername()).isEqualTo("ana");
        assertThat(dto.authorAvatarUrl()).isEqualTo("https://x/avatars/" + USER_ID + "/a.jpg");
        assertThat(dto.recipeId()).isEqualTo(RECIPE_ID);
        assertThat(dto.recipeTitle()).isEqualTo("Shopska");
        assertThat(dto.mine()).isTrue();
        assertThat(dto.hidden()).isFalse();
        assertThat(dto.likeCount()).isZero();
        assertThat(dto.commentCount()).isZero();
    }

    @Test
    void update_byStranger_isForbidden() {
        when(posts.findForUpdateById(POST_ID)).thenReturn(Optional.of(post(false)));

        assertThatThrownBy(() -> service.update(OTHER_ID, POST_ID, new PostUpdateDto("x", null)))
                .isInstanceOf(ForbiddenOperationException.class);
        verify(posts, never()).save(any());
    }

    @Test
    void update_keepsHiddenAt() {
        Post hidden = post(true);
        OffsetDateTime hiddenAt = hidden.getHiddenAt();
        when(posts.findForUpdateById(POST_ID)).thenReturn(Optional.of(hidden));
        when(recipes.findById(RECIPE_ID)).thenReturn(Optional.of(liveRecipe()));

        PostDto dto = service.update(USER_ID, POST_ID, new PostUpdateDto(" new ", RECIPE_ID));

        assertThat(hidden.getHiddenAt()).isEqualTo(hiddenAt);
        assertThat(hidden.getCaption()).isEqualTo("new");
        assertThat(hidden.getRecipe().getId()).isEqualTo(RECIPE_ID);
        assertThat(dto.hidden()).isTrue();
    }

    @Test
    void update_clearsRecipeWhenNull() {
        Post p = post(false);
        p.setRecipe(liveRecipe());
        when(posts.findForUpdateById(POST_ID)).thenReturn(Optional.of(p));

        service.update(USER_ID, POST_ID, new PostUpdateDto("hi", null));

        assertThat(p.getRecipe()).isNull();
    }

    @Test
    void update_nullRecipeId_keepsNonLiveLink() {
        Post p = post(false);
        Recipe pending = Recipe.builder().id(RECIPE_ID).title("Shopska").status(RecipeStatus.PENDING).build();
        p.setRecipe(pending);
        when(posts.findForUpdateById(POST_ID)).thenReturn(Optional.of(p));

        service.update(USER_ID, POST_ID, new PostUpdateDto("hi", null));

        assertThat(p.getRecipe()).isSameAs(pending);
    }

    @Test
    void update_nullRecipeId_clearsLiveLink() {
        Post p = post(false);
        p.setRecipe(liveRecipe());
        when(posts.findForUpdateById(POST_ID)).thenReturn(Optional.of(p));

        service.update(USER_ID, POST_ID, new PostUpdateDto("hi", null));

        assertThat(p.getRecipe()).isNull();
    }

    @Test
    void delete_publishesFilesEventWithBothPaths() {
        Post p = post(false);
        when(posts.findForUpdateById(POST_ID)).thenReturn(Optional.of(p));

        service.delete(USER_ID, POST_ID);

        verify(posts).delete(p);
        ArgumentCaptor<Object> event = ArgumentCaptor.forClass(Object.class);
        verify(events).publishEvent(event.capture());
        assertThat(event.getValue()).isEqualTo(new PostFilesDeletedEvent(CLIP, POSTER));
    }

    @Test
    void delete_byStranger_isForbiddenAndPublishesNothing() {
        when(posts.findForUpdateById(POST_ID)).thenReturn(Optional.of(post(false)));

        assertThatThrownBy(() -> service.delete(OTHER_ID, POST_ID)).isInstanceOf(ForbiddenOperationException.class);
        verify(posts, never()).delete(any(Post.class));
        verify(events, never()).publishEvent(any(Object.class));
    }

    @Test
    void get_hiddenPost_strangerGetsUnavailable_authorAndAdminSeeIt() {
        when(posts.findById(POST_ID)).thenReturn(Optional.of(post(true)));
        when(recipeVisibility.isAdmin(OTHER_ID)).thenReturn(false);

        assertThatThrownBy(() -> service.get(OTHER_ID, POST_ID)).isInstanceOf(PostUnavailableException.class);
        assertThatThrownBy(() -> service.get(null, POST_ID)).isInstanceOf(PostUnavailableException.class);
        assertThat(service.get(USER_ID, POST_ID).hidden()).isTrue();

        when(recipeVisibility.isAdmin(OTHER_ID)).thenReturn(true);
        PostDto adminView = service.get(OTHER_ID, POST_ID);
        assertThat(adminView.hidden()).isTrue();
        assertThat(adminView.mine()).isFalse();
    }

    @Test
    void toDtos_hidesLinkWhenRecipeHidden() {
        Recipe hiddenRecipe = Recipe.builder().id(RECIPE_ID).title("Secret").status(RecipeStatus.APPROVED)
                .hiddenAt(OffsetDateTime.ofInstant(NOW, ZoneOffset.UTC)).build();
        Post p = post(false);
        p.setRecipe(hiddenRecipe);

        PostDto dto = service.toDtos(List.of(p), USER_ID).get(0);

        assertThat(dto.recipeId()).isNull();
        assertThat(dto.recipeTitle()).isNull();
    }

    @Test
    void toDtos_countsAndFlagsInOneQueryEach() {
        Post p = post(false);
        when(likes.countByPostIds(anyCollection())).thenReturn(List.of(new PostCount(POST_ID, 7)));
        when(comments.countLiveByPostIds(anyCollection())).thenReturn(List.of(new PostCount(POST_ID, 3)));
        when(likes.findLikedPostIds(OTHER_ID, List.of(POST_ID))).thenReturn(List.of(POST_ID));
        when(saves.findSavedPostIds(OTHER_ID, List.of(POST_ID))).thenReturn(List.of());

        PostDto dto = service.toDtos(List.of(p), OTHER_ID).get(0);

        assertThat(dto.likeCount()).isEqualTo(7);
        assertThat(dto.commentCount()).isEqualTo(3);
        assertThat(dto.likedByMe()).isTrue();
        assertThat(dto.savedByMe()).isFalse();
        assertThat(dto.mine()).isFalse();
        verify(likes, times(1)).countByPostIds(anyCollection());
        verify(comments, times(1)).countLiveByPostIds(anyCollection());
    }

    @Test
    void toDtos_anonymousViewerSkipsPerViewerQueries() {
        service.toDtos(List.of(post(false)), null);

        verify(likes, never()).findLikedPostIds(any(), anyCollection());
        verify(saves, never()).findSavedPostIds(any(), anyCollection());
    }

    @Test
    void toDtos_authorFollowedByMe_fromOneLookupForThePage_neverForMyOwnPosts() {
        UUID followedId = UUID.fromString("44444444-4444-4444-4444-444444444444");
        UUID strangerId = UUID.fromString("55555555-5555-5555-5555-555555555555");
        User followed = User.builder().id(followedId).build();
        User stranger = User.builder().id(strangerId).build();
        Post mine = post(false);
        Post byFollowed = Post.builder().id(UUID.randomUUID()).user(followed).videoPath(CLIP).videoPosterPath(POSTER).videoDurationSeconds(30).build();
        Post byFollowedToo = Post.builder().id(UUID.randomUUID()).user(followed).videoPath(CLIP).videoPosterPath(POSTER).videoDurationSeconds(30).build();
        Post byStranger = Post.builder().id(UUID.randomUUID()).user(stranger).videoPath(CLIP).videoPosterPath(POSTER).videoDurationSeconds(30).build();
        when(follows.findFolloweeIds(any(), anyCollection())).thenReturn(List.of(followedId));

        List<PostDto> dtos = service.toDtos(List.of(mine, byFollowed, byStranger, byFollowedToo), USER_ID);

        assertThat(dtos).extracting(PostDto::authorFollowedByMe).containsExactly(false, true, false, true);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<java.util.Collection<UUID>> asked = ArgumentCaptor.forClass(java.util.Collection.class);
        verify(follows, times(1)).findFolloweeIds(org.mockito.ArgumentMatchers.eq(USER_ID), asked.capture());
        // Each author once, and never the viewer: you cannot follow yourself.
        assertThat(asked.getValue()).containsExactlyInAnyOrder(followedId, strangerId);
    }

    @Test
    void toDtos_authorFollowedByMe_falseAndNoLookupWhenSignedOutOrOnlyMine() {
        PostDto anonymous = service.toDtos(List.of(post(false)), null).get(0);
        PostDto own = service.toDtos(List.of(post(false)), USER_ID).get(0);

        assertThat(anonymous.authorFollowedByMe()).isFalse();
        assertThat(own.authorFollowedByMe()).isFalse();
        verify(follows, never()).findFolloweeIds(any(), anyCollection());
    }

    @Test
    void toDtos_emptyListRunsNoQueries() {
        assertThat(service.toDtos(List.of(), USER_ID)).isEmpty();

        verify(likes, never()).countByPostIds(anyCollection());
    }

    @Test
    void canPost_reportsStorageFullBeforePostLimit() {
        when(storage.isFull()).thenReturn(true);
        when(posts.countByUserIdAndCreatedAtAfter(any(), any())).thenReturn(5L);

        assertThat(service.canPost(USER_ID)).isEqualTo(new CanPostDto(false, "storage_full"));

        when(storage.isFull()).thenReturn(false);
        assertThat(service.canPost(USER_ID)).isEqualTo(new CanPostDto(false, "post_limit"));

        when(posts.countByUserIdAndCreatedAtAfter(any(), any())).thenReturn(0L);
        assertThat(service.canPost(USER_ID)).isEqualTo(new CanPostDto(true, null));
    }

    @Test
    void userWithoutUsername_cannotCreateOrUpdate() {
        org.mockito.Mockito.doThrow(new mk.ukim.finki.wp.recipeappbackend.exception.UsernameRequiredException())
                .when(usernameGuard).require(USER_ID);
        assertThatThrownBy(() -> service.create(USER_ID, new PostCreateDto(null, null, video())))
                .isInstanceOf(mk.ukim.finki.wp.recipeappbackend.exception.UsernameRequiredException.class);
        assertThatThrownBy(() -> service.update(USER_ID, POST_ID, new mk.ukim.finki.wp.recipeappbackend.model.createDTO.PostUpdateDto("x", null)))
                .isInstanceOf(mk.ukim.finki.wp.recipeappbackend.exception.UsernameRequiredException.class);
        verify(posts, never()).save(any());
    }
}
