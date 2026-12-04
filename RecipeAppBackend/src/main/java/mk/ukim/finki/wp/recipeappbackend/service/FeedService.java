package mk.ukim.finki.wp.recipeappbackend.service;

import mk.ukim.finki.wp.recipeappbackend.model.displayDTO.FeedPageDto;
import mk.ukim.finki.wp.recipeappbackend.model.entities.Post;
import mk.ukim.finki.wp.recipeappbackend.model.projection.FeedRow;
import mk.ukim.finki.wp.recipeappbackend.repository.PostRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The feed (spec 4.4): live posts created up to {@code session}, unwatched before watched for a signed-in
 * viewer, newest first within each part, keyset paged ten at a time. A view counts as "watched" only when
 * it was recorded before {@code session}, so watching a post during the visit never moves or repeats rows.
 */
@Service
@Transactional(readOnly = true)
public class FeedService {

    static final int PAGE_SIZE = 10;

    private static final UUID NO_ONE = new UUID(0L, 0L);
    private static final OffsetDateTime EPOCH = Instant.EPOCH.atOffset(ZoneOffset.UTC);

    private final PostRepository postRepository;
    private final PostService postService;
    private final Blocks blocks;
    private final Clock clock;

    @Autowired
    public FeedService(PostRepository postRepository, PostService postService, Blocks blocks) {
        this(postRepository, postService, blocks, Clock.systemUTC());
    }

    FeedService(PostRepository postRepository, PostService postService, Blocks blocks, Clock clock) {
        this.postRepository = postRepository;
        this.postService = postService;
        this.blocks = blocks;
        this.clock = clock;
    }

    /**
     * {@code sessionOrNull} is absent on the first page: the session is then the server's now (microseconds, as
     * the database stores). Later pages echo back the value this method returned, so views recorded by the
     * server during the visit always fall at or after it, whatever the client clock says.
     * {@code following} keeps only posts by people the viewer follows (spec 4.6); it needs a signed-in viewer, which
     * the controller checks. The raw viewer id is used, so an admin who follows people gets a real Following feed.
     */
    public FeedPageDto page(UUID viewerId, OffsetDateTime sessionOrNull, String cursor, boolean following) {
        OffsetDateTime session = sessionOrNull != null ? sessionOrNull
                : OffsetDateTime.now(clock).truncatedTo(ChronoUnit.MICROS);
        FeedCursor from = cursor == null || cursor.isBlank() ? null : FeedCursor.decode(cursor);
        // Signed out: a viewer with no views, so every post is unwatched and the order is newest first.
        UUID queryViewer = viewerId == null ? UUID.randomUUID() : viewerId;
        // Posts by anyone in a block with the viewer are left out in the query, so pages stay full (spec 4.5).
        // Signed out and admins: null, no filter.
        List<FeedRow> rows = postRepository.feedPage(queryViewer, following ? viewerId : null, blocks.viewerForQueries(viewerId), session,
                from != null,
                from == null ? 0 : from.group(),
                from == null ? EPOCH : from.createdAt(),
                from == null ? NO_ONE : from.id(),
                PAGE_SIZE + 1);

        boolean more = rows.size() > PAGE_SIZE;
        List<FeedRow> pageRows = more ? rows.subList(0, PAGE_SIZE) : rows;
        String next = null;
        if (more) {
            FeedRow last = pageRows.get(PAGE_SIZE - 1);
            next = new FeedCursor(last.getGrp(),
                    Instant.EPOCH.plus(last.getCreated(), ChronoUnit.MICROS).atOffset(ZoneOffset.UTC),
                    last.getId()).encode();
        }

        List<UUID> ids = pageRows.stream().map(FeedRow::getId).toList();
        Map<UUID, Post> byId = ids.isEmpty() ? Map.of()
                : postRepository.findWithAuthorByIdIn(ids).stream()
                        .collect(Collectors.toMap(Post::getId, Function.identity()));
        // Restore the query order. A post hidden or deleted since the query ran is simply dropped.
        List<Post> ordered = ids.stream().map(byId::get)
                .filter(p -> p != null && p.isLive())
                .toList();
        return new FeedPageDto(postService.toDtos(ordered, viewerId), next, session);
    }
}
