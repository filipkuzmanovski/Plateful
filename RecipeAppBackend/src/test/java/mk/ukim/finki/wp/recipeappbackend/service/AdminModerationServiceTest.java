package mk.ukim.finki.wp.recipeappbackend.service;

import mk.ukim.finki.wp.recipeappbackend.exception.InvalidReviewReasonException;
import mk.ukim.finki.wp.recipeappbackend.exception.InvalidUsernameException;
import mk.ukim.finki.wp.recipeappbackend.exception.ReportException;
import mk.ukim.finki.wp.recipeappbackend.model.ReportReason;
import mk.ukim.finki.wp.recipeappbackend.model.createDTO.UserCreateDto;
import mk.ukim.finki.wp.recipeappbackend.model.entities.ContentReport;
import mk.ukim.finki.wp.recipeappbackend.model.entities.RetiredUsername;
import mk.ukim.finki.wp.recipeappbackend.profile.AvatarPaths;
import mk.ukim.finki.wp.recipeappbackend.repository.BlockRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.ContentReportRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.FollowRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.RetiredUsernameRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.UserPreferencesRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.UserRepository;
import mk.ukim.finki.wp.recipeappbackend.exception.ResourceNotFoundException;
import mk.ukim.finki.wp.recipeappbackend.model.RecipeStatus;
import mk.ukim.finki.wp.recipeappbackend.model.entities.Post;
import mk.ukim.finki.wp.recipeappbackend.model.entities.Recipe;
import mk.ukim.finki.wp.recipeappbackend.model.entities.RecipeComment;
import mk.ukim.finki.wp.recipeappbackend.model.entities.User;
import mk.ukim.finki.wp.recipeappbackend.repository.PostRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.RecipeCommentRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.RecipeRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;

