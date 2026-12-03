package mk.ukim.finki.wp.recipeappbackend.service;

import mk.ukim.finki.wp.recipeappbackend.exception.PostException;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.FeedPageDto;
import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.PostDto;
import mk.ukim.finki.wp.recipeappbackend.model.entities.Post;
import mk.ukim.finki.wp.recipeappbackend.model.projection.FeedRow;
import mk.ukim.finki.wp.recipeappbackend.repository.BlockRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.PostRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The paging mechanics of the feed: lookahead row, cursor, order restoration and the viewer and session
 * handed to the query. The ordering and the watched rule live in the SQL and are pinned by PostRepositoryDbTest.
 */
@SuppressWarnings("unchecked")
class FeedServiceTest {

    private static final UUID VIEWER = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final OffsetDateTime SESSION = OffsetDateTime.of(2026, 11, 8, 12, 0, 0, 0, ZoneOffset.UTC);

    private record Row(UUID id, int grp, long created) implements FeedRow {
        public UUID getId() {
            return id;
        }

        public Integer getGrp() {
            return grp;
        }

        public Long getCreated() {
            return created;
        }
    }

    private static final UUID ADMIN = UUID.fromString("22222222-2222-2222-2222-222222222222");

    private PostRepository posts;
    private PostService postService;
    private Blocks blocks;
    private FeedService service;

    @BeforeEach
    void setUp() {
        posts = mock(PostRepository.class);
        postService = mock(PostService.class);
        RecipeVisibility recipeVisibility = mock(RecipeVisibility.class);
        when(recipeVisibility.isAdmin(ADMIN)).thenReturn(true);
        blocks = new Blocks(mock(BlockRepository.class), recipeVisibility);
        service = new FeedService(posts, postService, blocks);
        when(postService.toDtos(any(), any())).thenAnswer(inv -> ((List<Post>) inv.getArgument(0)).stream()
                .map(p -> dto(p.getId())).toList());
        // the batch load returns posts in a different order than asked: the service must restore it
        when(posts.findWithAuthorByIdIn(any())).thenAnswer(inv -> ((Collection<UUID>) inv.getArgument(0)).stream()
                .map(FeedServiceTest::live).toList().reversed());
    }

    private static Post live(UUID id) {
        return Post.builder().id(id).build();
    }

    private static PostDto dto(UUID id) {
        return new PostDto(id, null, "v", "p", 5, VIEWER, "ab", null, SESSION, 0, 0, false, false, null, null, false, false, false);
    }

    private static long micros(int minutesAgo) {
        return ChronoUnit.MICROS.between(Instant.EPOCH, SESSION.minusMinutes(minutesAgo).toInstant());
    }

