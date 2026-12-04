package mk.ukim.finki.wp.recipeappbackend.service;

import mk.ukim.finki.wp.recipeappbackend.profile.UsernameGuard;
import mk.ukim.finki.wp.recipeappbackend.exception.ReportException;
import mk.ukim.finki.wp.recipeappbackend.exception.ResourceNotFoundException;
import mk.ukim.finki.wp.recipeappbackend.model.RecipeStatus;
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
import mk.ukim.finki.wp.recipeappbackend.repository.RecipeCommentRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.RecipeRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Spec 3.3: the reporting rules, their order, the row lock and hiding at the third distinct reporter. */
class ReportServiceTest {
    private final UsernameGuard usernameGuard = org.mockito.Mockito.mock(UsernameGuard.class);


    private static final Instant NOW = Instant.parse("2026-11-07T12:00:00Z");
    private static final OffsetDateTime NOW_UTC = OffsetDateTime.ofInstant(NOW, ZoneOffset.UTC);

    private final UUID authorId = UUID.randomUUID();
    private final UUID commenterId = UUID.randomUUID();
    private final UUID reporterId = UUID.randomUUID();

    private ContentReportRepository reportRepository;
    private RecipeRepository recipeRepository;
    private RecipeCommentRepository commentRepository;
    private PostRepository postRepository;
    private UserRepository userRepository;
    private Blocks blocks;
    private ReportService service;

    private Recipe recipe;
    private RecipeComment comment;

