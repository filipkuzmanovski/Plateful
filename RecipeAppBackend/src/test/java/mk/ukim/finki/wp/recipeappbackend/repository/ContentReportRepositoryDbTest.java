package mk.ukim.finki.wp.recipeappbackend.repository;

import mk.ukim.finki.wp.recipeappbackend.model.ReportReason;
import mk.ukim.finki.wp.recipeappbackend.model.entities.ContentReport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase.Replace.NONE;

/**
 * Checks content_reports (V15) and its repository against the real Postgres: the one-of-two check, the two
 * unique pairs, the reason check, the cascades from recipe, comment and reporter, and the counting queries.
 * Opt-in: skipped unless SUPABASE_DB_PASSWORD is set, and skipped until V15 is applied (the backend applies
 * it on its next start; Flyway is disabled here so a test can never migrate the real database). Every write
 * stays in the rolled-back test transaction. A constraint violation aborts the Postgres transaction, so each
 * test that expects one makes it its last statement.
 */
@Tag("db")
@EnabledIfEnvironmentVariable(named = "SUPABASE_DB_PASSWORD", matches = ".+")
@DataJpaTest
@AutoConfigureTestDatabase(replace = NONE)
@TestPropertySource(properties = "spring.flyway.enabled=false")
class ContentReportRepositoryDbTest {

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ContentReportRepository reports;

    private UUID authorId;
    private UUID reporterId;
    private UUID recipeId;
    private UUID commentId;

    @BeforeEach
    void seed() {
        Integer checks = jdbc.queryForObject("""
                SELECT count(*) FROM pg_constraint
                WHERE conrelid = to_regclass('public.content_reports') AND contype IN ('c', 'u')
                """, Integer.class);
        assumeTrue(checks != null && checks >= 5, "V15 is not applied yet (restart the backend)");

        authorId = newUser("Author");
        reporterId = newUser("Reporter");
        recipeId = UUID.randomUUID();
        jdbc.update("INSERT INTO recipes (id, user_id, title, status, ever_approved) VALUES (?, ?, 'Report fixture', "
                + "'approved', true)", recipeId, authorId);
        commentId = UUID.randomUUID();
        jdbc.update("INSERT INTO recipe_comments (id, recipe_id, user_id, body) VALUES (?, ?, ?, 'Fixture comment')",
                commentId, recipeId, authorId);
    }

