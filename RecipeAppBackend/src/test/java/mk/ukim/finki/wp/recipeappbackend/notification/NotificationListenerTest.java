package mk.ukim.finki.wp.recipeappbackend.notification;

import mk.ukim.finki.wp.recipeappbackend.model.entities.NotificationType;
import mk.ukim.finki.wp.recipeappbackend.repository.BlockRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class NotificationListenerTest {

    private final UUID recipient = UUID.randomUUID();
    private final UUID actor = UUID.randomUUID();
    private final UUID postId = UUID.randomUUID();
    private final UUID recipeId = UUID.randomUUID();
    private final UUID commentId = UUID.randomUUID();

    private NotificationWriter writer;
    private BlockRepository blockRepository;
    private NotificationListener listener;

    @BeforeEach
    void setUp() {
        writer = mock(NotificationWriter.class);
        blockRepository = mock(BlockRepository.class);
        PlatformTransactionManager tm = mock(PlatformTransactionManager.class);
        when(tm.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        listener = new NotificationListener(writer, blockRepository, tm);
    }

    @Test
    void routesGroupedTypes() {
        listener.onNotification(new NotificationEvent(recipient, NotificationType.POST_LIKE, actor, postId, null, null));
        listener.onNotification(new NotificationEvent(recipient, NotificationType.RECIPE_LIKE, actor, null, recipeId, null));
        listener.onNotification(new NotificationEvent(recipient, NotificationType.RECIPE_RATING, actor, null, recipeId, null));
        listener.onNotification(new NotificationEvent(recipient, NotificationType.COMMENT_LIKE, actor, null, null, commentId));

        verify(writer).grouped(recipient, NotificationType.POST_LIKE, actor, postId);
        verify(writer).grouped(recipient, NotificationType.RECIPE_LIKE, actor, recipeId);
        verify(writer).grouped(recipient, NotificationType.RECIPE_RATING, actor, recipeId);
        verify(writer).grouped(recipient, NotificationType.COMMENT_LIKE, actor, commentId);
    }

    @Test
    void routesSingleTypes() {
        listener.onNotification(new NotificationEvent(recipient, NotificationType.FOLLOW, actor, null, null, null));
        listener.onNotification(new NotificationEvent(recipient, NotificationType.POST_COMMENT, actor, postId, null, commentId));
        listener.onNotification(new NotificationEvent(recipient, NotificationType.RECIPE_COMMENT, actor, null, recipeId, commentId));

        verify(writer).single(recipient, NotificationType.FOLLOW, actor, null, null, null);
        verify(writer).single(recipient, NotificationType.POST_COMMENT, actor, postId, null, commentId);
        verify(writer).single(recipient, NotificationType.RECIPE_COMMENT, actor, null, recipeId, commentId);
    }

    @Test
    void skipsWhenBlocked() {
        when(blockRepository.existsBetween(recipient, actor)).thenReturn(true);

        listener.onNotification(new NotificationEvent(recipient, NotificationType.FOLLOW, actor, null, null, null));
        listener.onNotification(new NotificationEvent(recipient, NotificationType.POST_LIKE, actor, postId, null, null));

        verifyNoInteractions(writer);
    }

    @Test
    void skipsSelfAndNobody() {
        listener.onNotification(new NotificationEvent(actor, NotificationType.FOLLOW, actor, null, null, null));
        listener.onNotification(new NotificationEvent(null, NotificationType.RECIPE_LIKE, actor, null, recipeId, null));

        verifyNoInteractions(writer);
    }

    @Test
    void writerFailureIsSwallowed() {
        doThrow(new IllegalStateException("db down")).when(writer)
                .single(any(), any(), any(), any(), any(), any());
        doThrow(new IllegalStateException("db down")).when(writer).grouped(any(), any(), any(), any());

        assertThatCode(() -> {
            listener.onNotification(new NotificationEvent(recipient, NotificationType.FOLLOW, actor, null, null, null));
            listener.onNotification(new NotificationEvent(recipient, NotificationType.POST_LIKE, actor, postId, null, null));
        }).doesNotThrowAnyException();
    }

    @Test
    void blockLookupFailureIsSwallowed() {
        when(blockRepository.existsBetween(recipient, actor)).thenThrow(new IllegalStateException("db down"));

        assertThatCode(() -> listener.onNotification(
                new NotificationEvent(recipient, NotificationType.FOLLOW, actor, null, null, null)))
                .doesNotThrowAnyException();
        verifyNoInteractions(writer);
    }
}
