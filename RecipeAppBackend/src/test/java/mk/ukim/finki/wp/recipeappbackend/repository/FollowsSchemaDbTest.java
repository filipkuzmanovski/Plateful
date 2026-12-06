package mk.ukim.finki.wp.recipeappbackend.repository;

import mk.ukim.finki.wp.recipeappbackend.model.entities.BlockId;
import mk.ukim.finki.wp.recipeappbackend.model.entities.FollowId;
import mk.ukim.finki.wp.recipeappbackend.model.entities.User;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

import java.time.OffsetDateTime;
import java.util.List;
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
        assertThatThrownBy(() -> newUser("Ana!" + unique().substring(0, 5)))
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

    private void followAt(UUID follower, UUID followee, String createdAt) {
        jdbc.update("INSERT INTO follows (follower_id, followee_id, created_at) VALUES (?, ?, ?::timestamptz)",
                follower, followee, createdAt);
    }

    private static List<UUID> ids(org.springframework.data.domain.Page<User> page) {
        return page.getContent().stream().map(User::getId).toList();
    }

    @Test
    void findFollowersAndFollowing_newestFirstAndPaged() {
        UUID me = newUser(unique());
        UUID old = newUser(unique());
        UUID mid = newUser(unique());
        UUID recent = newUser(unique());
        followAt(old, me, "2026-01-01T00:00:00Z");
        followAt(recent, me, "2026-03-01T00:00:00Z");
        followAt(mid, me, "2026-02-01T00:00:00Z");
        followAt(me, old, "2026-01-05T00:00:00Z");
        followAt(me, recent, "2026-03-05T00:00:00Z");

        assertThat(ids(follows.findFollowers(me, PageRequest.of(0, 20)))).containsExactly(recent, mid, old);
        assertThat(follows.findFollowers(me, PageRequest.of(0, 20)).getTotalElements()).isEqualTo(3);
        assertThat(ids(follows.findFollowers(me, PageRequest.of(1, 2)))).containsExactly(old);
        assertThat(ids(follows.findFollowing(me, PageRequest.of(0, 20)))).containsExactly(recent, old);
        assertThat(follows.findFollowing(me, PageRequest.of(0, 20)).getTotalElements()).isEqualTo(2);
    }

    @Test
    void findBlockedBy_newestFirstAndOnlyMyBlocks() {
        UUID me = newUser(unique());
        UUID first = newUser(unique());
        UUID second = newUser(unique());
        UUID blocksMe = newUser(unique());
        jdbc.update("INSERT INTO blocks (blocker_id, blocked_id, created_at) VALUES (?, ?, ?::timestamptz)",
                me, first, "2026-01-01T00:00:00Z");
        jdbc.update("INSERT INTO blocks (blocker_id, blocked_id, created_at) VALUES (?, ?, ?::timestamptz)",
                me, second, "2026-02-01T00:00:00Z");
        jdbc.update("INSERT INTO blocks (blocker_id, blocked_id) VALUES (?, ?)", blocksMe, me);

        assertThat(ids(blocks.findBlockedBy(me, PageRequest.of(0, 20)))).containsExactly(second, first);
        assertThat(blocks.findBlockedBy(me, PageRequest.of(0, 20)).getTotalElements()).isEqualTo(2);
    }

    @Test
    void countByFollowerAndCreatedAtAfter_countsOnlyTheRecentWindow() {
        UUID me = newUser(unique());
        UUID a = newUser(unique());
        UUID b = newUser(unique());
        UUID c = newUser(unique());
        followAt(me, a, "2020-01-01T00:00:00Z");
        jdbc.update("INSERT INTO follows (follower_id, followee_id) VALUES (?, ?), (?, ?)", me, b, me, c);

        assertThat(follows.countByIdFollowerIdAndCreatedAtAfter(me, OffsetDateTime.now().minusDays(1))).isEqualTo(2);
        assertThat(follows.countByIdFollowerIdAndCreatedAtAfter(me, OffsetDateTime.now().minusYears(20))).isEqualTo(3);
        assertThat(follows.countByIdFollowerIdAndCreatedAtAfter(a, OffsetDateTime.now().minusDays(1))).isZero();
    }

    @Test
    void findFolloweeIds_onlyTheAskedAuthorsThatThisFollowerFollows() {
        UUID me = newUser(unique());
        UUID followed = newUser(unique());
        UUID followedNotAsked = newUser(unique());
        UUID notFollowed = newUser(unique());
        UUID followsMe = newUser(unique());
        jdbc.update("INSERT INTO follows (follower_id, followee_id) VALUES (?, ?), (?, ?), (?, ?)",
                me, followed, me, followedNotAsked, followsMe, me);

        assertThat(follows.findFolloweeIds(me, List.of(followed, notFollowed, followsMe)))
                .containsExactly(followed);
        assertThat(follows.findFolloweeIds(notFollowed, List.of(followed, me))).isEmpty();
    }
}
