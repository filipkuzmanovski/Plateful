package mk.ukim.finki.wp.recipeappbackend.storage;

import mk.ukim.finki.wp.recipeappbackend.service.PostFilesDeletedEvent;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.List;

/** Removes a deleted post's clip and poster once the deleting transaction has committed, off the request thread. */
@Component
public class PostFilesListener {

    private final PostFileDeleter deleter;

    public PostFilesListener(PostFileDeleter deleter) {
        this.deleter = deleter;
    }

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onPostFilesDeleted(PostFilesDeletedEvent event) {
        deleter.delete("recipe-videos", List.of(event.videoPath(), event.posterPath()));
    }
}
