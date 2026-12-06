package mk.ukim.finki.wp.recipeappbackend.notification;

import mk.ukim.finki.wp.recipeappbackend.repository.NotificationRepository;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.scheduling.annotation.Scheduled;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The job's shape; that the delete keeps rows newer than 90 days is checked in NotificationQueryDbTest. */
class NotificationRetentionJobTest {

    private final NotificationRepository notifications = mock(NotificationRepository.class);
    private final NotificationRetentionJob job = new NotificationRetentionJob(notifications);

    @Test
    void run_deletesRowsOlderThan90Days() {
        when(notifications.deleteOlderThan90Days()).thenReturn(4);

        job.run();

        verify(notifications).deleteOlderThan90Days();
    }

    @Test
    void run_swallowsADatabaseFailureSoTheSchedulerKeepsRunning() {
        when(notifications.deleteOlderThan90Days())
                .thenThrow(new DataAccessResourceFailureException("database is down"));

        assertThatCode(job::run).doesNotThrowAnyException();
    }

    @Test
    void run_isScheduledDailyStartingTwoMinutesAfterStart() throws Exception {
        Scheduled scheduled = NotificationRetentionJob.class.getMethod("run").getAnnotation(Scheduled.class);

        assertThat(scheduled.initialDelay()).isEqualTo(120_000);
        assertThat(scheduled.fixedDelay()).isEqualTo(86_400_000);
    }

    @Test
    void deleteQuery_cutsAt90Days() throws Exception {
        String sql = NotificationRepository.class.getMethod("deleteOlderThan90Days")
                .getAnnotation(org.springframework.data.jpa.repository.Query.class).value();

        assertThat(sql).isEqualTo("DELETE FROM notifications WHERE created_at < now() - interval '90 days'");
    }
}
