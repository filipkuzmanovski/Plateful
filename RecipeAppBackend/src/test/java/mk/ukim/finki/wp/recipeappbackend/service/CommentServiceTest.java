package mk.ukim.finki.wp.recipeappbackend.service;

import mk.ukim.finki.wp.recipeappbackend.profile.UsernameGuard;
import mk.ukim.finki.wp.recipeappbackend.profile.AvatarPaths;
import mk.ukim.finki.wp.recipeappbackend.exception.CommentBlockedException;
import mk.ukim.finki.wp.recipeappbackend.exception.ForbiddenOperationException;
import mk.ukim.finki.wp.recipeappbackend.exception.ResourceNotFoundException;
import mk.ukim.finki.wp.recipeappbackend.model.RecipeStatus;
import mk.ukim.finki.wp.recipeappbackend.model.createDTO.CommentReactionCreateDto;
import mk.ukim.finki.wp.recipeappbackend.model.createDTO.RecipeCommentCreateDto;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.RecipeCommentDisplayDto;
import mk.ukim.finki.wp.recipeappbackend.exception.PostUnavailableException;
import mk.ukim.finki.wp.recipeappbackend.model.entities.Block;
import mk.ukim.finki.wp.recipeappbackend.model.entities.BlockId;
import mk.ukim.finki.wp.recipeappbackend.model.entities.Post;
import mk.ukim.finki.wp.recipeappbackend.model.entities.Recipe;
import mk.ukim.finki.wp.recipeappbackend.model.entities.RecipeComment;
import mk.ukim.finki.wp.recipeappbackend.model.entities.User;
import mk.ukim.finki.wp.recipeappbackend.repository.BlockRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.CommentReactionRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.PostRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.RecipeCommentRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.RecipeRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.UserRepository;
import mk.ukim.finki.wp.recipeappbackend.model.entities.NotificationType;
import mk.ukim.finki.wp.recipeappbackend.notification.NotificationEvent;
import org.springframework.context.ApplicationEventPublisher;
import mk.ukim.finki.wp.recipeappbackend.model.entities.CommentReaction;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Spec 3.2: a hidden comment is listed only for its author and admins, and takes no edits or new reactions. */
class CommentServiceTest {
    private final UsernameGuard usernameGuard = org.mockito.Mockito.mock(UsernameGuard.class);


    private final UUID recipeAuthorId = UUID.randomUUID();
    private final UUID commenterId = UUID.randomUUID();
    private final UUID strangerId = UUID.randomUUID();
    private final UUID adminId = UUID.randomUUID();
    private final Pageable page = PageRequest.of(0, 10);

    private RecipeCommentRepository commentRepository;
    private CommentReactionRepository reactionRepository;
    private RecipeVisibility visibility;
    private PostRepository postRepository;
    private CommentService commentService;
    private ReactionService reactionService;
    private ApplicationEventPublisher events;

    private BlockRepository blockRepository;
    private RecipeRepository recipeRepository;
    private Recipe recipe;
    private RecipeComment shown;
    private RecipeComment hidden;

