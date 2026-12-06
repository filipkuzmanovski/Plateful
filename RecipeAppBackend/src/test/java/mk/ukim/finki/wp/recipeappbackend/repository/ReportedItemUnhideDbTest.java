package mk.ukim.finki.wp.recipeappbackend.repository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase.Replace.NONE;

/**
 * Checks V19 and V20 against the real Postgres: a recipe, post or comment hidden by reports is shown again once
 * the reporters' accounts are deleted and it has no open report left; one that still has an open report stays
 * hidden, and when an item's row is already gone (an admin's Remove deletes it) the trigger does nothing and does
 * not fail. Most tests delete accounts from auth.users with Supabase Auth's search_path (auth), as this
 * connection's role (postgres); that copies the search_path, not supabase_auth_admin's role. The role side is
 * covered by a throwaway role with no rights on the items, created and dropped with the test transaction
 * (supabase_auth_admin itself cannot be assumed from here), and by the V20 checks on the function.
 * <p>
 * Skips until the backend has applied V19 (V20 for the role tests; Flyway is disabled here on purpose); once a
 * history row exists it must say success. Every write stays in the rolled-back test transaction, and no test
 * assumes the tables are empty: each looks only at its own fixture rows.
 */
@Tag("db")
@EnabledIfEnvironmentVariable(named = "SUPABASE_DB_PASSWORD", matches = ".+")
@DataJpaTest
@AutoConfigureTestDatabase(replace = NONE)
@TestPropertySource(properties = "spring.flyway.enabled=false")
class ReportedItemUnhideDbTest {

    @Autowired
    private JdbcTemplate jdbc;

    private UUID authorId;

    @BeforeEach
    void seed() {
        List<Boolean> v19 = jdbc.queryForList(
                "SELECT success FROM flyway_schema_history WHERE version = '19'", Boolean.class);
        assumeTrue(!v19.isEmpty(), "V19 is not live yet: restart the backend so Flyway applies it");
        assertThat(v19).as("V19 is in flyway_schema_history but did not succeed").containsOnly(true);

        authorId = newUser("Author");
    }

