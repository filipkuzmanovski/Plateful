package mk.ukim.finki.wp.recipeappbackend.model.displayDTO;

import java.util.List;

/** One page of the feed. {@code nextCursor} is null on the last page. */
public record FeedPageDto(List<PostDto> items, String nextCursor) {
}
