package mk.ukim.finki.wp.recipeappbackend.storage;

import mk.ukim.finki.wp.recipeappbackend.repository.StorageCleanupRepository;
import mk.ukim.finki.wp.recipeappbackend.repository.StorageCleanupRepository.QueuedFile;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataAccessResourceFailureException;

import java.util.Collection;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class StorageCleanupJobTest {

    private final StorageCleanupRepository queue = mock(StorageCleanupRepository.class);
    private final PostFileDeleter deleter = mock(PostFileDeleter.class);
    private final StorageCleanupJob job = new StorageCleanupJob(queue, deleter);

    private static QueuedFile file(long id, String bucket, String path) {
        return new QueuedFile(id, bucket, path, false);
    }

    private static QueuedFile inUse(long id, String bucket, String path) {
        return new QueuedFile(id, bucket, path, true);
    }

    @SuppressWarnings("unchecked")
    private Collection<Long> removedIds() {
        ArgumentCaptor<Collection<Long>> ids = ArgumentCaptor.forClass(Collection.class);
        verify(queue).remove(ids.capture());
        return ids.getValue();
    }

    @Test
    void run_deletesTheQueuedFilesBucketByBucket_andThenTheirQueueRows() {
        when(queue.oldest(StorageCleanupJob.BATCH)).thenReturn(List.of(
                file(1, "avatars", "u/photo.webp"),
                file(2, "recipe-videos", "u/clip.mp4"),
                file(3, "recipe-videos", "u/poster.jpg")));
        when(deleter.delete(anyString(), anyList())).thenReturn(true);

        job.run();

        verify(deleter).delete("avatars", List.of("u/photo.webp"));
        verify(deleter).delete("recipe-videos", List.of("u/clip.mp4", "u/poster.jpg"));
        assertThat(removedIds()).containsExactlyInAnyOrder(1L, 2L, 3L);
    }

    @Test
    void run_keepsAFileThatIsStillInUse_butDropsItsQueueRow() {
        when(queue.oldest(StorageCleanupJob.BATCH)).thenReturn(List.of(
                inUse(1, "recipe-videos", "u/recipe-clip.mp4"),
                file(2, "recipe-videos", "u/post-clip.mp4")));
        when(deleter.delete(anyString(), anyList())).thenReturn(true);

        job.run();

        verify(deleter).delete("recipe-videos", List.of("u/post-clip.mp4"));
        assertThat(removedIds()).containsExactlyInAnyOrder(1L, 2L);
    }

    @Test
    void run_whenEveryQueuedFileIsStillInUse_deletesNothingFromStorage() {
        when(queue.oldest(StorageCleanupJob.BATCH)).thenReturn(List.of(inUse(7, "avatars", "u/photo.webp")));

        job.run();

        verifyNoInteractions(deleter);
        assertThat(removedIds()).containsExactly(7L);
    }

    @Test
    void run_whenOneBucketFails_keepsThatBucketsRowsForTheNextRun() {
        when(queue.oldest(StorageCleanupJob.BATCH)).thenReturn(List.of(
                file(1, "avatars", "u/photo.webp"),
                file(2, "recipe-videos", "u/clip.mp4")));
        when(deleter.delete(eq("avatars"), anyList())).thenReturn(false);
        when(deleter.delete(eq("recipe-videos"), anyList())).thenReturn(true);

        job.run();

        assertThat(removedIds()).containsExactly(2L);
    }

    @Test
    void run_whenEveryDeleteFails_removesNoQueueRow() {
        when(queue.oldest(StorageCleanupJob.BATCH)).thenReturn(List.of(file(1, "avatars", "u/photo.webp")));
        when(deleter.delete(anyString(), anyList())).thenReturn(false);

        job.run();

        verify(queue, never()).remove(any());
    }

    @Test
    void run_sendsAPathQueuedTwiceOnlyOnce_andRemovesBothRows() {
        when(queue.oldest(StorageCleanupJob.BATCH)).thenReturn(List.of(
                file(1, "avatars", "u/photo.webp"),
                file(2, "avatars", "u/photo.webp")));
        when(deleter.delete(anyString(), anyList())).thenReturn(true);

        job.run();

        verify(deleter).delete("avatars", List.of("u/photo.webp"));
        assertThat(removedIds()).containsExactlyInAnyOrder(1L, 2L);
    }

    @Test
    void run_withAnEmptyQueue_doesNothing() {
        when(queue.oldest(StorageCleanupJob.BATCH)).thenReturn(List.of());

        job.run();

        verifyNoInteractions(deleter);
        verify(queue, never()).remove(any());
    }

    @Test
    void run_swallowsADatabaseFailureSoTheSchedulerKeepsRunning() {
        when(queue.oldest(StorageCleanupJob.BATCH))
                .thenThrow(new DataAccessResourceFailureException("database is down"));

        assertThatCode(job::run).doesNotThrowAnyException();
        verifyNoInteractions(deleter);
    }

    @Test
    void run_swallowsAFailureToRemoveTheQueueRows() {
        when(queue.oldest(StorageCleanupJob.BATCH)).thenReturn(List.of(file(1, "avatars", "u/photo.webp")));
        when(deleter.delete(anyString(), anyList())).thenReturn(true);
        doThrow(new DataAccessResourceFailureException("database is down"))
                .when(queue).remove(any());

        assertThatCode(job::run).doesNotThrowAnyException();
    }
}
