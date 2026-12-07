package mk.ukim.finki.wp.recipeappbackend.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;

/**
 * The storage_cleanup queue (V21, V23): files whose rows the database deleted, queued by triggers when an account,
 * a recipe or a recipe photo row is deleted. Plain SQL, as the queue has no entity. SQL text is fixed; values are
 * bound as parameters.
 */
@Repository
public class StorageCleanupRepository {

    /**
     * A queued file. {@code inUse} is true when something that stays still points at it (a recipe's or post's
     * clip or poster, a recipe photo row, someone's profile photo), or when the bucket is one the queue does not
     * know: such a file must be kept. A recipe edit deletes and re-inserts its photo rows, so the kept photos are
     * queued too and are only ever kept here.
     */
    public record QueuedFile(long id, String bucket, String path, boolean inUse) {
    }

    // The IN subqueries are uncorrelated, so each runs once per call however many rows are read.
    private static final String OLDEST = """
            SELECT q.id, q.bucket, q.path,
                   CASE q.bucket
                       WHEN 'recipe-videos' THEN
                               q.path IN (SELECT r.video_path FROM public.recipes r WHERE r.video_path IS NOT NULL)
                            OR q.path IN (SELECT r.video_poster_path FROM public.recipes r
                                           WHERE r.video_poster_path IS NOT NULL)
                            OR q.path IN (SELECT p.video_path FROM public.posts p)
                            OR q.path IN (SELECT p.video_poster_path FROM public.posts p)
                       WHEN 'recipe-photos' THEN
                               q.path IN (SELECT ph.path FROM public.recipe_photos ph)
                       WHEN 'avatars' THEN
                               q.path IN (SELECT u.avatar_path FROM public.users u WHERE u.avatar_path IS NOT NULL)
                       ELSE true
                   END AS in_use
              FROM public.storage_cleanup q
             ORDER BY q.id
             LIMIT ?
            """;

    private final JdbcTemplate jdbc;

    public StorageCleanupRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Up to {@code limit} queued files, oldest first. */
    public List<QueuedFile> oldest(int limit) {
        return jdbc.query(OLDEST, (rs, i) -> new QueuedFile(
                rs.getLong("id"), rs.getString("bucket"), rs.getString("path"), rs.getBoolean("in_use")), limit);
    }

    /** Deletes these queue rows; ids no longer there are ignored. */
    public void remove(Collection<Long> ids) {
        if (ids.isEmpty()) {
            return;
        }
        jdbc.update("DELETE FROM public.storage_cleanup WHERE id = ANY (CAST(? AS bigint[]))",
                (Object) ids.toArray(Long[]::new));
    }
}