    private static List<FeedRow> rows(int count, int grp) {
        List<FeedRow> rows = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            rows.add(new Row(new UUID(0, i + 1), grp, micros(i)));
        }
        return rows;
    }

    private void queryReturns(List<FeedRow> rows) {
        when(posts.feedPage(any(), any(), any(), any(), anyBoolean(), anyInt(), any(), any(), anyInt())).thenReturn(rows);
    }

    @Test
    void following_passesTheRawViewerAsFollowingOf_adminIncluded() {
        queryReturns(rows(1, 0));

        service.page(VIEWER, SESSION, null, true);
        service.page(ADMIN, SESSION, null, true);

        // blockViewer stays null for the admin; followingOf is the raw id
        verify(posts).feedPage(eq(VIEWER), eq(VIEWER), eq(VIEWER), eq(SESSION), eq(false), eq(0), any(), any(), eq(11));
        verify(posts).feedPage(eq(ADMIN), eq(ADMIN), isNull(), eq(SESSION), eq(false), eq(0), any(), any(), eq(11));
    }

    @Test
    void notFollowing_passesNullFollowingOf() {
        queryReturns(rows(1, 0));

        service.page(VIEWER, SESSION, null, false);

        verify(posts).feedPage(eq(VIEWER), isNull(), eq(VIEWER), eq(SESSION), eq(false), eq(0), any(), any(), eq(11));
    }

    @Test
    void signedOut_newestFirst() {
        queryReturns(rows(3, 0));

        FeedPageDto page = service.page(null, SESSION, null, false);

        assertThat(page.items()).extracting(PostDto::id)
                .containsExactly(new UUID(0, 1), new UUID(0, 2), new UUID(0, 3));
        assertThat(page.nextCursor()).isNull();
        ArgumentCaptor<UUID> viewer = ArgumentCaptor.forClass(UUID.class);
        verify(posts).feedPage(viewer.capture(), isNull(), isNull(), eq(SESSION), eq(false), eq(0), any(), any(), eq(11));
        assertThat(viewer.getValue()).isNotNull(); // a viewer with no views, never null in the SQL
        verify(postService).toDtos(any(), isNull());
    }

    @Test
    void signedIn_unwatchedBeforeWatched() {
        List<FeedRow> rows = new ArrayList<>(rows(2, 0));
        rows.add(new Row(new UUID(0, 9), 1, micros(10)));
        queryReturns(rows);

        FeedPageDto page = service.page(VIEWER, SESSION, null, false);

        assertThat(page.items()).extracting(PostDto::id)
                .containsExactly(new UUID(0, 1), new UUID(0, 2), new UUID(0, 9));
        verify(posts).feedPage(eq(VIEWER), isNull(), eq(VIEWER), eq(SESSION), eq(false), eq(0), any(), any(), eq(11));
        verify(postService).toDtos(any(), eq(VIEWER));
    }

    @Test
    void blockFilter_isTheViewer_butNoneForAnAdmin() {
        queryReturns(rows(1, 0));

        service.page(ADMIN, SESSION, null, false);

        // blocks never filter what an admin sees; the admin's own views still group the feed
        verify(posts).feedPage(eq(ADMIN), isNull(), isNull(), eq(SESSION), eq(false), eq(0), any(), any(), eq(11));
    }

    @Test
    void excludesPostsAfterSession() {
        queryReturns(List.of());

        FeedPageDto page = service.page(VIEWER, SESSION, null, false);

        assertThat(page.items()).isEmpty();
        assertThat(page.nextCursor()).isNull();
        verify(posts).feedPage(any(), any(), any(), eq(SESSION), anyBoolean(), anyInt(), any(), any(), anyInt());
        verify(posts, never()).findWithAuthorByIdIn(any());
    }

    @Test
    void excludesHidden_evenForAuthor() {
        queryReturns(rows(2, 0));
        // the second post was hidden between the id query and the load
        doReturn(List.of(live(new UUID(0, 1)),
                Post.builder().id(new UUID(0, 2)).hiddenAt(SESSION).build())).when(posts).findWithAuthorByIdIn(any());

        FeedPageDto page = service.page(VIEWER, SESSION, null, false);

        assertThat(page.items()).extracting(PostDto::id).containsExactly(new UUID(0, 1));
    }

    @Test
    void pagesOfTen_withNextCursorNullAtEnd() {
        queryReturns(rows(11, 0));

        FeedPageDto first = service.page(VIEWER, SESSION, null, false);

        assertThat(first.items()).hasSize(10);
        assertThat(first.nextCursor()).isNotNull();
        FeedCursor cursor = FeedCursor.decode(first.nextCursor());
        assertThat(cursor.id()).isEqualTo(new UUID(0, 10)); // the 10th row, not the lookahead
        assertThat(cursor.group()).isZero();
        assertThat(cursor.createdAt().toInstant()).isEqualTo(SESSION.minusMinutes(9).toInstant());

        queryReturns(rows(4, 1));
        FeedPageDto last = service.page(VIEWER, SESSION, first.nextCursor(), false);

        assertThat(last.items()).hasSize(4);
        assertThat(last.nextCursor()).isNull();
        verify(posts).feedPage(eq(VIEWER), isNull(), eq(VIEWER), eq(SESSION), eq(true), eq(0), eq(cursor.createdAt()), eq(cursor.id()), eq(11));
    }

    @Test
    void feed_viewDuringVisit_doesNotMoveOrRepeat() {
        // Page 1 ends at post 10 (group 0). The viewer then watches a post on page 1, which writes a view with
        // seen_at >= session. The SQL counts that as unwatched, so page 2 still asks for "group 0 after post 10"
        // with the same session and the cursor from page 1: nothing moves and nothing repeats.
        queryReturns(rows(11, 0));
        FeedPageDto first = service.page(VIEWER, SESSION, null, false);
        queryReturns(List.of(new Row(new UUID(0, 11), 0, micros(10))));

        FeedPageDto second = service.page(VIEWER, SESSION, first.nextCursor(), false);

        assertThat(second.items()).extracting(PostDto::id).containsExactly(new UUID(0, 11));
        FeedCursor used = FeedCursor.decode(first.nextCursor());
        verify(posts).feedPage(eq(VIEWER), isNull(), eq(VIEWER), eq(SESSION), eq(true), eq(used.group()), eq(used.createdAt()),
                eq(used.id()), eq(11));
    }

    @Test
    void feed_withoutSession_usesServerNowAndReturnsIt() {
        queryReturns(rows(1, 0));
        Instant now = Instant.parse("2026-11-08T12:00:00.123456789Z");
        FeedService clocked = new FeedService(posts, postService, blocks, java.time.Clock.fixed(now, ZoneOffset.UTC));

        FeedPageDto page = clocked.page(VIEWER, null, null, false);

        OffsetDateTime expected = OffsetDateTime.ofInstant(Instant.parse("2026-11-08T12:00:00.123456Z"), ZoneOffset.UTC);
        assertThat(page.session()).isEqualTo(expected);
        verify(posts).feedPage(eq(VIEWER), isNull(), eq(VIEWER), eq(expected), eq(false), eq(0), any(), any(), eq(11));
    }

    @Test
    void feed_withSession_echoesIt() {
        queryReturns(rows(1, 0));

        FeedPageDto page = service.page(VIEWER, SESSION, null, false);

        assertThat(page.session()).isEqualTo(SESSION);
    }

    @Test
    void badCursor_isInvalidPost_andNeverQueries() {
        assertThatThrownBy(() -> service.page(VIEWER, SESSION, "garbage!", false))
                .isInstanceOf(PostException.class).hasMessage("Bad cursor.", false);
        verify(posts, never()).feedPage(any(), any(), any(), any(), anyBoolean(), anyInt(), any(), any(), anyInt());
    }
}
