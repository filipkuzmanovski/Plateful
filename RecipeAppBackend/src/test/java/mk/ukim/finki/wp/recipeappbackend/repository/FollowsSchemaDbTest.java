package mk.ukim.finki.wp.recipeappbackend.repository;

import mk.ukim.finki.wp.recipeappbackend.model.entities.BlockId;
import mk.ukim.finki.wp.recipeappbackend.model.entities.FollowId;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase.Replace.NONE;

/**
 * Checks the V17 schema (follows, blocks, usernames, profile reports) against the real Postgres. It fails
 * until the backend has been restarted so Flyway applies V17 (Flyway is disabled here on purpose). Every
 * write stays in the rolled-back test transaction. A constraint violation aborts the Postgres transaction,
 * so each test that expects one makes it its last statement.
 */
@Tag("db")
@EnabledIfEnvironmentVariable(named = "SUPABASE_DB_PASSWORD", matches = ".+")
@DataJpaTest
@AutoConfigureTestDatabase(replace = NONE)
@TestPropertySource(properties = "spring.flyway.enabled=false")
class FollowsSchemaDbTest {

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private FollowRepository follows;
    @Autowired
    private BlockRepository blocks;

    // users.id references auth.users(id), so a throwaway user needs a row in both.
    private UUID newUser(String username) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO auth.users (id) VALUES (?)", id);
        jdbc.update("INSERT INTO users (id, first_name, last_name, email, username) VALUES (?, 'Fix', 'Ture', ?, ?)",
                id, "fixture-" + id + "@example.test", username);
        return id;
    }

    private String unique() {
        return "u" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    }

    private int insertProfileReport(UUID reporter, UUID reported, String state) {
        return jdbc.update("INSERT INTO content_reports (reporter_id, reported_user_id, reason, state) "
                + "VALUES (?, ?, 'spam', ?)", reporter, reported, state);
    }

    @Test
    void selfFollow_rejected() {
        UUID a = newUser(unique());
        assertThatThrownBy(() -> jdbc.update("INSERT INTO follows (follower_id, followee_id) VALUES (?, ?)", a, a))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void selfBlock_rejected() {
        UUID a = newUser(unique());
        assertThatThrownBy(() -> jdbc.update("INSERT INTO blocks (blocker_id, blocked_id) VALUES (?, ?)", a, a))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void username_unique() {
        String name = unique();
        newUser(name);
        assertThatThrownBy(() -> newUser(name)).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void username_formatCheck() {
        assertThatThrownBy(() -> newUser("Ana" + unique().substring(0, 5)))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void profileReport_oneOpenPerReporter() {
        UUID reporter = newUser(unique());
        UUID reported = newUser(unique());
        assertThat(insertProfileReport(reporter, reported, "open")).isEqualTo(1);
        // Closing the first one lets the same reporter report again.
        jdbc.update("UPDATE content_reports SET state = 'actioned' WHERE reporter_id = ? AND reported_user_id = ?",
                reporter, reported);
        assertThat(insertProfileReport(reporter, reported, "open")).isEqualTo(1);
        assertThatThrownBy(() -> insertProfileReport(reporter, reported, "open"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void report_exactlyOneTarget() {
        UUID reporter = newUser(unique());
        UUID reported = newUser(unique());
        UUID postId = UUID.randomUUID();
        jdbc.update("INSERT INTO posts (id, user_id, video_path, video_poster_path, video_duration_seconds) "
                + "VALUES (?, ?, 'v.mp4', 'p.jpg', 10)", postId, reported);
        assertThatThrownBy(() -> jdbc.update("INSERT INTO content_reports (reporter_id, post_id, reported_user_id, "
                + "reason) VALUES (?, ?, ?, 'spam')", reporter, postId, reported))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void repositories_countAndDelete() {
        UUID a = newUser(unique());
        UUID b = newUser(unique());
        UUID c = newUser(unique());
        jdbc.update("INSERT INTO follows (follower_id, followee_id) VALUES (?, ?), (?, ?), (?, ?)", a, b, b, a, c, b);
        jdbc.update("INSERT INTO blocks (blocker_id, blocked_id) VALUES (?, ?)", a, b);

        assertThat(follows.countByIdFolloweeId(b)).isEqualTo(2);
        assertThat(follows.countByIdFollowerId(b)).isEqualTo(1);
        assertThat(follows.existsById(new FollowId(a, b))).isTrue();
        assertThat(blocks.existsById(new BlockId(a, b))).isTrue();
        assertThat(blocks.existsBetween(a, b)).isTrue();
        assertThat(blocks.existsBetween(b, a)).isTrue();
        assertThat(blocks.existsBetween(a, c)).isFalse();

        assertThat(follows.deleteBetween(a, b)).isEqualTo(2);
        assertThat(follows.existsById(new FollowId(a, b))).isFalse();
        assertThat(follows.existsById(new FollowId(b, a))).isFalse();
        assertThat(follows.existsById(new FollowId(c, b))).isTrue();
    }
}