import java.time.OffsetDateTime;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AdminModerationServiceTest {

    private RecipeRepository recipeRepository;
    private RecipeCommentRepository commentRepository;
    private PostRepository postRepository;
    private UserRepository userRepository;
    private ContentReportRepository reportRepository;
    private RetiredUsernameRepository retiredRepository;
    private ApplicationEventPublisher publisher;
    private AdminModerationService service;

    private final UUID adminId = UUID.randomUUID();
    private final UUID authorId = UUID.randomUUID();
    private final UUID commenterId = UUID.randomUUID();
    private final UUID recipeId = UUID.randomUUID();
    private final UUID commentId = UUID.randomUUID();
    private User author;
    private User commenter;

    @BeforeEach
    void setUp() {
        recipeRepository = mock(RecipeRepository.class);
        commentRepository = mock(RecipeCommentRepository.class);
        postRepository = mock(PostRepository.class);
        userRepository = mock(UserRepository.class);
        reportRepository = mock(ContentReportRepository.class);
        retiredRepository = mock(RetiredUsernameRepository.class);
        publisher = mock(ApplicationEventPublisher.class);
        service = new AdminModerationService(recipeRepository, postRepository, commentRepository,
                userRepository, reportRepository, retiredRepository, parents(), publisher);

        author = User.builder().id(authorId).firstName("Al").lastName("Author").email("al@example.test").build();
        commenter = User.builder().id(commenterId).firstName("Cy").lastName("Commenter").email("cy@example.test").build();
    }

    private CommentParents parents() {
        return new CommentParents(commentRepository, recipeRepository, postRepository,
                mock(RecipeVisibility.class), mock(PostVisibility.class), mock(Blocks.class));
    }

    private Recipe recipe(User owner, RecipeStatus status) {
        return Recipe.builder().id(recipeId).title("Soup").user(owner).status(status).build();
    }

    private RecipeComment comment(Recipe recipe) {
        return RecipeComment.builder().id(commentId).recipe(recipe).user(commenter).body("Too salty for me").build();
    }

    // ---- remove recipe -------------------------------------------------------------------------

    @Test
    void removeRecipeDeletesItAndPublishesCapturedFields() {
        Recipe recipe = recipe(author, RecipeStatus.APPROVED);
        when(recipeRepository.findForReviewById(recipeId)).thenReturn(Optional.of(recipe));

        service.removeRecipe(adminId, recipeId, "  Spam  ");

        verify(recipeRepository).delete(recipe);
        ArgumentCaptor<RecipeRemovedEvent> captor = ArgumentCaptor.forClass(RecipeRemovedEvent.class);
        verify(publisher).publishEvent(captor.capture());
        RecipeRemovedEvent event = captor.getValue();
        assertThat(event.recipeId()).isEqualTo(recipeId);
        assertThat(event.title()).isEqualTo("Soup");
        assertThat(event.reason()).isEqualTo("Spam");
        assertThat(event.authorEmail()).isEqualTo("al@example.test");
        assertThat(event.authorId()).isEqualTo(authorId);
        assertThat(event.adminId()).isEqualTo(adminId);
    }

    @Test
    void removeRecipeWorksOnAPendingRecipe() {
        Recipe recipe = recipe(author, RecipeStatus.PENDING);
        when(recipeRepository.findForReviewById(recipeId)).thenReturn(Optional.of(recipe));

        service.removeRecipe(adminId, recipeId, "Off topic");

        verify(recipeRepository).delete(recipe);
    }

    @Test
    void removeAuthorlessRecipePublishesNullEmail() {
        Recipe recipe = recipe(null, RecipeStatus.APPROVED);
        when(recipeRepository.findForReviewById(recipeId)).thenReturn(Optional.of(recipe));

        service.removeRecipe(adminId, recipeId, "Imported junk");

        verify(recipeRepository).delete(recipe);
        ArgumentCaptor<RecipeRemovedEvent> captor = ArgumentCaptor.forClass(RecipeRemovedEvent.class);
        verify(publisher).publishEvent(captor.capture());
        assertThat(captor.getValue().authorEmail()).isNull();
        assertThat(captor.getValue().authorId()).isNull();
    }

    @Test
    void removeMissingRecipeIs404() {
        when(recipeRepository.findForReviewById(recipeId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.removeRecipe(adminId, recipeId, "Spam"))
                .isInstanceOf(ResourceNotFoundException.class);

        verify(recipeRepository, never()).delete(any(Recipe.class));
        verifyNoInteractions(publisher);
    }

    @Test
    void removeRecipeRejectsBadReasonsBeforeTouchingAnything() {
        for (String bad : new String[]{null, "", "   ", "x".repeat(501), "  " + "x".repeat(501) + "  "}) {
            assertThatThrownBy(() -> service.removeRecipe(adminId, recipeId, bad))
                    .isInstanceOf(InvalidReviewReasonException.class);
        }

        verifyNoInteractions(recipeRepository, publisher);
    }

    @Test
    void removeRecipeAcceptsA500CharacterReason() {
        Recipe recipe = recipe(author, RecipeStatus.APPROVED);
        when(recipeRepository.findForReviewById(recipeId)).thenReturn(Optional.of(recipe));

        service.removeRecipe(adminId, recipeId, "x".repeat(500));

        verify(recipeRepository).delete(recipe);
    }

    // ---- remove comment ------------------------------------------------------------------------

    private void lockComment(RecipeComment comment) {
        when(commentRepository.findRecipeIdById(commentId)).thenReturn(Optional.of(recipeId));
        when(recipeRepository.findForReviewById(recipeId)).thenReturn(Optional.of(comment.getRecipe()));
        when(commentRepository.findForUpdateById(commentId)).thenReturn(Optional.of(comment));
    }

    @Test
    void removeCommentLocksTheRecipeFirstThenTheComment() {
        RecipeComment comment = comment(recipe(author, RecipeStatus.APPROVED));
        lockComment(comment);

        service.removeComment(adminId, commentId, "Rude");

        var order = inOrder(recipeRepository, commentRepository);
        order.verify(recipeRepository).findForReviewById(recipeId);
        order.verify(commentRepository).findForUpdateById(commentId);
        order.verify(commentRepository).delete(comment);
    }

    @Test
    void removeCommentDeletesItAndPublishesCapturedFields() {
        RecipeComment comment = comment(recipe(author, RecipeStatus.APPROVED));
        lockComment(comment);

        service.removeComment(adminId, commentId, " Rude ");

        verify(commentRepository).delete(comment);
        ArgumentCaptor<CommentRemovedEvent> captor = ArgumentCaptor.forClass(CommentRemovedEvent.class);
        verify(publisher).publishEvent(captor.capture());
        CommentRemovedEvent event = captor.getValue();
        assertThat(event.commentId()).isEqualTo(commentId);
        assertThat(event.recipeTitle()).isEqualTo("Soup");
        assertThat(event.commentText()).isEqualTo("Too salty for me");
        assertThat(event.reason()).isEqualTo("Rude");
        assertThat(event.authorEmail()).isEqualTo("cy@example.test");
        assertThat(event.authorId()).isEqualTo(commenterId);
        assertThat(event.adminId()).isEqualTo(adminId);
    }

    @Test
    void removeCommentWorksWhateverTheRecipeStatus() {
        for (RecipeStatus status : RecipeStatus.values()) {
            RecipeCommentRepository repo = mock(RecipeCommentRepository.class);
            ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
            RecipeComment comment = comment(recipe(author, status));
            when(repo.findRecipeIdById(commentId)).thenReturn(Optional.of(recipeId));
            when(recipeRepository.findForReviewById(recipeId)).thenReturn(Optional.of(comment.getRecipe()));
            when(repo.findForUpdateById(commentId)).thenReturn(Optional.of(comment));

            CommentParents parents = new CommentParents(repo, recipeRepository, postRepository,
                    mock(RecipeVisibility.class), mock(PostVisibility.class), mock(Blocks.class));
            new AdminModerationService(recipeRepository, postRepository, repo, userRepository, reportRepository,
                    retiredRepository, parents, events)
                    .removeComment(adminId, commentId, "Rude");

            verify(repo).delete(comment);
            verify(events).publishEvent(any(CommentRemovedEvent.class));
        }
    }

    @Test
    void removeMissingCommentIs404() {
        when(commentRepository.findRecipeIdById(commentId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.removeComment(adminId, commentId, "Rude"))
                .isInstanceOf(ResourceNotFoundException.class);

        verify(commentRepository, never()).delete(any(RecipeComment.class));
        verifyNoInteractions(publisher);
    }

    @Test
    void removeCommentRejectsBadReasonsBeforeTouchingAnything() {
        for (String bad : new String[]{null, "", "   ", "x".repeat(501)}) {
            assertThatThrownBy(() -> service.removeComment(adminId, commentId, bad))
                    .isInstanceOf(InvalidReviewReasonException.class);
        }

        verifyNoInteractions(commentRepository, publisher);
    }

    // ---- remove post ---------------------------------------------------------------------------

    private Post post(String caption) {
        return Post.builder().id(UUID.randomUUID()).caption(caption).user(author)
                .videoPath("u/v.mp4").videoPosterPath("u/p.jpg").build();
    }

    @Test
    void removePost_deletesAndPublishesEmailAndFilesEvents() {
        Post post = post("Pasta night");
        when(postRepository.findForUpdateById(post.getId())).thenReturn(Optional.of(post));

        service.removePost(adminId, post.getId(), "  Spam  ");

        verify(postRepository).delete(post);
        ArgumentCaptor<Object> captor = ArgumentCaptor.forClass(Object.class);
        verify(publisher, times(2)).publishEvent(captor.capture());
        assertThat(captor.getAllValues()).containsExactlyInAnyOrder(
                new PostRemovedEvent(post.getId(), "Pasta night", "Spam", "al@example.test", authorId, adminId),
                new PostFilesDeletedEvent("u/v.mp4", "u/p.jpg"));
    }

    @Test
    void removePost_missing_is404() {
        UUID id = UUID.randomUUID();
        when(postRepository.findForUpdateById(id)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.removePost(adminId, id, "Spam")).isInstanceOf(ResourceNotFoundException.class);
        verifyNoInteractions(publisher);
    }

    @Test
    void removePost_badReason_touchesNothing() {
        assertThatThrownBy(() -> service.removePost(adminId, UUID.randomUUID(), " "))
                .isInstanceOf(InvalidReviewReasonException.class);
        verifyNoInteractions(postRepository, publisher);
    }

    private CommentRemovedEvent removePostCommentWithCaption(String caption) {
        Post post = post(caption);
        RecipeComment comment = RecipeComment.builder().id(commentId).post(post).user(commenter)
                .body("Too salty for me").build();
        when(commentRepository.findPostIdById(commentId)).thenReturn(Optional.of(post.getId()));
        when(postRepository.findForUpdateById(post.getId())).thenReturn(Optional.of(post));
        when(commentRepository.findForUpdateById(commentId)).thenReturn(Optional.of(comment));

        service.removeComment(adminId, commentId, "Rude");

        ArgumentCaptor<CommentRemovedEvent> captor = ArgumentCaptor.forClass(CommentRemovedEvent.class);
        verify(publisher).publishEvent(captor.capture());
        verify(commentRepository).delete(comment);
        return captor.getValue();
    }

    @Test
    void removePostComment_usesPostForEmailTitle() {
        CommentRemovedEvent event = removePostCommentWithCaption("Pasta night");

        assertThat(event.onPost()).isTrue();
        assertThat(event.recipeTitle()).isEqualTo("Pasta night");
    }

    @Test
    void removePostComment_blankCaption_saysAPost() {
        CommentRemovedEvent event = removePostCommentWithCaption("  ");

        assertThat(event.onPost()).isTrue();
        assertThat(event.recipeTitle()).isNull();
    }

    @Test
    void removeRecipeComment_isNotMarkedAsOnPost() {
        RecipeComment comment = comment(recipe(author, RecipeStatus.APPROVED));
        lockComment(comment);

        service.removeComment(adminId, commentId, "Rude");

        ArgumentCaptor<CommentRemovedEvent> captor = ArgumentCaptor.forClass(CommentRemovedEvent.class);
        verify(publisher).publishEvent(captor.capture());
        assertThat(captor.getValue().onPost()).isFalse();
    }

    // ---- profiles (spec 4.7) ------------------------------------------------------------------

    private final UUID profileId = UUID.randomUUID();
    private final OffsetDateTime t0 = OffsetDateTime.parse("2026-12-01T10:00:00Z");

    private User lockedProfile(String username, String avatarPath) {
        User u = User.builder().id(profileId).firstName("Tia").lastName("Target").email("tia@example.test")
                .username(username).avatarPath(avatarPath).build();
        when(userRepository.findForUpdateById(profileId)).thenReturn(Optional.of(u));
        return u;
    }

    private void newestOpenReport(String username, String avatarPath) {
        ContentReport r = ContentReport.builder().id(UUID.randomUUID()).reporterId(UUID.randomUUID())
                .reportedUserId(profileId).reportedUsername(username).reportedAvatarPath(avatarPath)
                .reason(ReportReason.OFFENSIVE).createdAt(t0).build();
        when(reportRepository.findFirstByReportedUserIdAndStateOrderByCreatedAtDescIdDesc(profileId, ContentReport.OPEN))
                .thenReturn(Optional.of(r));
    }

    private static void assertPhotoChanged(Throwable thrown) {
        assertThat(thrown).isInstanceOfSatisfying(ReportException.class, e -> {
            assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
            assertThat(e.getCode()).isEqualTo("photo_changed");
            assertThat(e.getMessage()).isEqualTo("The photo has changed since this report.");
        });
    }

    @Test
    void removeAvatar_clearsThePhoto_deletesTheFile_actionsReports_andEmails() {
        String path = profileId + "/a.webp";
        User u = lockedProfile("tia", path);
        newestOpenReport("tia", path);
        when(reportRepository.actionOpenForUser(profileId)).thenReturn(2);

        service.removeAvatar(adminId, profileId, "  Not a food photo  ");

        assertThat(u.getAvatarPath()).isNull();
        assertThat(u.getUsername()).isEqualTo("tia");
        verify(reportRepository).actionOpenForUser(profileId);
        ArgumentCaptor<Object> captor = ArgumentCaptor.forClass(Object.class);
        verify(publisher, times(2)).publishEvent(captor.capture());
        assertThat(captor.getAllValues()).containsExactlyInAnyOrder(
                new AvatarFileDeletedEvent(path),
                new ProfileActionedEvent(profileId, ProfileActionedEvent.Action.PHOTO_REMOVED, "tia",
                        "Not a food photo", "tia@example.test", adminId));
    }

    @Test
    void removeAvatar_locksTheUserBeforeReadingAnything() {
        String path = profileId + "/a.webp";
        lockedProfile("tia", path);
        newestOpenReport("tia", path);
        when(reportRepository.actionOpenForUser(profileId)).thenReturn(1);

        service.removeAvatar(adminId, profileId, "Spam");

        var order = inOrder(userRepository, reportRepository);
        order.verify(userRepository).findForUpdateById(profileId);
        order.verify(reportRepository).findFirstByReportedUserIdAndStateOrderByCreatedAtDescIdDesc(profileId, ContentReport.OPEN);
        order.verify(reportRepository).actionOpenForUser(profileId);
        verify(userRepository, never()).findById(any());
    }

    @Test
    void removeAvatar_whenThePhotoChangedSinceTheReport_is409AndRemovesNothing() {
        User u = lockedProfile("tia", profileId + "/new.webp");
        newestOpenReport("tia", profileId + "/old.webp");

        assertPhotoChanged(catchThrowable(() -> service.removeAvatar(adminId, profileId, "Spam")));

        assertThat(u.getAvatarPath()).isEqualTo(profileId + "/new.webp");
        verify(reportRepository, never()).actionOpenForUser(any());
        verifyNoInteractions(publisher);
    }

    @Test
    void removeAvatar_whenThePhotoIsAlreadyGone_is409() {
        lockedProfile("tia", null);
        newestOpenReport("tia", profileId + "/old.webp");

        assertPhotoChanged(catchThrowable(() -> service.removeAvatar(adminId, profileId, "Spam")));
        verify(reportRepository, never()).actionOpenForUser(any());
        verifyNoInteractions(publisher);
    }

    @Test
    void removeAvatar_whenTheReportHadNoPhoto_is409() {
        lockedProfile("tia", profileId + "/new.webp");
        newestOpenReport("tia", null);

        assertPhotoChanged(catchThrowable(() -> service.removeAvatar(adminId, profileId, "Spam")));
        verifyNoInteractions(publisher);
    }

    @Test
    void removeAvatar_withoutAnOpenReport_is404() {
        lockedProfile("tia", profileId + "/a.webp");
        when(reportRepository.findFirstByReportedUserIdAndStateOrderByCreatedAtDescIdDesc(profileId, ContentReport.OPEN))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.removeAvatar(adminId, profileId, "Spam"))
                .isExactlyInstanceOf(ResourceNotFoundException.class);
        verifyNoInteractions(publisher);
    }

    @Test
    void removeAvatar_unknownUser_is404() {
        when(userRepository.findForUpdateById(profileId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.removeAvatar(adminId, profileId, "Spam"))
                .isExactlyInstanceOf(ResourceNotFoundException.class);
        verifyNoInteractions(reportRepository, publisher);
    }

    @Test
    void removeAvatar_badReason_touchesNothing() {
        assertThatThrownBy(() -> service.removeAvatar(adminId, profileId, " "))
                .isInstanceOf(InvalidReviewReasonException.class);
        verifyNoInteractions(userRepository, reportRepository, publisher);
    }

    @Test
    void resetUsername_retiresTheName_clearsIt_actionsReports_andEmails() {
        User u = lockedProfile("tia.rude", profileId + "/a.webp");
        newestOpenReport("tia.rude", profileId + "/a.webp");
        when(reportRepository.actionOpenForUser(profileId)).thenReturn(3);

        service.resetUsername(adminId, profileId, " Offensive name ");

        assertThat(u.getUsername()).isNull();
        assertThat(u.getAvatarPath()).isEqualTo(profileId + "/a.webp");
        ArgumentCaptor<RetiredUsername> retired = ArgumentCaptor.forClass(RetiredUsername.class);
        verify(retiredRepository).save(retired.capture());
        assertThat(retired.getValue().getUsername()).isEqualTo("tia.rude");
        verify(publisher).publishEvent(new ProfileActionedEvent(profileId, ProfileActionedEvent.Action.USERNAME_RESET,
                "tia.rude", "Offensive name", "tia@example.test", adminId));
    }

    @Test
    void resetUsername_locksTheUserFirst() {
        lockedProfile("tia", null);
        newestOpenReport("tia", null);
        when(reportRepository.actionOpenForUser(profileId)).thenReturn(1);

        service.resetUsername(adminId, profileId, "Rude");

        var order = inOrder(userRepository, reportRepository);
        order.verify(userRepository).findForUpdateById(profileId);
        order.verify(reportRepository).findFirstByReportedUserIdAndStateOrderByCreatedAtDescIdDesc(profileId, ContentReport.OPEN);
        order.verify(reportRepository).actionOpenForUser(profileId);
        verify(userRepository, never()).findById(any());
    }

    @Test
    void resetUsername_withoutAnOpenReport_is404AndChangesNothing() {
        User u = lockedProfile("tia", null);
        when(reportRepository.findFirstByReportedUserIdAndStateOrderByCreatedAtDescIdDesc(profileId, ContentReport.OPEN))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.resetUsername(adminId, profileId, "Rude"))
                .isExactlyInstanceOf(ResourceNotFoundException.class);
        assertThat(u.getUsername()).isEqualTo("tia");
        verify(reportRepository, never()).actionOpenForUser(any());
        verify(retiredRepository, never()).save(any());
        verifyNoInteractions(publisher);
    }

    @Test
    void resetUsername_unknownUser_is404() {
        when(userRepository.findForUpdateById(profileId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.resetUsername(adminId, profileId, "Rude"))
                .isExactlyInstanceOf(ResourceNotFoundException.class);
        verifyNoInteractions(reportRepository, retiredRepository, publisher);
    }

    @Test
    void resetUsername_ofSomeoneWithoutAName_retiresNothingButClosesTheReports() {
        lockedProfile(null, null);
        newestOpenReport(null, null);
        when(reportRepository.actionOpenForUser(profileId)).thenReturn(1);

        service.resetUsername(adminId, profileId, "Rude");

        verify(retiredRepository, never()).save(any());
        verify(publisher).publishEvent(new ProfileActionedEvent(profileId, ProfileActionedEvent.Action.USERNAME_RESET,
                null, "Rude", "tia@example.test", adminId));
    }

    @Test
    void resetUsername_afterARename_alsoRetiresTheReportedNameWhenNobodyHoldsIt() {
        User u = lockedProfile("tia.new", null);
        newestOpenReport("tia.rude", null); // the name the reporter saw, since renamed away from
        when(reportRepository.actionOpenForUser(profileId)).thenReturn(1);
        when(userRepository.findByUsername("tia.rude")).thenReturn(Optional.empty());

        service.resetUsername(adminId, profileId, "Rude");

        assertThat(u.getUsername()).isNull();
        ArgumentCaptor<RetiredUsername> retired = ArgumentCaptor.forClass(RetiredUsername.class);
        verify(retiredRepository, times(2)).save(retired.capture());
        assertThat(retired.getAllValues()).extracting(RetiredUsername::getUsername)
                .containsExactlyInAnyOrder("tia.new", "tia.rude");
        verify(publisher).publishEvent(new ProfileActionedEvent(profileId, ProfileActionedEvent.Action.USERNAME_RESET,
                "tia.new", "Rude", "tia@example.test", adminId));
    }

    @Test
    void resetUsername_afterARename_leavesTheReportedNameAloneWhenSomeoneElseHoldsIt() {
        lockedProfile("tia.new", null);
        newestOpenReport("tia.rude", null);
        when(reportRepository.actionOpenForUser(profileId)).thenReturn(1);
        when(userRepository.findByUsername("tia.rude")).thenReturn(Optional.of(
                User.builder().id(commenterId).username("tia.rude").build()));

        service.resetUsername(adminId, profileId, "Rude");

        ArgumentCaptor<RetiredUsername> retired = ArgumentCaptor.forClass(RetiredUsername.class);
        verify(retiredRepository).save(retired.capture());
        assertThat(retired.getValue().getUsername()).isEqualTo("tia.new");
    }

    @Test
    void resetUsername_retiresCapitalisedNamesLowerCased_andComparesTheReportedNameIgnoringCase() {
        User u = lockedProfile("Tia.Rude", null);
        newestOpenReport("tia.rude", null); // same name as the current one, only the case differs
        when(reportRepository.actionOpenForUser(profileId)).thenReturn(1);

        service.resetUsername(adminId, profileId, "Rude");

        assertThat(u.getUsername()).isNull();
        ArgumentCaptor<RetiredUsername> retired = ArgumentCaptor.forClass(RetiredUsername.class);
        verify(retiredRepository).save(retired.capture()); // once: the reported name is the same name
        assertThat(retired.getValue().getUsername()).isEqualTo("tia.rude");
    }

    @Test
    void resetUsername_afterARename_doesNotRetireAnAlreadyRetiredNameTwice() {
        lockedProfile("tia.new", null);
        newestOpenReport("tia.rude", null);
        when(reportRepository.actionOpenForUser(profileId)).thenReturn(1);
        when(retiredRepository.existsById("tia.rude")).thenReturn(true);

        service.resetUsername(adminId, profileId, "Rude");

        ArgumentCaptor<RetiredUsername> retired = ArgumentCaptor.forClass(RetiredUsername.class);
        verify(retiredRepository).save(retired.capture());
        assertThat(retired.getValue().getUsername()).isEqualTo("tia.new");
    }

    @Test
    void resetUsername_badReason_touchesNothing() {
        assertThatThrownBy(() -> service.resetUsername(adminId, profileId, ""))
                .isInstanceOf(InvalidReviewReasonException.class);
        verifyNoInteractions(userRepository, reportRepository, retiredRepository, publisher);
    }

    @Test
    void resetName_isThenRefusedAsTaken_forEveryone_includingItsFormerOwner() {
        // the retired name lands in an in-memory table that UserService reads, as retired_usernames would be
        Set<String> retiredNames = new HashSet<>();
        when(retiredRepository.save(any(RetiredUsername.class))).thenAnswer(inv -> {
            retiredNames.add(inv.<RetiredUsername>getArgument(0).getUsername());
            return inv.getArgument(0);
        });
        when(retiredRepository.existsById(any())).thenAnswer(inv -> retiredNames.contains(inv.<String>getArgument(0)));
        lockedProfile("tia.rude", null);
        newestOpenReport("tia.rude", null);
        when(reportRepository.actionOpenForUser(profileId)).thenReturn(1);

        service.resetUsername(adminId, profileId, "Rude");

        UserService users = new UserService(userRepository, mock(RecipeRepository.class),
                mock(UserPreferencesRepository.class), retiredRepository, new AvatarPaths("https://x/avatars"),
                mock(Blocks.class), mock(BlockRepository.class), mock(FollowRepository.class));
        User someoneElse = User.builder().id(commenterId).firstName("Cy").lastName("C").email("c@example.test")
                .username("cy").build();
        when(userRepository.findForUpdateById(commenterId)).thenReturn(Optional.of(someoneElse));
        when(userRepository.findByUsername("tia.rude")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> users.updateProfile(commenterId, new UserCreateDto("Cy", "C", "Tia.Rude")))
                .isInstanceOfSatisfying(InvalidUsernameException.class, e -> assertThat(e.getReason()).isEqualTo("taken"));
        assertThatThrownBy(() -> users.updateProfile(profileId, new UserCreateDto("Tia", "Target", "tia.rude")))
                .isInstanceOfSatisfying(InvalidUsernameException.class, e -> assertThat(e.getReason()).isEqualTo("taken"));
        assertThat(users.checkAvailable("tia.rude").reason()).isEqualTo("taken");
    }
}