    // users.id references auth.users(id), so a throwaway user needs a row in both.
    private UUID newUser(String name) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO auth.users (id) VALUES (?)", id);
        jdbc.update("INSERT INTO users (id, first_name, last_name, email) VALUES (?, ?, 'Reports', ?)",
                id, name, name + "-" + id + "@example.test");
        return id;
    }

    private int insert(UUID reporter, UUID recipe, UUID comment, String reason, String state) {
        return jdbc.update("INSERT INTO content_reports (reporter_id, recipe_id, comment_id, reason, state) "
                + "VALUES (?, ?, ?, ?, ?)", reporter, recipe, comment, reason, state);
    }

    private int countFor(String column, UUID id) {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM content_reports WHERE " + column + " = ?",
                Integer.class, id);
        return n == null ? 0 : n;
    }

    // ---- the entity mapping ----

    @Test
    void entity_roundTripsThroughTheTable() {
        ContentReport saved = reports.saveAndFlush(ContentReport.builder()
                .reporterId(reporterId).recipeId(recipeId).reason(ReportReason.NOT_FOOD).note("A car").build());

        assertThat(jdbc.queryForObject("SELECT reason || '/' || state || '/' || note FROM content_reports WHERE id = ?",
                String.class, saved.getId())).isEqualTo("not_food/open/A car");
        assertThat(saved.getCreatedAt()).isNotNull();
    }

    // ---- constraints ----

    @Test
    void bothIds_isRefused() {
        assertThatThrownBy(() -> insert(reporterId, recipeId, commentId, "spam", "open"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("content_reports_check");
    }

    @Test
    void neitherId_isRefused() {
        assertThatThrownBy(() -> insert(reporterId, null, null, "spam", "open"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("content_reports_check");
    }

    @Test
    void unknownReason_isRefused() {
        assertThatThrownBy(() -> insert(reporterId, recipeId, null, "rude", "open"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("content_reports_reason_check");
    }

    @Test
    void eachReason_isAccepted() {
        for (ReportReason reason : ReportReason.values()) {
            assertThat(insert(newUser("R" + reason.ordinal()), recipeId, null, reason.text(), "open")).isEqualTo(1);
        }
    }

    @Test
    void sameReporterAndRecipe_isRefusedEvenWhenTheFirstWasDismissed() {
        insert(reporterId, recipeId, null, "spam", "dismissed");

        // ReportService maps exactly this constraint name to already_reported
        assertThatThrownBy(() -> insert(reporterId, recipeId, null, "other", "open"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("content_reports_reporter_id_recipe_id_key");
    }

    @Test
    void sameReporterAndComment_isRefused() {
        insert(reporterId, null, commentId, "spam", "open");

        assertThatThrownBy(() -> insert(reporterId, null, commentId, "offensive", "open"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("content_reports_reporter_id_comment_id_key");
    }

    @Test
    void oneReporter_canReportARecipeAndItsComment() {
        assertThat(insert(reporterId, recipeId, null, "spam", "open")).isEqualTo(1);
        assertThat(insert(reporterId, null, commentId, "spam", "open")).isEqualTo(1);
    }

    // ---- cascades ----

    @Test
    void deletingTheRecipe_deletesItsReportsAndItsCommentsReports() {
        insert(reporterId, recipeId, null, "spam", "open");
        insert(reporterId, null, commentId, "spam", "open");

        jdbc.update("DELETE FROM recipes WHERE id = ?", recipeId);

        assertThat(countFor("recipe_id", recipeId)).isZero();
        assertThat(countFor("comment_id", commentId)).isZero();
    }

    @Test
    void deletingTheComment_deletesItsReports() {
        insert(reporterId, null, commentId, "spam", "open");

        jdbc.update("DELETE FROM recipe_comments WHERE id = ?", commentId);

        assertThat(countFor("comment_id", commentId)).isZero();
    }

    @Test
    void deletingTheReporter_deletesTheirReports() {
        insert(reporterId, recipeId, null, "spam", "open");
        insert(reporterId, null, commentId, "spam", "open");

        jdbc.update("DELETE FROM users WHERE id = ?", reporterId);

        assertThat(countFor("reporter_id", reporterId)).isZero();
    }

    // ---- repository queries ----

    @Test
    void openDistinctReporters_countOpenReportsOnly() {
        insert(newUser("A"), recipeId, null, "spam", "open");
        insert(newUser("B"), recipeId, null, "spam", "open");
        insert(newUser("C"), recipeId, null, "spam", "dismissed");
        insert(newUser("D"), null, commentId, "spam", "open");
        insert(newUser("E"), null, commentId, "spam", "dismissed");

        assertThat(reports.countOpenDistinctReportersForRecipe(recipeId)).isEqualTo(2);
        assertThat(reports.countOpenDistinctReportersForComment(commentId)).isEqualTo(1);
    }

    @Test
    void dailyCount_countsEveryStateSinceTheCutoff() {
        OffsetDateTime now = OffsetDateTime.now();
        UUID otherRecipe = UUID.randomUUID();
        jdbc.update("INSERT INTO recipes (id, user_id, title, status) VALUES (?, ?, 'Old fixture', 'approved')",
                otherRecipe, authorId);
        insert(reporterId, recipeId, null, "spam", "dismissed");
        insert(reporterId, null, commentId, "spam", "open");
        jdbc.update("INSERT INTO content_reports (reporter_id, recipe_id, reason, created_at) VALUES (?, ?, 'spam', ?)",
                reporterId, otherRecipe, now.minusHours(25));

        assertThat(reports.countByReporterIdAndCreatedAtAfter(reporterId, now.minusHours(24))).isEqualTo(2);
    }

    // ---- admin queue ----

    private UUID newRecipe(String title) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO recipes (id, user_id, title, status) VALUES (?, ?, ?, 'approved')", id, authorId, title);
        return id;
    }

    private void insertAt(UUID reporter, UUID recipe, UUID comment, OffsetDateTime at) {
        jdbc.update("INSERT INTO content_reports (reporter_id, recipe_id, comment_id, reason, created_at) "
                + "VALUES (?, ?, ?, 'spam', ?)", reporter, recipe, comment, at);
    }

    @Test
    void queue_ordersByOpenCountThenOldestReportThenId_mixingKinds() {
        OffsetDateTime now = OffsetDateTime.now();
        UUID twoReports = newRecipe("two");
        UUID oldSingle = newRecipe("old single");
        UUID newSingle = newRecipe("new single");
        // the comment has 1 open report, older than the new single but newer than the old single
        insertAt(newUser("A"), twoReports, null, now.minusHours(1));
        insertAt(newUser("B"), twoReports, null, now.minusHours(2));
        insertAt(newUser("C"), oldSingle, null, now.minusHours(10));
        insertAt(newUser("D"), null, commentId, now.minusHours(5));
        insertAt(newUser("E"), newSingle, null, now.minusHours(3));
        // dismissed reports count for nothing
        insert(newUser("F"), newRecipe("dismissed only"), null, "spam", "dismissed");

        var mine = List.of(twoReports, oldSingle, newSingle, commentId);
        var rows = reports.findQueue(org.springframework.data.domain.PageRequest.of(0, 50)).getContent().stream()
                .filter(r -> mine.contains(r.getId())).toList();

        // other open reports already in the database do not matter: only the relative order of ours does
        assertThat(rows).extracting(ContentReportRepository.QueueRow::getId)
                .containsExactly(twoReports, oldSingle, commentId, newSingle);
        assertThat(rows).extracting(ContentReportRepository.QueueRow::getKind)
                .containsExactly("recipe", "recipe", "comment", "recipe");
        assertThat(rows.get(0).getOpenCount()).isEqualTo(2);
    }

    @Test
    void count_countsItemsNotReports() {
        long before = reports.countReportedItems();
        insert(newUser("A"), recipeId, null, "spam", "open");
        insert(newUser("B"), recipeId, null, "spam", "open");
        insert(newUser("C"), null, commentId, "spam", "open");
        insert(newUser("D"), newRecipe("dismissed only"), null, "spam", "dismissed");

        assertThat(reports.countReportedItems()).isEqualTo(before + 2);
    }

    @Test
    void dismiss_closesOnlyOpenReports_andReturnsHowMany() {
        insert(newUser("A"), recipeId, null, "spam", "open");
        insert(newUser("B"), recipeId, null, "spam", "open");
        insert(newUser("C"), recipeId, null, "spam", "dismissed");
        insert(newUser("D"), null, commentId, "spam", "open");

        assertThat(reports.dismissOpenForRecipe(recipeId)).isEqualTo(2);
        assertThat(reports.dismissOpenForRecipe(recipeId)).isZero();
        assertThat(reports.dismissOpenForComment(commentId)).isEqualTo(1);
        assertThat(reports.dismissOpenForComment(commentId)).isZero();
    }

    @Test
    void openReportsForItems_areOldestFirst() {
        OffsetDateTime now = OffsetDateTime.now();
        insertAt(newUser("A"), recipeId, null, now.minusHours(1));
        insertAt(newUser("B"), recipeId, null, now.minusHours(3));
        insert(newUser("C"), recipeId, null, "spam", "dismissed");

        var found = reports.findOpenForRecipes(List.of(recipeId));

        assertThat(found).hasSize(2);
        assertThat(found.get(0).getCreatedAt()).isBefore(found.get(1).getCreatedAt());
    }

    @Test
    void existsAndReportedCommentIds_seeEveryState() {
        UUID otherComment = UUID.randomUUID();
        jdbc.update("INSERT INTO recipe_comments (id, recipe_id, user_id, body) VALUES (?, ?, ?, 'Other')",
                otherComment, recipeId, authorId);
        insert(reporterId, recipeId, null, "spam", "dismissed");
        insert(reporterId, null, commentId, "spam", "dismissed");

        assertThat(reports.existsByReporterIdAndRecipeId(reporterId, recipeId)).isTrue();
        assertThat(reports.existsByReporterIdAndCommentId(reporterId, commentId)).isTrue();
        assertThat(reports.existsByReporterIdAndCommentId(reporterId, otherComment)).isFalse();
        assertThat(reports.existsByReporterIdAndRecipeId(authorId, recipeId)).isFalse();
        assertThat(reports.findReportedCommentIds(reporterId, List.of(commentId, otherComment)))
                .containsExactly(commentId);
    }

    // ---- profile reports (V17, spec 4.7) ----

    private void insertProfileReport(UUID reporter, UUID reported, String username, String avatarPath, String state,
                                     OffsetDateTime at) {
        jdbc.update("INSERT INTO content_reports (reporter_id, reported_user_id, reported_username, "
                        + "reported_avatar_path, reason, state, created_at) VALUES (?, ?, ?, ?, 'offensive', ?, ?)",
                reporter, reported, username, avatarPath, state, at);
    }

    @Test
    void profile_entity_roundTripsTheSnapshot() {
        ContentReport saved = reports.saveAndFlush(ContentReport.builder().reporterId(reporterId)
                .reportedUserId(authorId).reportedUsername("snap.name").reportedAvatarPath(authorId + "/a.webp")
                .reason(ReportReason.OFFENSIVE).build());

        assertThat(jdbc.queryForObject("SELECT reported_username || '/' || reported_avatar_path || '/' || state "
                + "FROM content_reports WHERE id = ?", String.class, saved.getId()))
                .isEqualTo("snap.name/" + authorId + "/a.webp/open");
    }

    @Test
    void profile_queue_hasAProfileRowOnReportedUserId_withOpenReportsOnly() {
        OffsetDateTime now = OffsetDateTime.now();
        UUID twoReports = newUser("Twice");
        UUID closedOnly = newUser("Closed");
        insertProfileReport(newUser("A"), twoReports, "twice", null, "open", now.minusHours(2));
        insertProfileReport(newUser("B"), twoReports, "twice", null, "open", now.minusHours(1));
        insertProfileReport(newUser("C"), closedOnly, null, null, "actioned", now.minusHours(3));
        insertProfileReport(newUser("D"), closedOnly, null, null, "dismissed", now.minusHours(3));
        insertAt(newUser("E"), recipeId, null, now.minusHours(5));

        var mine = List.of(twoReports, closedOnly, recipeId);
        var rows = reports.findQueue(org.springframework.data.domain.PageRequest.of(0, 1000)).getContent().stream()
                .filter(r -> mine.contains(r.getId())).toList();

        assertThat(rows).extracting(ContentReportRepository.QueueRow::getId).containsExactly(twoReports, recipeId);
        assertThat(rows).extracting(ContentReportRepository.QueueRow::getKind).containsExactly("profile", "recipe");
        assertThat(rows.get(0).getOpenCount()).isEqualTo(2);
    }

    @Test
    void profile_count_countsReportedPeopleOnce() {
        long before = reports.countReportedItems();
        UUID reported = newUser("Counted");
        insertProfileReport(newUser("A"), reported, null, null, "open", OffsetDateTime.now());
        insertProfileReport(newUser("B"), reported, null, null, "open", OffsetDateTime.now());
        insertProfileReport(newUser("C"), newUser("Closed"), null, null, "actioned", OffsetDateTime.now());

        assertThat(reports.countReportedItems()).isEqualTo(before + 1);
    }

    @Test
    void profile_findOpenForUsers_isOldestFirst_andNewestOpenIsTheLatest() {
        OffsetDateTime now = OffsetDateTime.now();
        UUID reported = newUser("Photo");
        insertProfileReport(newUser("A"), reported, "p", reported + "/old.webp", "open", now.minusHours(3));
        insertProfileReport(newUser("B"), reported, "p", reported + "/new.webp", "open", now.minusHours(1));
        insertProfileReport(newUser("C"), reported, "p", reported + "/newest-closed.webp", "dismissed", now);

        var open = reports.findOpenForUsers(List.of(reported));

        assertThat(open).extracting(ContentReport::getReportedAvatarPath)
                .containsExactly(reported + "/old.webp", reported + "/new.webp");
        assertThat(reports.findFirstByReportedUserIdAndStateOrderByCreatedAtDescIdDesc(reported, ContentReport.OPEN))
                .map(ContentReport::getReportedAvatarPath).contains(reported + "/new.webp");
    }

    @Test
    void profile_actionAndDismiss_closeOnlyOpenReports() {
        UUID reported = newUser("Acted");
        insertProfileReport(newUser("A"), reported, null, null, "open", OffsetDateTime.now());
        insertProfileReport(newUser("B"), reported, null, null, "open", OffsetDateTime.now());
        insertProfileReport(newUser("C"), reported, null, null, "dismissed", OffsetDateTime.now());

        assertThat(reports.actionOpenForUser(reported)).isEqualTo(2);
        assertThat(reports.actionOpenForUser(reported)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM content_reports WHERE reported_user_id = ? "
                + "AND state = 'actioned'", Integer.class, reported)).isEqualTo(2);

        insertProfileReport(newUser("D"), reported, null, null, "open", OffsetDateTime.now());
        assertThat(reports.dismissOpenForUser(reported)).isEqualTo(1);
        assertThat(reports.dismissOpenForUser(reported)).isZero();
    }

    @Test
    void profile_openReportExists_onlyWhileOpen() {
        UUID reported = newUser("Open");
        insertProfileReport(reporterId, reported, null, null, "actioned", OffsetDateTime.now());

        assertThat(reports.existsByReporterIdAndReportedUserIdAndState(reporterId, reported, ContentReport.OPEN))
                .isFalse();

        insertProfileReport(reporterId, reported, null, null, "open", OffsetDateTime.now());
        assertThat(reports.existsByReporterIdAndReportedUserIdAndState(reporterId, reported, ContentReport.OPEN))
                .isTrue();
    }

    @Test
    void profile_reReportAfterClose_isAllowed_butASecondOpenOneIsRefused() {
        UUID reported = newUser("Again");
        insertProfileReport(reporterId, reported, null, null, "actioned", OffsetDateTime.now());
        insertProfileReport(reporterId, reported, null, null, "dismissed", OffsetDateTime.now());
        insertProfileReport(reporterId, reported, null, null, "open", OffsetDateTime.now());

        // ReportService maps exactly this index name to already_reported
        assertThatThrownBy(() -> insertProfileReport(reporterId, reported, null, null, "open", OffsetDateTime.now()))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("content_reports_open_user_per_reporter");
    }

    @Test
    void profile_deletingTheReportedPerson_deletesTheirReports() {
        UUID reported = newUser("Gone");
        insertProfileReport(reporterId, reported, null, null, "open", OffsetDateTime.now());

        jdbc.update("DELETE FROM users WHERE id = ?", reported);

        assertThat(countFor("reported_user_id", reported)).isZero();
    }
}
