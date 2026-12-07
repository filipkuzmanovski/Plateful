package mk.ukim.finki.wp.recipeappbackend.storage;

import mk.ukim.finki.wp.recipeappbackend.repository.StorageCleanupRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.StorageCleanupRepository.QueuedFile;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Deletes the files of deleted accounts and deleted recipes from Supabase Storage. Accounts are deleted in Supabase,
 * and the database queues the profile photo and the posts' clips and posters (V21), and the clip, poster and photos
 * of every deleted recipe (V23), in storage_cleanup as it removes the rows; this job, every five minutes, deletes up
 * to {@value #BATCH} queued files bucket by bucket and then their queue rows.
 * <p>
 * A file that a recipe, recipe photo, post or profile still uses is kept and its row dropped. A bucket whose delete
 * fails (no service-role key, storage down) keeps its rows for the next run; the deleter has already logged the
 * paths. Any other failure is logged and swallowed so it can never stop the scheduler thread. Nothing here can affect
 * the account deletion, which committed long before.
 */
@Component
public class StorageCleanupJob {

    static final int BATCH = 100;

    private static final Logger log = LoggerFactory.getLogger(StorageCleanupJob.class);

    private final StorageCleanupRepository queue;
    private final PostFileDeleter deleter;

    public StorageCleanupJob(StorageCleanupRepository queue, PostFileDeleter deleter) {
        this.queue = queue;
        this.deleter = deleter;
    }

    @Scheduled(initialDelay = 60_000, fixedDelay = 300_000)
    public void run() {
        try {
            List<QueuedFile> batch = queue.oldest(BATCH);
            if (batch.isEmpty()) {
                return;
            }
            List<Long> done = new ArrayList<>();
            Map<String, List<QueuedFile>> byBucket = new LinkedHashMap<>();
            int kept = 0;
            for (QueuedFile file : batch) {
                if (file.inUse()) {
                    done.add(file.id());
                    kept++;
                } else {
                    byBucket.computeIfAbsent(file.bucket(), b -> new ArrayList<>()).add(file);
                }
            }
            int deleted = 0;
            int left = 0;
            for (Map.Entry<String, List<QueuedFile>> bucket : byBucket.entrySet()) {
                List<QueuedFile> files = bucket.getValue();
                List<String> paths = files.stream().map(QueuedFile::path).distinct().toList();
                if (deleter.delete(bucket.getKey(), paths)) {
                    files.forEach(f -> done.add(f.id()));
                    deleted += paths.size();
                } else {
                    left += files.size();
                }
            }
            if (!done.isEmpty()) {
                queue.remove(done);
            }
            log.info("Storage cleanup deleted {} files, kept {} still in use, left {} for the next run",
                    deleted, kept, left);
        } catch (RuntimeException e) {
            // the exception's message may carry SQL or a response body: only its type is logged
            log.warn("Storage cleanup failed, will retry at the next run: {}", e.getClass().getSimpleName());
        }
    }
}
