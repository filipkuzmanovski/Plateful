package mk.ukim.finki.wp.recipeappbackend.model.projection;

import java.util.UUID;

/**
 * One row of the feed keyset query: the post id, its watched group (0 unwatched, 1 watched) and its
 * created_at as epoch microseconds, which survives the trip into a cursor without any rounding.
 */
public interface FeedRow {

    UUID getId();

    Integer getGrp();

    Long getCreated();
}