    @BeforeEach
    void setUp() {
        commentRepository = mock(RecipeCommentRepository.class);
        reactionRepository = mock(CommentReactionRepository.class);
        recipeRepository = mock(RecipeRepository.class);
        visibility = mock(RecipeVisibility.class); // recipe visibility is RecipeVisibilityTest's job
        when(visibility.isAdmin(adminId)).thenReturn(true);

        postRepository = mock(PostRepository.class);
        blockRepository = mock(BlockRepository.class);
        Blocks blocks = new Blocks(blockRepository, visibility);
        PostVisibility postVisibility = new PostVisibility(visibility, blocks);
        CommentParents parents = new CommentParents(commentRepository, recipeRepository, postRepository,
                visibility, postVisibility, blocks);
        UserRepository userRepository = mock(UserRepository.class);
        when(userRepository.findById(any())).thenAnswer(inv -> Optional.of(User.builder().id(inv.getArgument(0)).build()));
        events = mock(ApplicationEventPublisher.class);
        commentService = new CommentService(commentRepository, reactionRepository, recipeRepository,
                postRepository, userRepository, visibility, postVisibility, parents, new AvatarPaths("https://x/avatars"), usernameGuard,
                blocks, events);
        reactionService = new ReactionService(reactionRepository, commentRepository, visibility, parents,
                new AvatarPaths("https://x/avatars"), usernameGuard, blocks, events);

        recipe = Recipe.builder().id(UUID.randomUUID()).title("Soup").status(RecipeStatus.APPROVED)
                .everApproved(true).user(User.builder().id(recipeAuthorId).build()).build();
        when(recipeRepository.findById(recipe.getId())).thenReturn(Optional.of(recipe));

        shown = comment(null);
        hidden = comment(OffsetDateTime.parse("2026-11-07T10:00:00Z"));
        when(commentRepository.save(any(RecipeComment.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    private RecipeComment comment(OffsetDateTime hiddenAt) {
        RecipeComment c = RecipeComment.builder()
                .id(UUID.randomUUID())
                .recipe(recipe)
                .user(User.builder().id(commenterId).firstName("Ana").lastName("B").build())
                .body("Too salty")
                .hiddenAt(hiddenAt)
                .build();
        when(commentRepository.findById(c.getId())).thenReturn(Optional.of(c));
        when(commentRepository.findForUpdateById(c.getId())).thenReturn(Optional.of(c));
        return c;
    }

    private static Page<RecipeComment> pageOf(RecipeComment... comments) {
        return new PageImpl<>(List.of(comments));
    }

    // ---- lists ----

    @Test
    void hiddenComment_leftOutForOthers() {
        when(commentRepository.findShownByRecipeId(recipe.getId(), strangerId, strangerId, page)).thenReturn(pageOf(shown));
        when(commentRepository.findShownByRecipeId(recipe.getId(), null, null, page)).thenReturn(pageOf(shown));

        Page<RecipeCommentDisplayDto> forStranger = commentService.getForRecipe(strangerId, recipe.getId(), page);
        Page<RecipeCommentDisplayDto> forAnonymous = commentService.getForRecipe(null, recipe.getId(), page);

        assertThat(forStranger.getContent()).extracting(RecipeCommentDisplayDto::id).containsExactly(shown.getId());
        assertThat(forAnonymous.getContent()).extracting(RecipeCommentDisplayDto::id).containsExactly(shown.getId());
        assertThat(forStranger.getContent().getFirst().hidden()).isFalse();
        verify(commentRepository, never()).findByRecipeIdOrderByCreatedAtDesc(any(), any());
    }

    @Test
    void hiddenComment_shownToItsAuthorWithHiddenTrue() {
        when(commentRepository.findShownByRecipeId(recipe.getId(), commenterId, commenterId, page))
                .thenReturn(pageOf(hidden, shown));

        Page<RecipeCommentDisplayDto> result = commentService.getForRecipe(commenterId, recipe.getId(), page);

        assertThat(result.getContent()).extracting(RecipeCommentDisplayDto::id)
                .containsExactly(hidden.getId(), shown.getId());
        assertThat(result.getContent()).extracting(RecipeCommentDisplayDto::hidden).containsExactly(true, false);
    }

    @Test
    void hiddenComment_shownToAdmin() {
        when(commentRepository.findByRecipeIdOrderByCreatedAtDesc(recipe.getId(), page))
                .thenReturn(pageOf(hidden, shown));

        Page<RecipeCommentDisplayDto> result = commentService.getForRecipe(adminId, recipe.getId(), page);

        assertThat(result.getContent()).extracting(RecipeCommentDisplayDto::hidden).containsExactly(true, false);
        verify(commentRepository, never()).findShownByRecipeId(any(), any(), any(), any());
    }

    // ---- writes ----

    @Test
    void hiddenComment_refusesReactions() {
        assertThatThrownBy(() -> reactionService.react(strangerId, hidden.getId(), new CommentReactionCreateDto(true)))
                .isExactlyInstanceOf(ForbiddenOperationException.class);
        assertThatThrownBy(() -> reactionService.react(adminId, hidden.getId(), new CommentReactionCreateDto(false)))
                .isExactlyInstanceOf(ForbiddenOperationException.class);
        verify(reactionRepository, never()).upsertReaction(any(), any(), anyBoolean());

        assertThatCode(() -> reactionService.react(strangerId, shown.getId(), new CommentReactionCreateDto(true)))
                .doesNotThrowAnyException();
    }

    @Test
    void hiddenComment_reactionCanStillBeTakenBack() {
        assertThatCode(() -> reactionService.removeMyReaction(strangerId, hidden.getId()))
                .doesNotThrowAnyException();
        verify(reactionRepository).deleteByCommentIdAndUserId(hidden.getId(), strangerId);
    }

    @Test
    void hiddenComment_reactionList_isNotFoundForOthers() {
        when(reactionRepository.findShownByCommentId(any(), any(), any())).thenReturn(Page.empty());

        assertThatThrownBy(() -> reactionService.getForComment(strangerId, hidden.getId(), page))
                .isExactlyInstanceOf(ResourceNotFoundException.class);
        assertThatCode(() -> reactionService.getForComment(commenterId, hidden.getId(), page))
                .doesNotThrowAnyException();
        assertThatCode(() -> reactionService.getForComment(adminId, hidden.getId(), page))
                .doesNotThrowAnyException();
    }

    @Test
    void hiddenComment_refusesEditsEvenByItsAuthor() {
        assertThatThrownBy(() -> commentService.edit(commenterId, hidden.getId(), new RecipeCommentCreateDto("Edited")))
                .isExactlyInstanceOf(ForbiddenOperationException.class);
        assertThat(hidden.getBody()).isEqualTo("Too salty");
        verify(commentRepository, never()).save(any());
    }

    @Test
    void edit_takesTheCommentRowLock() {
        commentService.edit(commenterId, shown.getId(), new RecipeCommentCreateDto("Edited"));

        verify(commentRepository).findForUpdateById(shown.getId());
        verify(commentRepository, never()).findById(any());
        assertThat(shown.getBody()).isEqualTo("Edited");
        assertThat(shown.getHiddenAt()).isNull();
    }

    @Test
    void hiddenComment_canBeDeletedByItsAuthor() {
        commentService.delete(commenterId, hidden.getId());

        verify(commentRepository).delete(hidden);
    }

    // ---- post comments ----

    private Post post(OffsetDateTime hiddenAt) {
        Post p = Post.builder().id(UUID.randomUUID()).user(User.builder().id(recipeAuthorId).build())
                .hiddenAt(hiddenAt).build();
        when(postRepository.findById(p.getId())).thenReturn(Optional.of(p));
        return p;
    }

    private RecipeComment postComment(Post post, OffsetDateTime hiddenAt) {
        RecipeComment c = RecipeComment.builder()
                .id(UUID.randomUUID())
                .post(post)
                .user(User.builder().id(commenterId).firstName("Ana").lastName("B").build())
                .body("Nice clip")
                .hiddenAt(hiddenAt)
                .build();
        when(commentRepository.findById(c.getId())).thenReturn(Optional.of(c));
        when(commentRepository.findForUpdateById(c.getId())).thenReturn(Optional.of(c));
        return c;
    }

    @Test
    void addToPost_livePost_saves() {
        Post live = post(null);

        RecipeCommentDisplayDto dto = commentService.addToPost(strangerId, live.getId(), new RecipeCommentCreateDto("Yum"));

        assertThat(dto.body()).isEqualTo("Yum");
        verify(commentRepository).save(any(RecipeComment.class));
    }

    @Test
    void addToPost_hiddenPost_isUnavailable() {
        Post hiddenPost = post(OffsetDateTime.parse("2026-11-07T10:00:00Z"));

        assertThatThrownBy(() -> commentService.addToPost(recipeAuthorId, hiddenPost.getId(), new RecipeCommentCreateDto("Yum")))
                .isExactlyInstanceOf(PostUnavailableException.class);
        verify(commentRepository, never()).save(any());
    }

    @Test
    void getForPost_hidesHiddenCommentsFromStrangers() {
        Post live = post(null);
        RecipeComment c = postComment(live, null);
        RecipeComment h = postComment(live, OffsetDateTime.now());
        when(commentRepository.findShownByPostId(live.getId(), strangerId, strangerId, page)).thenReturn(pageOf(c));
        when(commentRepository.findByPostIdOrderByCreatedAtDesc(live.getId(), page))
                .thenReturn(pageOf(h, c));

        assertThat(commentService.getForPost(strangerId, live.getId(), page).getContent())
                .extracting(RecipeCommentDisplayDto::id).containsExactly(c.getId());
        assertThat(commentService.getForPost(adminId, live.getId(), page).getContent()).hasSize(2);
        verify(commentRepository, never()).findShownByRecipeId(any(), any(), any(), any());
    }

    @Test
    void getForRecipe_ignoresPostComments() {
        when(commentRepository.findShownByRecipeId(recipe.getId(), strangerId, strangerId, page)).thenReturn(pageOf(shown));

        commentService.getForRecipe(strangerId, recipe.getId(), page);

        verify(commentRepository).findShownByRecipeId(recipe.getId(), strangerId, strangerId, page);
        verify(commentRepository, never()).findShownByPostId(any(), any(), any(), any());
        verify(commentRepository, never()).findByPostIdOrderByCreatedAtDesc(any(), any());
        verify(postRepository, never()).findById(any());
    }

    @Test
    void editPostComment_byAuthor_works() {
        RecipeComment c = postComment(post(null), null);

        commentService.edit(commenterId, c.getId(), new RecipeCommentCreateDto("Edited"));

        assertThat(c.getBody()).isEqualTo("Edited");
    }

    @Test
    void editPostComment_onHiddenPost_isUnavailable() {
        RecipeComment c = postComment(post(OffsetDateTime.now()), null);

        assertThatThrownBy(() -> commentService.edit(commenterId, c.getId(), new RecipeCommentCreateDto("Edited")))
                .isExactlyInstanceOf(PostUnavailableException.class);
    }

    @Test
    void deletePostComment_byPostOwner_isAllowed() {
        RecipeComment c = postComment(post(null), null);

        commentService.delete(recipeAuthorId, c.getId());

        verify(commentRepository).delete(c);
    }

    @Test
    void deletePostComment_acrossABlock_worksForOwnerAndAuthor() {
        RecipeComment c = postComment(post(null), null); // by commenterId on recipeAuthorId's post
        when(blockRepository.existsBetween(any(), any())).thenReturn(true); // a block, whichever direction

        commentService.delete(recipeAuthorId, c.getId());
        commentService.delete(commenterId, c.getId());

        verify(commentRepository, times(2)).delete(c);
    }

    @Test
    void deleteRecipeComment_acrossABlock_worksForOwner() {
        when(blockRepository.existsBetween(any(), any())).thenReturn(true);

        commentService.delete(recipeAuthorId, shown.getId());

        verify(commentRepository).delete(shown);
    }

    @Test
    void deletePostComment_byStranger_isForbidden() {
        RecipeComment c = postComment(post(null), null);

        assertThatThrownBy(() -> commentService.delete(strangerId, c.getId()))
                .isExactlyInstanceOf(ForbiddenOperationException.class);
        verify(commentRepository, never()).delete(any(RecipeComment.class));
    }

    @Test
    void react_onPostComment_works() {
        RecipeComment c = postComment(post(null), null);

        reactionService.react(strangerId, c.getId(), new CommentReactionCreateDto(true));

        verify(reactionRepository).upsertReaction(c.getId(), strangerId, true);
    }

    @Test
    void react_onCommentOfHiddenPost_isRefused() {
        RecipeComment c = postComment(post(OffsetDateTime.now()), null);

        assertThatThrownBy(() -> reactionService.react(strangerId, c.getId(), new CommentReactionCreateDto(true)))
                .isExactlyInstanceOf(PostUnavailableException.class);
        assertThatThrownBy(() -> reactionService.removeMyReaction(strangerId, c.getId()))
                .isExactlyInstanceOf(PostUnavailableException.class);
        verify(reactionRepository, never()).upsertReaction(any(), any(), anyBoolean());
    }

    @Test
    void lockParentThenComment_locksPostBeforeComment() {
        Post live = post(null);
        RecipeComment c = postComment(live, null);
        when(commentRepository.findPostIdById(c.getId())).thenReturn(Optional.of(live.getId()));
        when(postRepository.findForUpdateById(live.getId())).thenReturn(Optional.of(live));
        CommentParents parents = new CommentParents(commentRepository, mock(RecipeRepository.class), postRepository,
                visibility, new PostVisibility(visibility, mock(Blocks.class)), mock(Blocks.class));

        assertThat(parents.lockParentThenComment(c.getId())).isSameAs(c);

        var order = org.mockito.Mockito.inOrder(postRepository, commentRepository);
        order.verify(postRepository).findForUpdateById(live.getId());
        order.verify(commentRepository).findForUpdateById(c.getId());
    }

    @Test
    void userWithoutUsername_cannotCommentEditOrReact() {
        org.mockito.Mockito.doThrow(new mk.ukim.finki.wp.recipeappbackend.exception.UsernameRequiredException())
                .when(usernameGuard).require(commenterId);
        assertThatThrownBy(() -> commentService.add(commenterId, recipe.getId(), new RecipeCommentCreateDto("Hi")))
                .isInstanceOf(mk.ukim.finki.wp.recipeappbackend.exception.UsernameRequiredException.class);
        assertThatThrownBy(() -> commentService.addToPost(commenterId, UUID.randomUUID(), new RecipeCommentCreateDto("Hi")))
                .isInstanceOf(mk.ukim.finki.wp.recipeappbackend.exception.UsernameRequiredException.class);
        assertThatThrownBy(() -> commentService.edit(commenterId, shown.getId(), new RecipeCommentCreateDto("Hi")))
                .isInstanceOf(mk.ukim.finki.wp.recipeappbackend.exception.UsernameRequiredException.class);
        assertThatThrownBy(() -> reactionService.react(commenterId, shown.getId(), new CommentReactionCreateDto(true)))
                .isInstanceOf(mk.ukim.finki.wp.recipeappbackend.exception.UsernameRequiredException.class);
        verify(commentRepository, never()).save(any());
        verify(reactionRepository, never()).upsertReaction(any(), any(), anyBoolean());
    }

    // ---- blocks (spec 4.5) ----

    @Test
    void add_onRecipeOfSomeoneInABlock_isCommentBlocked() {
        when(blockRepository.existsBetween(commenterId, recipeAuthorId)).thenReturn(true);

        assertThatThrownBy(() -> commentService.add(commenterId, recipe.getId(), new RecipeCommentCreateDto("Hi")))
                .isExactlyInstanceOf(CommentBlockedException.class)
                .hasMessage("You can't comment here.");
        verify(commentRepository, never()).save(any());
    }

    @Test
    void addToPost_onPostOfSomeoneInABlock_isCommentBlocked_notUnavailable() {
        Post live = post(null);
        when(blockRepository.existsBetween(commenterId, recipeAuthorId)).thenReturn(true);

        assertThatThrownBy(() -> commentService.addToPost(commenterId, live.getId(), new RecipeCommentCreateDto("Hi")))
                .isExactlyInstanceOf(CommentBlockedException.class)
                .hasMessage("You can't comment here.");
        verify(commentRepository, never()).save(any());
    }

    @Test
    void edit_ownCommentOnRecipeOfSomeoneInABlock_isCommentBlocked_butDeleteStillWorks() {
        when(blockRepository.existsBetween(commenterId, recipeAuthorId)).thenReturn(true);

        assertThatThrownBy(() -> commentService.edit(commenterId, shown.getId(), new RecipeCommentCreateDto("Edited")))
                .isExactlyInstanceOf(CommentBlockedException.class)
                .hasMessage("You can't comment here.");
        assertThat(shown.getBody()).isEqualTo("Too salty");
        verify(commentRepository, never()).save(any());

        commentService.delete(commenterId, shown.getId()); // the author can still take it down (db0914d)
        verify(commentRepository).delete(shown);
    }

    @Test
    void edit_ownCommentOnPostOfSomeoneInABlock_isCommentBlocked_notUnavailable() {
        RecipeComment c = postComment(post(null), null); // by commenterId on recipeAuthorId's post
        when(blockRepository.existsBetween(commenterId, recipeAuthorId)).thenReturn(true);

        assertThatThrownBy(() -> commentService.edit(commenterId, c.getId(), new RecipeCommentCreateDto("Edited")))
                .isExactlyInstanceOf(CommentBlockedException.class)
                .hasMessage("You can't comment here.");
        verify(commentRepository, never()).save(any());
    }

    @Test
    void edit_byAnAdmin_ignoresABlockWithTheOwner() {
        RecipeComment mine = RecipeComment.builder().id(UUID.randomUUID()).recipe(recipe)
                .user(User.builder().id(adminId).build()).body("Admin note").build();
        when(commentRepository.findForUpdateById(mine.getId())).thenReturn(Optional.of(mine));
        when(blockRepository.existsBetween(any(), any())).thenReturn(true);

        commentService.edit(adminId, mine.getId(), new RecipeCommentCreateDto("Edited"));

        assertThat(mine.getBody()).isEqualTo("Edited");
    }

    @Test
    void add_byAnAdmin_ignoresBlocks() {
        when(blockRepository.existsBetween(any(), any())).thenReturn(true);
        Post live = post(null);

        commentService.add(adminId, recipe.getId(), new RecipeCommentCreateDto("Hi"));
        commentService.addToPost(adminId, live.getId(), new RecipeCommentCreateDto("Hi"));

        verify(commentRepository, times(2)).save(any(RecipeComment.class));
    }

    @Test
    void add_onAnImportedRecipe_neverBlocks() {
        Recipe imported = Recipe.builder().id(UUID.randomUUID()).title("Imported").status(RecipeStatus.APPROVED)
                .everApproved(true).build();
        when(recipeRepository.findById(imported.getId())).thenReturn(Optional.of(imported));
        when(blockRepository.existsBetween(any(), any())).thenReturn(true);

        commentService.add(commenterId, imported.getId(), new RecipeCommentCreateDto("Hi"));

        verify(commentRepository).save(any(RecipeComment.class));
    }

    @Test
    void commentLists_filterBlocksForTheViewer_andAnonymousGetsNoFilter() {
        Post live = post(null);
        when(commentRepository.findShownByRecipeId(any(), any(), any(), any())).thenReturn(Page.empty());
        when(commentRepository.findShownByPostId(any(), any(), any(), any())).thenReturn(Page.empty());

        commentService.getForRecipe(strangerId, recipe.getId(), page);
        commentService.getForRecipe(null, recipe.getId(), page);
        commentService.getForPost(strangerId, live.getId(), page);
        commentService.getForPost(null, live.getId(), page);

        verify(commentRepository).findShownByRecipeId(recipe.getId(), strangerId, strangerId, page);
        verify(commentRepository).findShownByRecipeId(recipe.getId(), null, null, page);
        verify(commentRepository).findShownByPostId(live.getId(), strangerId, strangerId, page);
        verify(commentRepository).findShownByPostId(live.getId(), null, null, page);
    }

    @Test
    void commentLists_onTheViewersOwnContent_skipTheBlockFilter() {
        Post own = post(null); // owned by recipeAuthorId, like recipe
        when(commentRepository.findShownByRecipeId(any(), any(), any(), any())).thenReturn(Page.empty());
        when(commentRepository.findShownByPostId(any(), any(), any(), any())).thenReturn(Page.empty());

        commentService.getForRecipe(recipeAuthorId, recipe.getId(), page);
        commentService.getForPost(recipeAuthorId, own.getId(), page);

        // Owner sees every comment on their own content, so they can still delete those from people in a block.
        verify(commentRepository).findShownByRecipeId(recipe.getId(), recipeAuthorId, null, page);
        verify(commentRepository).findShownByPostId(own.getId(), recipeAuthorId, null, page);
    }

    @Test
    void reactionList_filterBlocksForTheViewer_butNotForAnAdmin() {
        when(reactionRepository.findShownByCommentId(any(), any(), any())).thenReturn(Page.empty());

        reactionService.getForComment(strangerId, shown.getId(), page);
        reactionService.getForComment(adminId, shown.getId(), page);
        reactionService.getForComment(null, shown.getId(), page);

        verify(reactionRepository).findShownByCommentId(shown.getId(), strangerId, page);
        verify(reactionRepository, times(2)).findShownByCommentId(shown.getId(), null, page);
    }

    @Test
    void react_onACommentBySomeoneInABlock_isNotFound() {
        when(blockRepository.existsBetween(strangerId, commenterId)).thenReturn(true);

        assertThatThrownBy(() -> reactionService.react(strangerId, shown.getId(), new CommentReactionCreateDto(true)))
                .isExactlyInstanceOf(ResourceNotFoundException.class);
        verify(reactionRepository, never()).upsertReaction(any(), any(), anyBoolean());
    }

    // ---- authorInBlock: the owner sees such a comment but it takes no reaction or report ----

    private static Block blockOf(UUID blocker, UUID blocked) {
        Block b = new Block();
        b.setId(new BlockId(blocker, blocked));
        return b;
    }

    @Test
    void authorInBlock_trueForTheOwnerWhenTheCommenterBlockedThem_orTheyBlockedTheCommenter() {
        UUID otherCommenter = UUID.randomUUID();
        RecipeComment second = comment(null);
        second.setUser(User.builder().id(otherCommenter).build());
        RecipeComment third = comment(null);
        third.setUser(User.builder().id(UUID.randomUUID()).build());
        when(commentRepository.findShownByRecipeId(any(), any(), any(), any()))
                .thenReturn(pageOf(shown, second, third));
        when(blockRepository.findBetweenViewerAndAny(eq(recipeAuthorId), any()))
                .thenReturn(List.of(blockOf(commenterId, recipeAuthorId), blockOf(recipeAuthorId, otherCommenter)));

        var list = commentService.getForRecipe(recipeAuthorId, recipe.getId(), page).getContent();

        assertThat(list).extracting(RecipeCommentDisplayDto::authorInBlock).containsExactly(true, true, false);
        verify(blockRepository, times(1)).findBetweenViewerAndAny(any(), any()); // one query for the page
        verify(blockRepository, never()).existsBetween(any(), any());
    }

    @Test
    void authorInBlock_falseForAdminsAnonymousAndOwnComments() {
        when(commentRepository.findByRecipeIdOrderByCreatedAtDesc(any(), any())).thenReturn(pageOf(shown));
        when(commentRepository.findShownByRecipeId(any(), any(), any(), any())).thenReturn(pageOf(shown));
        when(blockRepository.findBetweenViewerAndAny(any(), any()))
                .thenReturn(List.of(blockOf(commenterId, adminId), blockOf(commenterId, commenterId)));

        assertThat(commentService.getForRecipe(adminId, recipe.getId(), page).getContent().get(0).authorInBlock()).isFalse();
        assertThat(commentService.getForRecipe(null, recipe.getId(), page).getContent().get(0).authorInBlock()).isFalse();
        assertThat(commentService.getForRecipe(commenterId, recipe.getId(), page).getContent().get(0).authorInBlock()).isFalse();
    }

    // ---- notification events ----

    private void saveAssignsId(UUID id) {
        when(commentRepository.save(any(RecipeComment.class))).thenAnswer(inv -> {
            RecipeComment c = inv.getArgument(0);
            c.setId(id);
            return c;
        });
    }

    @Test
    void add_publishesARecipeCommentEventForTheRecipeOwner() {
        UUID newId = UUID.randomUUID();
        saveAssignsId(newId);

        commentService.add(strangerId, recipe.getId(), new RecipeCommentCreateDto("Hi"));

        verify(events).publishEvent(new NotificationEvent(recipeAuthorId, NotificationType.RECIPE_COMMENT,
                strangerId, null, recipe.getId(), newId));
    }

    @Test
    void add_onYourOwnRecipe_publishesNothing() {
        commentService.add(recipeAuthorId, recipe.getId(), new RecipeCommentCreateDto("Hi"));

        verifyNoInteractions(events);
    }

    @Test
    void add_onARecipeWithoutAnOwner_publishesNothing() {
        recipe.setUser(null);

        commentService.add(strangerId, recipe.getId(), new RecipeCommentCreateDto("Hi"));

        verifyNoInteractions(events);
    }

    @Test
    void addToPost_publishesAPostCommentEventForThePostAuthor() {
        UUID newId = UUID.randomUUID();
        saveAssignsId(newId);
        Post live = post(null);

        commentService.addToPost(strangerId, live.getId(), new RecipeCommentCreateDto("Yum"));

        verify(events).publishEvent(new NotificationEvent(recipeAuthorId, NotificationType.POST_COMMENT,
                strangerId, live.getId(), null, newId));
    }

    @Test
    void addToPost_onYourOwnPost_publishesNothing() {
        Post live = post(null);

        commentService.addToPost(recipeAuthorId, live.getId(), new RecipeCommentCreateDto("Yum"));

        verifyNoInteractions(events);
    }

    @Test
    void react_newLike_publishesACommentLikeEventCarryingOnlyTheCommentId() {
        // a recipe comment and a post comment alike: no post id, no recipe id
        RecipeComment onRecipe = shown;
        RecipeComment onPost = postComment(post(null), null);

        reactionService.react(strangerId, onRecipe.getId(), new CommentReactionCreateDto(true));
        reactionService.react(strangerId, onPost.getId(), new CommentReactionCreateDto(true));

        verify(events).publishEvent(new NotificationEvent(commenterId, NotificationType.COMMENT_LIKE,
                strangerId, null, null, onRecipe.getId()));
        verify(events).publishEvent(new NotificationEvent(commenterId, NotificationType.COMMENT_LIKE,
                strangerId, null, null, onPost.getId()));
    }

    @Test
    void react_dislikeSwitchedToLike_publishes() {
        CommentReaction was = CommentReaction.builder().isLike(false).build();
        when(reactionRepository.findByCommentIdAndUserId(shown.getId(), strangerId)).thenReturn(Optional.of(was));

        reactionService.react(strangerId, shown.getId(), new CommentReactionCreateDto(true));

        verify(events).publishEvent(new NotificationEvent(commenterId, NotificationType.COMMENT_LIKE,
                strangerId, null, null, shown.getId()));
    }

    @Test
    void react_likeAgain_publishesNothing() {
        CommentReaction was = CommentReaction.builder().isLike(true).build();
        when(reactionRepository.findByCommentIdAndUserId(shown.getId(), strangerId)).thenReturn(Optional.of(was));

        reactionService.react(strangerId, shown.getId(), new CommentReactionCreateDto(true));

        verifyNoInteractions(events);
    }

    @Test
    void react_dislike_publishesNothing() {
        reactionService.react(strangerId, shown.getId(), new CommentReactionCreateDto(false));
        CommentReaction was = CommentReaction.builder().isLike(true).build();
        when(reactionRepository.findByCommentIdAndUserId(shown.getId(), strangerId)).thenReturn(Optional.of(was));
        reactionService.react(strangerId, shown.getId(), new CommentReactionCreateDto(false)); // like switched to dislike

        verifyNoInteractions(events);
    }

    @Test
    void react_onYourOwnComment_publishesNothing() {
        reactionService.react(commenterId, shown.getId(), new CommentReactionCreateDto(true));

        verifyNoInteractions(events);
    }
}
