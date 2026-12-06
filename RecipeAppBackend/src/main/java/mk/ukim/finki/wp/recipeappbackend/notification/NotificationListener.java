package mk.ukim.finki.wp.recipeappbackend.notification;

import mk.ukim.finki.wp.recipeappbackend.model.entities.NotificationType;
import mk.ukim.finki.wp.recipeappbackend.repository.BlockRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.UUID;

/**
 * Writes the notification once the action's transaction has committed, in a transaction of its own
 * (REQUIRES_NEW, which an after-commit listener needs to write anything). It never throws: a failure only
 * costs the notification, never the like, comment or follow that already succeeded. The transaction is a
 * {@link TransactionTemplate} rather than an annotation so that a failing write, or a commit that finds the
 * transaction marked rollback-only, is caught here instead of surfacing from the proxy to the request.
 * <p>
 * An event is dropped when the two people are in a block, in either direction. This reads the block table
 * itself, so an admin gets no exemption: notifications are not content moderation.
 */
@Component
public class NotificationListener {

    private static final Logger log = LoggerFactory.getLogger(NotificationListener.class);

    private final NotificationWriter writer;
    private final BlockRepository blockRepository;
    private final TransactionTemplate transaction;

    public NotificationListener(NotificationWriter writer, BlockRepository blockRepository,
                                PlatformTransactionManager transactionManager) {
        this.writer = writer;
        this.blockRepository = blockRepository;
        this.transaction = new TransactionTemplate(transactionManager);
        this.transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onNotification(NotificationEvent event) {
        try {
            if (event.recipientId() == null || event.recipientId().equals(event.actorId())) {
                return;
            }
            transaction.executeWithoutResult(status -> write(event));
        } catch (Exception e) {
            // ids and type only: no names, no text
            log.warn("Could not write the {} notification (recipient {}, actor {}, post {}, recipe {}, comment {})",
                    event.type(), event.recipientId(), event.actorId(), event.postId(), event.recipeId(),
                    event.commentId(), e);
        }
    }

    private void write(NotificationEvent event) {
        if (blockRepository.existsBetween(event.recipientId(), event.actorId())) {
            return;
        }
        NotificationType type = event.type();
        if (type.grouped()) {
            writer.grouped(event.recipientId(), type, event.actorId(), targetOf(event));
        } else {
            writer.single(event.recipientId(), type, event.actorId(),
                    event.postId(), event.recipeId(), event.commentId());
        }
    }

    /** The post, recipe or comment the grouped row is about. */
    private static UUID targetOf(NotificationEvent event) {
        return switch (event.type()) {
            case POST_LIKE -> event.postId();
            case RECIPE_LIKE, RECIPE_RATING -> event.recipeId();
            case COMMENT_LIKE -> event.commentId();
            default -> throw new IllegalArgumentException(event.type() + " is not grouped");
        };
    }
}
