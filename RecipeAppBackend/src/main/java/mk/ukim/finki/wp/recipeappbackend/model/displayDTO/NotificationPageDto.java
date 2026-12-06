package mk.ukim.finki.wp.recipeappbackend.model.displayDTO;

import java.util.List;

/** One page of notifications, newest first; {@code hasMore} is true when there is a next page. */
public record NotificationPageDto(List<NotificationDto> items, boolean hasMore) {
}