    @BeforeEach
    void setUp() {
        reportRepository = mock(ContentReportRepository.class);
        recipeRepository = mock(RecipeRepository.class);
        commentRepository = mock(RecipeCommentRepository.class);
        postRepository = mock(PostRepository.class);
        userRepository = mock(UserRepository.class);
        blocks = mock(Blocks.class);
        service = new ReportService(reportRepository, recipeRepository, postRepository, userRepository,
                new CommentParents(commentRepository, recipeRepository, postRepository,
                        mock(RecipeVisibility.class), mock(PostVisibility.class), mock(Blocks.class)),
                usernameGuard, blocks, Clock.fixed(NOW, ZoneOffset.UTC));

        recipe = recipe(RecipeStatus.APPROVED, null);
        comment = comment(recipe, null);
        when(reportRepository.saveAndFlush(any(ContentReport.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    private Recipe recipe(RecipeStatus status, OffsetDateTime hiddenAt) {
        Recipe r = Recipe.builder()
                .id(UUID.randomUUID())
                .title("Soup")
                .status(status)
                .everApproved(status == RecipeStatus.APPROVED)
                .approvedTitle("Soup")
                .hiddenAt(hiddenAt)
                .user(User.builder().id(authorId).build())
                .build();
        when(recipeRepository.findForReviewById(r.getId())).thenReturn(Optional.of(r));
        when(recipeRepository.findById(r.getId())).thenReturn(Optional.of(r));
        return r;
    }

    private RecipeComment comment(Recipe on, OffsetDateTime hiddenAt) {
        RecipeComment c = RecipeComment.builder()
                .id(UUID.randomUUID())
                .recipe(on)
                .user(User.builder().id(commenterId).build())
                .body("Too salty")
                .hiddenAt(hiddenAt)
                .build();
        when(commentRepository.findRecipeIdById(c.getId())).thenReturn(Optional.of(on.getId()));
        when(commentRepository.findForUpdateById(c.getId())).thenReturn(Optional.of(c));
        when(commentRepository.findById(c.getId())).thenReturn(Optional.of(c));
        return c;
    }

    private static ReportCreateDto recipeReport(UUID recipeId) {
        return new ReportCreateDto(recipeId, null, null, null, "spam", null);
    }

    private static ReportCreateDto commentReport(UUID commentId) {
        return new ReportCreateDto(null, commentId, null, null, "offensive", null);
    }

    private static void assertReportError(Throwable thrown, HttpStatus status, String code) {
        assertThat(thrown).isExactlyInstanceOf(ReportException.class);
        ReportException ex = (ReportException) thrown;
        assertThat(ex.getStatus()).isEqualTo(status);
        assertThat(ex.getCode()).isEqualTo(code);
    }

    private ContentReport savedReport() {
        ArgumentCaptor<ContentReport> captor = ArgumentCaptor.forClass(ContentReport.class);
        verify(reportRepository).saveAndFlush(captor.capture());
        return captor.getValue();
    }

    // ---- saving ----

    @Test
    void report_recipe_savesOpenReport() {
        service.report(reporterId, new ReportCreateDto(recipe.getId(), null, null, null, "not_food", "  Not a recipe  "));

        ContentReport saved = savedReport();
        assertThat(saved.getReporterId()).isEqualTo(reporterId);
        assertThat(saved.getRecipeId()).isEqualTo(recipe.getId());
        assertThat(saved.getCommentId()).isNull();
        assertThat(saved.getReason()).isEqualTo(ReportReason.NOT_FOOD);
        assertThat(saved.getNote()).isEqualTo("Not a recipe");
        assertThat(saved.getState()).isEqualTo(ContentReport.OPEN);
    }

    @Test
    void report_comment_savesOpenReport() {
        service.report(reporterId, commentReport(comment.getId()));

        ContentReport saved = savedReport();
        assertThat(saved.getCommentId()).isEqualTo(comment.getId());
        assertThat(saved.getRecipeId()).isNull();
        assertThat(saved.getReason()).isEqualTo(ReportReason.OFFENSIVE);
        assertThat(saved.getState()).isEqualTo(ContentReport.OPEN);
    }

    @Test
    void report_eachOfTheFiveReasons_isAccepted() {
        for (String reason : List.of("spam", "offensive", "unsafe", "not_food", "other")) {
            Recipe r = recipe(RecipeStatus.APPROVED, null);
            service.report(reporterId, new ReportCreateDto(r.getId(), null, null, null, reason, null));
        }
        verify(reportRepository, times(5)).saveAndFlush(any());
    }

    @Test
    void report_blankNote_storedAsNull() {
        service.report(reporterId, new ReportCreateDto(recipe.getId(), null, null, null, "spam", "   "));

        assertThat(savedReport().getNote()).isNull();
    }

    @Test
    void report_note500Chars_isAccepted() {
        service.report(reporterId, new ReportCreateDto(recipe.getId(), null, null, null, "other", "x".repeat(500)));

        assertThat(savedReport().getNote()).hasSize(500);
    }

    // ---- invalid_report (400), checked before anything is read ----

    @Test
    void report_bothIdsOrNeither_isInvalidReport400() {
        Throwable both = catchThrowable(() ->
                service.report(reporterId, new ReportCreateDto(recipe.getId(), comment.getId(), null, null, "spam", null)));
        Throwable neither = catchThrowable(() ->
                service.report(reporterId, new ReportCreateDto(null, null, null, null, "spam", null)));

        assertReportError(both, HttpStatus.BAD_REQUEST, "invalid_report");
        assertReportError(neither, HttpStatus.BAD_REQUEST, "invalid_report");
        verifyNoInteractions(reportRepository, recipeRepository, commentRepository);
    }

    @Test
    void report_unknownReason_isInvalidReport400() {
        for (String reason : new String[] {"rude", "SPAM", "", null}) {
            Throwable thrown = catchThrowable(() ->
                    service.report(reporterId, new ReportCreateDto(recipe.getId(), null, null, null, reason, null)));
            assertReportError(thrown, HttpStatus.BAD_REQUEST, "invalid_report");
        }
        verifyNoInteractions(reportRepository, recipeRepository, commentRepository);
    }

    @Test
    void report_note501Chars_isInvalidReport400() {
        Throwable thrown = catchThrowable(() ->
                service.report(reporterId, new ReportCreateDto(recipe.getId(), null, null, null, "spam", "x".repeat(501))));

        assertReportError(thrown, HttpStatus.BAD_REQUEST, "invalid_report");
        verifyNoInteractions(reportRepository, recipeRepository, commentRepository);
    }

    // ---- 404: missing or not live, for everyone ----

    @Test
    void report_missingRecipeOrComment_is404() {
        UUID unknown = UUID.randomUUID();
        when(recipeRepository.findForReviewById(unknown)).thenReturn(Optional.empty());
        when(commentRepository.findRecipeIdById(unknown)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.report(reporterId, recipeReport(unknown)))
                .isExactlyInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.report(reporterId, commentReport(unknown)))
                .isExactlyInstanceOf(ResourceNotFoundException.class);
        verify(reportRepository, never()).saveAndFlush(any());
    }

    @Test
    void report_hiddenRecipe_is404() {
        Recipe hidden = recipe(RecipeStatus.APPROVED, NOW_UTC.minusDays(1));

        assertThatThrownBy(() -> service.report(reporterId, recipeReport(hidden.getId())))
                .isExactlyInstanceOf(ResourceNotFoundException.class);
        verify(reportRepository, never()).saveAndFlush(any());
    }

    @Test
    void report_recipeOnlyVisibleToAuthor_is404ForOthers() {
        Recipe rejected = recipe(RecipeStatus.REJECTED, null);

        assertThatThrownBy(() -> service.report(reporterId, recipeReport(rejected.getId())))
                .isExactlyInstanceOf(ResourceNotFoundException.class);
        // the 404 comes before the own-content check, so the author gets it too
        assertThatThrownBy(() -> service.report(authorId, recipeReport(rejected.getId())))
                .isExactlyInstanceOf(ResourceNotFoundException.class);
        verify(reportRepository, never()).saveAndFlush(any());
    }

    @Test
    void reportComment_onHiddenRecipe_is404() {
        Recipe hidden = recipe(RecipeStatus.APPROVED, NOW_UTC.minusDays(1));
        RecipeComment onHidden = comment(hidden, null);

        assertThatThrownBy(() -> service.report(reporterId, commentReport(onHidden.getId())))
                .isExactlyInstanceOf(ResourceNotFoundException.class);
        verify(reportRepository, never()).saveAndFlush(any());
    }

    @Test
    void reportComment_hiddenComment_is404() {
        RecipeComment hidden = comment(recipe, NOW_UTC.minusDays(1));

        assertThatThrownBy(() -> service.report(reporterId, commentReport(hidden.getId())))
                .isExactlyInstanceOf(ResourceNotFoundException.class);
        // even its author: the 404 comes first
        assertThatThrownBy(() -> service.report(commenterId, commentReport(hidden.getId())))
                .isExactlyInstanceOf(ResourceNotFoundException.class);
        verify(reportRepository, never()).saveAndFlush(any());
    }

    // ---- own_content (403) ----

    @Test
    void report_ownRecipe_isOwnContent403() {
        Throwable thrown = catchThrowable(() ->
                service.report(authorId, recipeReport(recipe.getId())));

        assertReportError(thrown, HttpStatus.FORBIDDEN, "own_content");
        verify(reportRepository, never()).saveAndFlush(any());
    }

    @Test
    void report_ownComment_isOwnContent403() {
        Throwable thrown = catchThrowable(() ->
                service.report(commenterId, commentReport(comment.getId())));

        assertReportError(thrown, HttpStatus.FORBIDDEN, "own_content");
        verify(reportRepository, never()).saveAndFlush(any());
    }

    @Test
    void report_recipeAuthor_canReportSomeoneElsesCommentOnIt() {
        service.report(authorId, commentReport(comment.getId()));

        assertThat(savedReport().getCommentId()).isEqualTo(comment.getId());
    }

    @Test
    void report_recipeWithNoAuthor_isNotOwnContent() {
        recipe.setUser(null);

        service.report(reporterId, recipeReport(recipe.getId()));

        assertThat(savedReport().getRecipeId()).isEqualTo(recipe.getId());
    }

    // ---- report_limit (429) ----

    @Test
    void report_21stIn24Hours_isReportLimit429() {
        when(reportRepository.countByReporterIdAndCreatedAtAfter(reporterId, NOW_UTC.minusHours(24)))
                .thenReturn(20L);

        Throwable thrown = catchThrowable(() ->
                service.report(reporterId, recipeReport(recipe.getId())));

        assertReportError(thrown, HttpStatus.TOO_MANY_REQUESTS, "report_limit");
        verify(reportRepository, never()).saveAndFlush(any());
    }

    @Test
    void report_20thIn24Hours_isAllowed() {
        when(reportRepository.countByReporterIdAndCreatedAtAfter(reporterId, NOW_UTC.minusHours(24)))
                .thenReturn(19L);

        service.report(reporterId, recipeReport(recipe.getId()));

        verify(reportRepository).saveAndFlush(any());
    }

    @Test
    void report_ownContent_comesBeforeTheLimit() {
        when(reportRepository.countByReporterIdAndCreatedAtAfter(eq(authorId), any())).thenReturn(20L);

        Throwable thrown = catchThrowable(() ->
                service.report(authorId, recipeReport(recipe.getId())));

        assertReportError(thrown, HttpStatus.FORBIDDEN, "own_content");
    }

    // ---- already_reported (409) ----

    @Test
    void report_twice_isAlreadyReported409() {
        // the exists check counts every state, so a dismissed first report is also caught here
        when(reportRepository.existsByReporterIdAndRecipeId(reporterId, recipe.getId())).thenReturn(true);
        when(reportRepository.existsByReporterIdAndCommentId(reporterId, comment.getId())).thenReturn(true);

        Throwable onRecipe = catchThrowable(() ->
                service.report(reporterId, recipeReport(recipe.getId())));
        Throwable onComment = catchThrowable(() ->
                service.report(reporterId, commentReport(comment.getId())));

        assertReportError(onRecipe, HttpStatus.CONFLICT, "already_reported");
        assertReportError(onComment, HttpStatus.CONFLICT, "already_reported");
        verify(reportRepository, never()).saveAndFlush(any());
    }

    @Test
    void report_uniquePairViolation_isAlreadyReported409() {
        when(reportRepository.saveAndFlush(any(ContentReport.class)))
                .thenThrow(new DataIntegrityViolationException("content_reports_reporter_id_recipe_id_key"));

        Throwable thrown = catchThrowable(() ->
                service.report(reporterId, recipeReport(recipe.getId())));

        assertReportError(thrown, HttpStatus.CONFLICT, "already_reported");
    }

    @Test
    void report_otherIntegrityViolation_isNotMappedTo409() {
        DataIntegrityViolationException fk = new DataIntegrityViolationException("content_reports_reporter_id_fkey");
        when(reportRepository.saveAndFlush(any(ContentReport.class))).thenThrow(fk);

        assertThatThrownBy(() -> service.report(reporterId, recipeReport(recipe.getId()))).isSameAs(fk);
    }

    @Test
    void report_limit_comesBeforeAlreadyReported() {
        when(reportRepository.countByReporterIdAndCreatedAtAfter(eq(reporterId), any())).thenReturn(20L);
        when(reportRepository.existsByReporterIdAndRecipeId(reporterId, recipe.getId())).thenReturn(true);

        Throwable thrown = catchThrowable(() ->
                service.report(reporterId, recipeReport(recipe.getId())));

        assertReportError(thrown, HttpStatus.TOO_MANY_REQUESTS, "report_limit");
    }

    // ---- hiding ----

    @Test
    void secondReport_doesNotHide() {
        when(reportRepository.countOpenDistinctReportersForRecipe(recipe.getId())).thenReturn(2L);

        service.report(reporterId, recipeReport(recipe.getId()));

        assertThat(recipe.getHiddenAt()).isNull();
    }

    @Test
    void thirdReport_hidesOnce() {
        when(reportRepository.countOpenDistinctReportersForRecipe(recipe.getId())).thenReturn(3L, 4L);

        service.report(reporterId, recipeReport(recipe.getId()));
        assertThat(recipe.getHiddenAt()).isEqualTo(NOW_UTC);

        // the item is no longer live, so a fourth report is a 404 and hiddenAt stays as it was
        assertThatThrownBy(() -> service.report(UUID.randomUUID(), recipeReport(recipe.getId())))
                .isExactlyInstanceOf(ResourceNotFoundException.class);
        assertThat(recipe.getHiddenAt()).isEqualTo(NOW_UTC);
    }

    @Test
    void thirdReport_onAComment_hidesTheCommentOnly() {
        when(reportRepository.countOpenDistinctReportersForComment(comment.getId())).thenReturn(3L);

        service.report(reporterId, commentReport(comment.getId()));

        assertThat(comment.getHiddenAt()).isEqualTo(NOW_UTC);
        assertThat(recipe.getHiddenAt()).isNull();
    }

    @Test
    void thirdReport_onAnAlreadyHiddenItem_keepsItsHiddenAt() {
        // the reporter's lookup raced the hide: the locked row is already hidden, so it is a 404
        OffsetDateTime earlier = NOW_UTC.minusHours(1);
        recipe.setHiddenAt(earlier);
        when(reportRepository.countOpenDistinctReportersForRecipe(recipe.getId())).thenReturn(4L);

        assertThatThrownBy(() -> service.report(reporterId, recipeReport(recipe.getId())))
                .isExactlyInstanceOf(ResourceNotFoundException.class);
        assertThat(recipe.getHiddenAt()).isEqualTo(earlier);
    }

    @Test
    void dismissedReports_doNotCountTowardHiding() {
        // two earlier reports were dismissed; only open reports from distinct people are counted
        when(reportRepository.countOpenDistinctReportersForRecipe(recipe.getId())).thenReturn(1L);

        service.report(reporterId, recipeReport(recipe.getId()));

        verify(reportRepository).countOpenDistinctReportersForRecipe(recipe.getId());
        assertThat(recipe.getHiddenAt()).isNull();
    }

    @Test
    void hideCount_isTakenAfterTheInsert() {
        when(reportRepository.countOpenDistinctReportersForRecipe(recipe.getId())).thenReturn(3L);

        service.report(reporterId, recipeReport(recipe.getId()));

        InOrder order = inOrder(reportRepository);
        order.verify(reportRepository).saveAndFlush(any());
        order.verify(reportRepository).countOpenDistinctReportersForRecipe(recipe.getId());
    }

    // ---- the row lock ----

    @Test
    void report_takesTheRowLock() {
        service.report(reporterId, recipeReport(recipe.getId()));
        verify(recipeRepository).findForReviewById(recipe.getId());
        verify(recipeRepository, never()).findById(any());

        clearInvocations(recipeRepository, commentRepository);
        service.report(reporterId, commentReport(comment.getId()));
        // recipe first, then the comment: the same order as an admin removing the recipe
        InOrder order = inOrder(commentRepository, recipeRepository);
        order.verify(commentRepository).findRecipeIdById(comment.getId());
        order.verify(recipeRepository).findForReviewById(recipe.getId());
        order.verify(commentRepository).findForUpdateById(comment.getId());
        verify(commentRepository, never()).findById(any());
    }

    // ---- what the caller has reported ----

    @Test
    void mine_listsOnlyTheReportedOnes() {
        UUID other = UUID.randomUUID();
        when(reportRepository.existsByReporterIdAndRecipeId(reporterId, recipe.getId())).thenReturn(true);
        when(reportRepository.findReportedCommentIds(eq(reporterId), anyCollection()))
                .thenReturn(List.of(comment.getId()));

        MyReportsDto mine = service.mine(reporterId, recipe.getId(), null, null, List.of(comment.getId(), other));

        assertThat(mine.recipeIds()).containsExactly(recipe.getId());
        assertThat(mine.commentIds()).containsExactly(comment.getId());
    }

    @Test
    void mine_unreportedRecipe_isEmpty() {
        MyReportsDto mine = service.mine(reporterId, recipe.getId(), null, null, null);

        assertThat(mine.recipeIds()).isEmpty();
        assertThat(mine.commentIds()).isEmpty();
        verify(reportRepository, never()).findReportedCommentIds(any(), any());
    }

    @Test
    void mine_nothingAsked_isEmptyWithoutQueries() {
        MyReportsDto mine = service.mine(reporterId, null, null, null, List.of());

        assertThat(mine.recipeIds()).isEmpty();
        assertThat(mine.commentIds()).isEmpty();
        verifyNoInteractions(reportRepository);
    }

    @Test
    void mine_over100CommentIds_isInvalidReport400() {
        List<UUID> ids = new ArrayList<>();
        IntStream.range(0, 101).forEach(i -> ids.add(UUID.randomUUID()));

        Throwable thrown = catchThrowable(() ->
                service.mine(reporterId, null, null, null, ids));

        assertReportError(thrown, HttpStatus.BAD_REQUEST, "invalid_report");
        verifyNoInteractions(reportRepository);
    }

    @Test
    void mine_100CommentIds_isAllowed() {
        List<UUID> ids = new ArrayList<>();
        IntStream.range(0, 100).forEach(i -> ids.add(UUID.randomUUID()));
        when(reportRepository.findReportedCommentIds(eq(reporterId), anyCollection())).thenReturn(List.of());

        assertThat(service.mine(reporterId, null, null, null, ids).commentIds()).isEmpty();
        verify(reportRepository).findReportedCommentIds(eq(reporterId), any(Collection.class));
    }

    // ---- posts and post comments ----

    private Post post(OffsetDateTime hiddenAt) {
        Post p = Post.builder().id(UUID.randomUUID()).caption("Pasta night").hiddenAt(hiddenAt)
                .user(User.builder().id(authorId).build()).build();
        when(postRepository.findForUpdateById(p.getId())).thenReturn(Optional.of(p));
        return p;
    }

    private RecipeComment postComment(Post on, OffsetDateTime hiddenAt) {
        RecipeComment c = RecipeComment.builder()
                .id(UUID.randomUUID())
                .post(on)
                .user(User.builder().id(commenterId).build())
                .body("Looks great")
                .hiddenAt(hiddenAt)
                .build();
        when(commentRepository.findPostIdById(c.getId())).thenReturn(Optional.of(on.getId()));
        when(commentRepository.findForUpdateById(c.getId())).thenReturn(Optional.of(c));
        return c;
    }

    private static ReportCreateDto postReport(UUID postId) {
        return new ReportCreateDto(null, null, postId, null, "spam", null);
    }

    @Test
    void reportPost_savesOpenReportUnderThePostLock() {
        Post p = post(null);

        service.report(reporterId, postReport(p.getId()));

        ContentReport saved = savedReport();
        assertThat(saved.getPostId()).isEqualTo(p.getId());
        assertThat(saved.getRecipeId()).isNull();
        assertThat(saved.getCommentId()).isNull();
        verify(postRepository).findForUpdateById(p.getId());
    }

    @Test
    void reportPost_thirdDistinctReporter_hides() {
        Post p = post(null);
        when(reportRepository.countOpenDistinctReportersForPost(p.getId())).thenReturn(3L);

        service.report(reporterId, postReport(p.getId()));

        assertThat(p.getHiddenAt()).isEqualTo(NOW_UTC);
    }

    @Test
    void reportPost_secondReporter_doesNotHide() {
        Post p = post(null);
        when(reportRepository.countOpenDistinctReportersForPost(p.getId())).thenReturn(2L);

        service.report(reporterId, postReport(p.getId()));

        assertThat(p.getHiddenAt()).isNull();
    }

    @Test
    void reportPost_own_isOwnContent() {
        Post p = post(null);

        Throwable thrown = catchThrowable(() -> service.report(authorId, postReport(p.getId())));

        assertReportError(thrown, HttpStatus.FORBIDDEN, "own_content");
        verify(reportRepository, never()).saveAndFlush(any());
    }

    @Test
    void reportPost_twice_isAlreadyReported() {
        Post p = post(null);
        when(reportRepository.existsByReporterIdAndPostId(reporterId, p.getId())).thenReturn(true);

        Throwable thrown = catchThrowable(() -> service.report(reporterId, postReport(p.getId())));

        assertReportError(thrown, HttpStatus.CONFLICT, "already_reported");
        verify(reportRepository, never()).saveAndFlush(any());
    }

    @Test
    void reportPost_uniquePairViolation_isAlreadyReported() {
        Post p = post(null);
        when(reportRepository.saveAndFlush(any(ContentReport.class)))
                .thenThrow(new DataIntegrityViolationException("content_reports_reporter_id_post_id_key"));

        Throwable thrown = catchThrowable(() -> service.report(reporterId, postReport(p.getId())));

        assertReportError(thrown, HttpStatus.CONFLICT, "already_reported");
    }

    @Test
    void reportPost_hidden_is404() {
        Post hidden = post(NOW_UTC.minusDays(1));

        assertThatThrownBy(() -> service.report(reporterId, postReport(hidden.getId())))
                .isExactlyInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.report(authorId, postReport(hidden.getId())))
                .isExactlyInstanceOf(ResourceNotFoundException.class);
        verify(reportRepository, never()).saveAndFlush(any());
    }

    @Test
    void reportPost_missing_is404() {
        UUID unknown = UUID.randomUUID();
        when(postRepository.findForUpdateById(unknown)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.report(reporterId, postReport(unknown)))
                .isExactlyInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void reportPostComment_locksThePostThenTheComment() {
        Post p = post(null);
        RecipeComment c = postComment(p, null);
        when(reportRepository.countOpenDistinctReportersForComment(c.getId())).thenReturn(3L);

        service.report(reporterId, commentReport(c.getId()));

        InOrder order = inOrder(commentRepository, postRepository);
        order.verify(postRepository).findForUpdateById(p.getId());
        order.verify(commentRepository).findForUpdateById(c.getId());
        assertThat(savedReport().getCommentId()).isEqualTo(c.getId());
        assertThat(c.getHiddenAt()).isEqualTo(NOW_UTC);
        assertThat(p.getHiddenAt()).isNull();
        verify(recipeRepository, never()).findForReviewById(any());
    }

    @Test
    void reportPostComment_onHiddenPost_is404() {
        Post hidden = post(NOW_UTC.minusDays(1));
        RecipeComment c = postComment(hidden, null);

        assertThatThrownBy(() -> service.report(reporterId, commentReport(c.getId())))
                .isExactlyInstanceOf(ResourceNotFoundException.class);
        verify(reportRepository, never()).saveAndFlush(any());
    }

    // ---- blocks (spec 4.5): the other person's post or comment is the plain 404 ----

    @Test
    void reportPost_byAuthorInABlock_is404() {
        Post p = post(null);
        when(blocks.between(reporterId, authorId)).thenReturn(true);

        assertThatThrownBy(() -> service.report(reporterId, postReport(p.getId())))
                .isExactlyInstanceOf(ResourceNotFoundException.class);
        verify(reportRepository, never()).saveAndFlush(any());
    }

    @Test
    void reportComment_byAuthorInABlock_is404() {
        when(blocks.between(reporterId, commenterId)).thenReturn(true);

        assertThatThrownBy(() -> service.report(reporterId, commentReport(comment.getId())))
                .isExactlyInstanceOf(ResourceNotFoundException.class);
        verify(reportRepository, never()).saveAndFlush(any());
    }

    @Test
    void reportPostComment_onPostOfSomeoneInABlock_is404() {
        RecipeComment c = postComment(post(null), null);
        when(blocks.between(reporterId, authorId)).thenReturn(true);

        assertThatThrownBy(() -> service.report(reporterId, commentReport(c.getId())))
                .isExactlyInstanceOf(ResourceNotFoundException.class);
        verify(reportRepository, never()).saveAndFlush(any());
    }

    @Test
    void reportRecipe_ofSomeoneInABlock_isStillAllowed() {
        // recipes stay visible across a block (spec 4.5 non-goal), so they stay reportable
        when(blocks.between(any(), any())).thenReturn(true);

        service.report(reporterId, recipeReport(recipe.getId()));

        assertThat(savedReport().getRecipeId()).isEqualTo(recipe.getId());
    }

    @Test
    void twoTargets_isInvalidReport() {
        Post p = post(null);

        Throwable postAndRecipe = catchThrowable(() ->
                service.report(reporterId, new ReportCreateDto(recipe.getId(), null, p.getId(), null, "spam", null)));
        Throwable postAndComment = catchThrowable(() ->
                service.report(reporterId, new ReportCreateDto(null, comment.getId(), p.getId(), null, "spam", null)));

        assertReportError(postAndRecipe, HttpStatus.BAD_REQUEST, "invalid_report");
        assertReportError(postAndComment, HttpStatus.BAD_REQUEST, "invalid_report");
        verifyNoInteractions(reportRepository);
    }

    @Test
    void mine_returnsPostIds() {
        Post p = post(null);
        when(reportRepository.existsByReporterIdAndPostId(reporterId, p.getId())).thenReturn(true);

        MyReportsDto mine = service.mine(reporterId, null, p.getId(), null, null);

        assertThat(mine.postIds()).containsExactly(p.getId());
        assertThat(mine.recipeIds()).isEmpty();
        assertThat(service.mine(reporterId, null, UUID.randomUUID(), null, null).postIds()).isEmpty();
    }

    @Test
    void userWithoutUsername_cannotReport() {
        org.mockito.Mockito.doThrow(new mk.ukim.finki.wp.recipeappbackend.exception.UsernameRequiredException())
                .when(usernameGuard).require(reporterId);
        assertThatThrownBy(() -> service.report(reporterId, recipeReport(recipe.getId())))
                .isInstanceOf(mk.ukim.finki.wp.recipeappbackend.exception.UsernameRequiredException.class);
        verify(reportRepository, never()).saveAndFlush(any());
        verify(reportRepository, never()).save(any());
    }

    // ---- profile reports (spec 4.7) ----

    private final UUID targetId = UUID.randomUUID();

    private User target(String username, String avatarPath) {
        User u = User.builder().id(targetId).firstName("Tia").lastName("Target").email("t@example.test")
                .username(username).avatarPath(avatarPath).build();
        when(userRepository.findForShareById(targetId)).thenReturn(Optional.of(u));
        return u;
    }

    private static ReportCreateDto userReport(UUID userId) {
        return new ReportCreateDto(null, null, null, userId, "offensive", "Rude photo");
    }

    @Test
    void reportUser_savesASnapshotOfTheNameAndPhoto() {
        target("tia.cooks", targetId + "/a.webp");

        service.report(reporterId, userReport(targetId));

        ContentReport saved = savedReport();
        assertThat(saved.getReportedUserId()).isEqualTo(targetId);
        assertThat(saved.getReportedUsername()).isEqualTo("tia.cooks");
        assertThat(saved.getReportedAvatarPath()).isEqualTo(targetId + "/a.webp");
        assertThat(saved.getReporterId()).isEqualTo(reporterId);
        assertThat(saved.getReason()).isEqualTo(ReportReason.OFFENSIVE);
        assertThat(saved.getNote()).isEqualTo("Rude photo");
        assertThat(saved.getState()).isEqualTo(ContentReport.OPEN);
        assertThat(saved.getRecipeId()).isNull();
        assertThat(saved.getPostId()).isNull();
        assertThat(saved.getCommentId()).isNull();
    }

    @Test
    void reportUser_withoutPhotoOrName_snapshotsNulls() {
        target(null, null);

        service.report(reporterId, userReport(targetId));

        assertThat(savedReport().getReportedUsername()).isNull();
        assertThat(savedReport().getReportedAvatarPath()).isNull();
    }

    @Test
    void reportUser_locksTheReportedPersonsRow() {
        target("tia", null);

        service.report(reporterId, userReport(targetId));

        verify(userRepository).findForShareById(targetId);
        verify(userRepository, never()).findById(any());
        verify(userRepository, never()).save(any());
    }

    @Test
    void reportUser_yourself_isInvalidReport400() {
        Throwable thrown = catchThrowable(() -> service.report(reporterId, userReport(reporterId)));

        assertReportError(thrown, HttpStatus.BAD_REQUEST, "invalid_report");
        verify(reportRepository, never()).saveAndFlush(any());
    }

    @Test
    void reportUser_unknown_is404() {
        when(userRepository.findForShareById(targetId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.report(reporterId, userReport(targetId)))
                .isExactlyInstanceOf(ResourceNotFoundException.class);
        verify(reportRepository, never()).saveAndFlush(any());
    }

    @Test
    void reportUser_whoBlockedTheReporter_is404() {
        target("tia", null);
        when(blocks.blockedBy(reporterId, targetId)).thenReturn(true);

        assertThatThrownBy(() -> service.report(reporterId, userReport(targetId)))
                .isExactlyInstanceOf(ResourceNotFoundException.class);
        verify(reportRepository, never()).saveAndFlush(any());
    }

    @Test
    void reportUser_theReporterBlocked_isStillAllowed() {
        // the reporter blocked them: Blocks.between is true, but only the target's own block hides them
        target("tia", null);
        when(blocks.between(reporterId, targetId)).thenReturn(true);
        when(blocks.blockedBy(reporterId, targetId)).thenReturn(false);

        service.report(reporterId, userReport(targetId));

        assertThat(savedReport().getReportedUserId()).isEqualTo(targetId);
    }

    @Test
    void reportUser_withAnOpenReportBySamePerson_isAlreadyReported409() {
        target("tia", null);
        when(reportRepository.existsByReporterIdAndReportedUserIdAndState(reporterId, targetId, ContentReport.OPEN))
                .thenReturn(true);

        Throwable thrown = catchThrowable(() -> service.report(reporterId, userReport(targetId)));

        assertReportError(thrown, HttpStatus.CONFLICT, "already_reported");
        verify(reportRepository, never()).saveAndFlush(any());
    }

    @Test
    void reportUser_afterTheEarlierReportWasActionedOrDismissed_isAllowed() {
        // only an OPEN report blocks a new one; the repository is asked about the open state only
        target("tia.new", null);
        when(reportRepository.existsByReporterIdAndReportedUserIdAndState(reporterId, targetId, ContentReport.OPEN))
                .thenReturn(false);

        service.report(reporterId, userReport(targetId));

        assertThat(savedReport().getReportedUsername()).isEqualTo("tia.new");
        verify(reportRepository).existsByReporterIdAndReportedUserIdAndState(reporterId, targetId, ContentReport.OPEN);
    }

    @Test
    void reportUser_raceOnTheOpenUniqueIndex_isAlreadyReported409() {
        target("tia", null);
        when(reportRepository.saveAndFlush(any(ContentReport.class))).thenThrow(new DataIntegrityViolationException(
                "duplicate key value violates unique constraint \"content_reports_open_user_per_reporter\""));

        Throwable thrown = catchThrowable(() -> service.report(reporterId, userReport(targetId)));

        assertReportError(thrown, HttpStatus.CONFLICT, "already_reported");
    }

    @Test
    void reportUser_dailyLimitApplies() {
        target("tia", null);
        when(reportRepository.countByReporterIdAndCreatedAtAfter(eq(reporterId), any())).thenReturn(20L);

        Throwable thrown = catchThrowable(() -> service.report(reporterId, userReport(targetId)));

        assertReportError(thrown, HttpStatus.TOO_MANY_REQUESTS, "report_limit");
        verify(reportRepository, never()).saveAndFlush(any());
    }

    @Test
    void reportUser_neverHidesAnything_evenWithManyReporters() {
        target("tia", null);
        when(reportRepository.countOpenDistinctReportersForRecipe(any())).thenReturn(10L);
        when(reportRepository.countOpenDistinctReportersForPost(any())).thenReturn(10L);
        when(reportRepository.countOpenDistinctReportersForComment(any())).thenReturn(10L);

        service.report(reporterId, userReport(targetId));

        verify(reportRepository, never()).countOpenDistinctReportersForRecipe(any());
        verify(reportRepository, never()).countOpenDistinctReportersForPost(any());
        verify(reportRepository, never()).countOpenDistinctReportersForComment(any());
        verify(userRepository, never()).save(any());
    }

    @Test
    void reportUser_plusAnotherTarget_isInvalidReport() {
        Throwable thrown = catchThrowable(() ->
                service.report(reporterId, new ReportCreateDto(recipe.getId(), null, null, targetId, "spam", null)));

        assertReportError(thrown, HttpStatus.BAD_REQUEST, "invalid_report");
        verifyNoInteractions(reportRepository);
    }

    @Test
    void reportUser_withoutUsername_cannotReport() {
        org.mockito.Mockito.doThrow(new mk.ukim.finki.wp.recipeappbackend.exception.UsernameRequiredException())
                .when(usernameGuard).require(reporterId);

        assertThatThrownBy(() -> service.report(reporterId, userReport(targetId)))
                .isInstanceOf(mk.ukim.finki.wp.recipeappbackend.exception.UsernameRequiredException.class);
        verify(reportRepository, never()).saveAndFlush(any());
    }

    @Test
    void mine_returnsTheUserOnlyWhileTheReportIsOpen() {
        when(reportRepository.existsByReporterIdAndReportedUserIdAndState(reporterId, targetId, ContentReport.OPEN))
                .thenReturn(true);

        assertThat(service.mine(reporterId, null, null, targetId, null).userIds()).containsExactly(targetId);
        assertThat(service.mine(reporterId, null, null, UUID.randomUUID(), null).userIds()).isEmpty();
        assertThat(service.mine(reporterId, null, null, null, null).userIds()).isEmpty();
    }
}