    // users.id references auth.users(id), so a throwaway user needs a row in both.
    private UUID newUser(String name) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO auth.users (id) VALUES (?)", id);
        jdbc.update("INSERT INTO users (id, first_name, last_name, email) VALUES (?, ?, 'Unhide', ?)",
                id, name, name + "-" + id + "@example.test");
        return id;
    }

    private List<UUID> newUsers(int n) {
        return IntStream.range(0, n).mapToObj(i -> newUser("Reporter" + i)).toList();
    }

    private UUID hiddenRecipe() {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO recipes (id, user_id, title, status, ever_approved, hidden_at) "
                + "VALUES (?, ?, 'Unhide fixture', 'approved', true, now())", id, authorId);
        return id;
    }

    private UUID hiddenPost() {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO posts (id, user_id, video_path, video_poster_path, video_duration_seconds, hidden_at) "
                + "VALUES (?, ?, 'v.mp4', 'p.jpg', 10, now())", id, authorId);
        return id;
    }

    private UUID hiddenCommentOn(UUID recipeId) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO recipe_comments (id, recipe_id, user_id, body, hidden_at) "
                + "VALUES (?, ?, ?, 'Unhide fixture', now())", id, recipeId, authorId);
        return id;
    }

    private void report(UUID reporter, String column, UUID item, String state) {
        jdbc.update("INSERT INTO content_reports (reporter_id, " + column + ", reason, state) VALUES (?, ?, 'spam', ?)",
                reporter, item, state);
    }

    /**
     * Deletes the accounts from auth.users with Supabase Auth's search_path, so it cascades to users and
     * content_reports. Runs as this connection's role, not as supabase_auth_admin.
     */
    private void deleteAccounts(List<UUID> ids) {
        String searchPath = jdbc.queryForObject("SELECT current_setting('search_path')", String.class);
        jdbc.execute("SET LOCAL search_path = auth");
        try {
            for (UUID id : ids) {
                jdbc.update("DELETE FROM auth.users WHERE id = ?", id);
            }
        } finally {
            jdbc.queryForObject("SELECT set_config('search_path', ?, true)", String.class, searchPath);
        }
    }

    private boolean hidden(String table, UUID id) {
        Boolean hidden = jdbc.queryForObject("SELECT hidden_at IS NOT NULL FROM " + table + " WHERE id = ?",
                Boolean.class, id);
        return Boolean.TRUE.equals(hidden);
    }

    private int rows(String table, UUID id) {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE id = ?", Integer.class, id);
        return n == null ? 0 : n;
    }

    private int openReports(String column, UUID id) {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM content_reports WHERE " + column + " = ? "
                + "AND state = 'open'", Integer.class, id);
        return n == null ? 0 : n;
    }

    @Test
    void aRecipePostAndCommentHiddenByThreeReports_areShownAgainOnceTheReportersDeleteTheirAccounts() {
        UUID recipe = hiddenRecipe();
        UUID post = hiddenPost();
        UUID comment = hiddenCommentOn(hiddenRecipe());
        List<UUID> reporters = newUsers(3);
        for (UUID r : reporters) {
            report(r, "recipe_id", recipe, "open");
            report(r, "post_id", post, "open");
            report(r, "comment_id", comment, "open");
        }

        deleteAccounts(reporters.subList(0, 2));
        // two of three reporters gone: one open report each is left, so all three stay hidden
        assertThat(hidden("recipes", recipe)).isTrue();
        assertThat(hidden("posts", post)).isTrue();
        assertThat(hidden("recipe_comments", comment)).isTrue();

        deleteAccounts(reporters.subList(2, 3));
        assertThat(openReports("recipe_id", recipe)).isZero();
        assertThat(hidden("recipes", recipe)).isFalse();
        assertThat(hidden("posts", post)).isFalse();
        assertThat(hidden("recipe_comments", comment)).isFalse();
    }

    @Test
    void anItemWithAnOpenReportLeft_staysHidden_andOtherHiddenItemsAreUntouched() {
        UUID recipe = hiddenRecipe();
        UUID post = hiddenPost();
        UUID comment = hiddenCommentOn(hiddenRecipe());
        List<UUID> leaving = newUsers(3);
        UUID staying = newUser("Staying");
        for (UUID r : leaving) {
            report(r, "recipe_id", recipe, "open");
            report(r, "post_id", post, "open");
            report(r, "comment_id", comment, "open");
        }
        report(staying, "recipe_id", recipe, "open");
        report(staying, "post_id", post, "open");
        report(staying, "comment_id", comment, "open");
        // hidden items whose reports nobody deletes: one with an open report by someone staying, one with none
        UUID otherReported = hiddenRecipe();
        report(staying, "recipe_id", otherReported, "open");
        UUID otherUnreported = hiddenPost();

        deleteAccounts(leaving);

        assertThat(hidden("recipes", recipe)).isTrue();
        assertThat(hidden("posts", post)).isTrue();
        assertThat(hidden("recipe_comments", comment)).isTrue();
        assertThat(hidden("recipes", otherReported)).isTrue();
        assertThat(hidden("posts", otherUnreported)).isTrue();
    }

    @Test
    void theLastOpenReportGone_unhidesEvenWhenADismissedOneIsLeft_butADismissedReportGoingUnhidesNothing() {
        UUID recipe = hiddenRecipe();
        List<UUID> reporters = newUsers(3);
        reporters.forEach(r -> report(r, "recipe_id", recipe, "open"));
        UUID dismissedReporter = newUser("Dismissed");
        report(dismissedReporter, "recipe_id", recipe, "dismissed");

        // only a dismissed report goes: the open ones still hide the recipe
        deleteAccounts(List.of(dismissedReporter));
        assertThat(hidden("recipes", recipe)).isTrue();

        deleteAccounts(reporters);
        assertThat(hidden("recipes", recipe)).isFalse();
    }

    private void requireV20() {
        List<Boolean> v20 = jdbc.queryForList(
                "SELECT success FROM flyway_schema_history WHERE version = '20'", Boolean.class);
        assumeTrue(!v20.isEmpty(), "V20 is not live yet: restart the backend so Flyway applies it");
        assertThat(v20).as("V20 is in flyway_schema_history but did not succeed").containsOnly(true);
    }

    @Test
    void theTriggerFunctionRunsAsItsOwner_whoOwnsTheItems_andAnonAndAuthenticatedCannotExecuteIt() {
        requireV20();
        String owner = jdbc.queryForObject("SELECT pg_get_userbyid(proowner) FROM pg_proc "
                + "WHERE oid = 'public.unhide_items_without_open_reports()'::regprocedure", String.class);
        assertThat(jdbc.queryForObject("SELECT prosecdef FROM pg_proc "
                + "WHERE oid = 'public.unhide_items_without_open_reports()'::regprocedure", Boolean.class)).isTrue();
        // the definer bypasses RLS on the items only as their owner, and only when RLS is not forced
        List<String> notOwnedOrForced = jdbc.queryForList("""
                SELECT c.relname FROM pg_class c
                WHERE c.oid IN ('public.recipes'::regclass, 'public.posts'::regclass,
                                'public.recipe_comments'::regclass, 'public.content_reports'::regclass)
                  AND (pg_get_userbyid(c.relowner) <> ? OR c.relforcerowsecurity)
                """, String.class, owner);
        assertThat(notOwnedOrForced).isEmpty();
        for (String role : List.of("anon", "authenticated")) {
            assertThat(jdbc.queryForObject("SELECT has_function_privilege(?, "
                    + "'public.unhide_items_without_open_reports()', 'EXECUTE')", Boolean.class, role))
                    .as(role).isFalse();
        }
    }

    /**
     * Supabase Auth deletes as supabase_auth_admin, which has no rights on recipes, posts, comments or reports, and
     * a trigger queued by a cascade runs as that outer role. A throwaway role in the same position (rights on
     * users only, plus BYPASSRLS so its delete sees the row; only PUBLIC's EXECUTE on the function) deletes the
     * reporters: the account deletion must succeed and the items be shown again. The role is created inside the
     * rolled-back test transaction, so it never exists outside it.
     */
    @Test
    void aDeletingRoleWithNoRightsOnTheItems_stillDeletesTheAccounts_andTheItemsAreShownAgain() {
        requireV20();
        UUID recipe = hiddenRecipe();
        UUID post = hiddenPost();
        UUID comment = hiddenCommentOn(hiddenRecipe());
        List<UUID> reporters = newUsers(3);
        for (UUID r : reporters) {
            report(r, "recipe_id", recipe, "open");
            report(r, "post_id", post, "open");
            report(r, "comment_id", comment, "open");
        }
        String role = "plateful_unhide_test_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        jdbc.execute("CREATE ROLE " + role + " NOLOGIN BYPASSRLS");
        jdbc.execute("GRANT " + role + " TO CURRENT_USER WITH SET TRUE");
        jdbc.execute("GRANT USAGE ON SCHEMA public TO " + role);
        jdbc.execute("GRANT SELECT, DELETE ON public.users TO " + role);
        for (String table : List.of("public.recipes", "public.posts", "public.recipe_comments",
                "public.content_reports")) {
            assertThat(jdbc.queryForObject("SELECT has_table_privilege(?, ?, 'SELECT') "
                    + "OR has_table_privilege(?, ?, 'UPDATE')", Boolean.class, role, table, role, table))
                    .as(table).isFalse();
        }

        jdbc.execute("SET LOCAL ROLE " + role);
        jdbc.execute("SET LOCAL search_path = auth");
        for (UUID id : reporters) {
            jdbc.update("DELETE FROM public.users WHERE id = ?", id);
        }
        jdbc.execute("RESET ROLE");
        jdbc.execute("SET LOCAL search_path = public");

        assertThat(rows("users", reporters.get(0))).isZero();
        assertThat(hidden("recipes", recipe)).isFalse();
        assertThat(hidden("posts", post)).isFalse();
        assertThat(hidden("recipe_comments", comment)).isFalse();
    }

    @Test
    void whenTheItemRowIsAlreadyGone_theTriggerDoesNothingAndDoesNotFail() {
        UUID recipe = hiddenRecipe();
        UUID post = hiddenPost();
        UUID parent = hiddenRecipe();
        UUID comment = hiddenCommentOn(parent);
        List<UUID> reporters = newUsers(3);
        for (UUID r : reporters) {
            report(r, "recipe_id", recipe, "open");
            report(r, "post_id", post, "open");
            report(r, "comment_id", comment, "open");
        }

        // Remove deletes the row (AdminModerationService); its reports cascade with it
        jdbc.update("DELETE FROM recipes WHERE id = ?", recipe);
        jdbc.update("DELETE FROM posts WHERE id = ?", post);
        jdbc.update("DELETE FROM recipe_comments WHERE id = ?", comment);
        deleteAccounts(reporters);

        assertThat(rows("recipes", recipe)).isZero();
        assertThat(rows("posts", post)).isZero();
        assertThat(rows("recipe_comments", comment)).isZero();
        assertThat(openReports("recipe_id", recipe) + openReports("post_id", post)
                + openReports("comment_id", comment)).isZero();
        // the removed comment's parent was hidden for its own reasons and stays so
        assertThat(hidden("recipes", parent)).isTrue();
    }
}
