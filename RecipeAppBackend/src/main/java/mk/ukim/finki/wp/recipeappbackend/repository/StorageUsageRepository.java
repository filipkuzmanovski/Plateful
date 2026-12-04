package mk.ukim.finki.wp.recipeappbackend.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Reads the Supabase storage total directly: storage.objects has no entity. */
@Repository
public class StorageUsageRepository {

    private final JdbcTemplate jdbc;

    public StorageUsageRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Bytes held by every stored object. A row with no size yet (an upload in progress) counts as 0. */
    public long totalBytes() {
        Long total = jdbc.queryForObject(
                "SELECT COALESCE(SUM((metadata->>'size')::bigint), 0) FROM storage.objects", Long.class);
        return total == null ? 0 : total;
    }

    /** True when the bucket holds an object with exactly this name (path). */
    public boolean objectExists(String bucket, String name) {
        Boolean exists = jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM storage.objects WHERE bucket_id = ? AND name = ?)",
                Boolean.class, bucket, name);
        return Boolean.TRUE.equals(exists);
    }
}
