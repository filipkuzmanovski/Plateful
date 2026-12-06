package mk.ukim.finki.wp.recipeappbackend.notification;

import mk.ukim.finki.wp.recipeappbackend.repository.NotificationRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Deletes notifications older than 90 days, once a day (first run two minutes after start). Any failure is logged
 * and swallowed so it can never stop the scheduler thread; the next run tries again.
 */
@Component
public class NotificationRetentionJob {

    private static final Logger log = LoggerFactory.getLogger(NotificationRetentionJob.class);

    private final NotificationRepository notifications;

    public NotificationRetentionJob(NotificationRepository notifications) {
        this.notifications = notifications;
    }

    @Scheduled(initialDelay = 120_000, fixedDelay = 86_400_000)
    public void run() {
        try {
            int deleted = notifications.deleteOlderThan90Days();
            log.info("Notification retention deleted {} notifications older than 90 days", deleted);
        } catch (RuntimeException e) {
            // the exception's message may carry SQL: only its type is logged
            log.warn("Notification retention failed, will retry at the next run: {}", e.getClass().getSimpleName());
        }
    }
}
