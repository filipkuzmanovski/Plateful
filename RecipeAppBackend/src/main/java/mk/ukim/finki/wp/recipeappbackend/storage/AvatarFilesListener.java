package mk.ukim.finki.wp.recipeappbackend.storage;

import mk.ukim.finki.wp.recipeappbackend.service.AvatarFileDeletedEvent;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.List;

/** Removes a replaced or cleared avatar once the transaction has committed, off the request thread. */
@Component
public class AvatarFilesListener {

    private final PostFileDeleter deleter;

    public AvatarFilesListener(PostFileDeleter deleter) {
        this.deleter = deleter;
    }

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onAvatarFileDeleted(AvatarFileDeletedEvent event) {
        deleter.delete("avatars", List.of(event.path()));
    }
}
