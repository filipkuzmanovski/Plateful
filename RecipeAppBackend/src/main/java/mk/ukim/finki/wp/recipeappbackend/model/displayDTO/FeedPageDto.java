package mk.ukim.finki.wp.recipeappbackend.model.displayDTO;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * One page of the feed. {@code nextCursor} is null on the last page. {@code session} is the server time this
 * page was built against; the client sends it back with every later page of the visit.
 */
public record FeedPageDto(List<PostDto> items, String nextCursor, OffsetDateTime session) {
}
