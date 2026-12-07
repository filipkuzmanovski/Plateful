package mk.ukim.finki.wp.recipeappbackend.repository;

import mk.ukim.finki.wp.recipeappbackend.repository.StorageCleanupRepository.QueuedFile;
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
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase.Replace.NONE;

/**
 * Checks V23: deleting an account deletes the person's recipes and everything hanging off them, a post that
 * linked one keeps existing without it, dataset recipes stay, and every deleted recipe (and every deleted recipe
 * photo row) queues its files in storage_cleanup, also when the deleting role has no rights on recipes or the
 * queue (Supabase Auth deletes as supabase_auth_admin; a throwaway role stands in for it). Also checks the queue's
 * in-use check for recipe photos.
 * <p>
 * Two kinds of test:
 * <ul>
 *   <li>LOCAL ONLY (they skip unless the database is localhost or 127.0.0.1, see {@link LocalDatabase}): every
 *       test that deletes an account. Those create users (auth.users and users), create and grant a role and
 *       SET ROLE, which must never happen on the shared Supabase database, even in a rolled-back transaction.
 *       Run them against a throwaway local Postgres with V1..V23 applied.</li>
 *   <li>Live-safe: they use an existing person from public.users as the owner of fixture recipes (skipping when
 *       there is none), never create users or auth rows, and write only public rows inside the rolled-back test
 *       transaction.</li>
 * </ul>
 * The V23 tests skip until the backend has applied V23 (Flyway is disabled here on purpose); once a history row
 * exists it must say success. The in-use check needs only V21. No test assumes the queue is empty: each looks only
 * at its own fixture paths and rows.
 */
@Tag("db")
@EnabledIfEnvironmentVariable(named = "SUPABASE_DB_PASSWORD", matches = ".+")
@DataJpaTest
@AutoConfigureTestDatabase(replace = NONE)
@TestPropertySource(properties = "spring.flyway.enabled=false")
class RecipeAccountDeletionDbTest {

    @Autowired
    private JdbcTemplate jdbc;

    // Built by hand instead of @Import-ed: an @Import changes the Spring test-context cache key, and a
    // second cached context opens a second Hikari pool, which exhausts the Supabase session limit.
    private StorageCleanupRepository repository;

    @BeforeEach
    void requireV21() {
        List<Boolean> v21 = jdbc.queryForList(
                "SELECT success FROM flyway_schema_history WHERE version = '21'", Boolean.class);
        assumeTrue(!v21.isEmpty(), "V21 is not live yet: restart the backend so Flyway applies it");
        assertThat(v21).as("V21 is in flyway_schema_history but did not succeed").containsOnly(true);
        repository = new StorageCleanupRepository(jdbc);
    }

    private void requireV23() {
        List<Boolean> v23 = jdbc.queryForList(
                "SELECT success FROM flyway_schema_history WHERE version = '23'", Boolean.class);
        assumeTrue(!v23.isEmpty(), "V23 is not live yet: restart the backend so Flyway applies it");
        assertThat(v23).as("V23 is in flyway_schema_history but did not succeed").containsOnly(true);
    }

    /** An existing person, read from public.users; skips the test when there is none. Never written to. */
    private UUID existingUser() {
        List<UUID> ids = jdbc.queryForList("SELECT id FROM users ORDER BY created_at, id LIMIT 1", UUID.class);
        assumeTrue(!ids.isEmpty(), "needs at least one existing user in public.users");
        return ids.get(0);
    }

    // LOCAL ONLY. users.id references auth.users(id), so a throwaway user needs a row in both.
    private UUID newUser() {
        LocalDatabase.assumeLocal(jdbc);
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO auth.users (id) VALUES (?)", id);
        jdbc.update("INSERT INTO users (id, first_name, last_name, email) VALUES (?, 'Recipes', 'Fixture', ?)",
                id, "recipes-" + id + "@example.test");
        return id;
    }

    private static String path(UUID user, String ext) {
        return user + "/" + UUID.randomUUID() + "." + ext;
    }

    private UUID newRecipe(UUID user) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO recipes (id, user_id, title, status, ever_approved) "
                + "VALUES (?, ?, 'Account fixture', 'approved', true)", id, user);
        return id;
    }

    private UUID newRecipeWithVideo(UUID user, String video, String poster) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO recipes (id, user_id, title, status, ever_approved, video_path, video_poster_path, "
                + "video_duration_seconds) VALUES (?, ?, 'Account fixture', 'approved', true, ?, ?, 10)",
                id, user, video, poster);
        return id;
    }

    private void addPhoto(UUID recipe, String path, int position) {
        jdbc.update("INSERT INTO recipe_photos (recipe_id, path, position) VALUES (?, ?, ?)", recipe, path, position);
    }

    /** The buckets this path is queued under (one entry per queue row). */
    private List<String> queued(String path) {
        return jdbc.queryForList("SELECT bucket FROM storage_cleanup WHERE path = ? ORDER BY id", String.class, path);
    }

    private long enqueue(String bucket, String path) {
        Long id = jdbc.queryForObject("INSERT INTO storage_cleanup (bucket, path) VALUES (?, ?) RETURNING id",
                Long.class, bucket, path);
        return id == null ? -1 : id;
    }

    private int count(String sql, Object... args) {
        Integer n = jdbc.queryForObject(sql, Integer.class, args);
        return n == null ? 0 : n;
    }

    private int recipes(UUID id) {
        return count("SELECT count(*) FROM recipes WHERE id = ?", id);
    }

    /** LOCAL ONLY. Deletes the account from auth.users with Supabase Auth's search_path, as this connection's role. */
    private void deleteAccount(UUID id) {
        LocalDatabase.assumeLocal(jdbc);
        String searchPath = jdbc.queryForObject("SELECT current_setting('search_path')", String.class);
        jdbc.execute("SET LOCAL search_path = auth");
        try {
            jdbc.update("DELETE FROM auth.users WHERE id = ?", id);
        } finally {
            jdbc.queryForObject("SELECT set_config('search_path', ?, true)", String.class, searchPath);
        }
    }

    /** in_use of each queue row, keyed by the fixture's label; a large limit reads them whatever else is queued. */
    private Map<String, Boolean> inUse(Map<Long, String> fixtures) {
        return repository.oldest(100_000).stream()
                .filter(f -> fixtures.containsKey(f.id()))
                .collect(Collectors.toMap(f -> fixtures.get(f.id()), QueuedFile::inUse));
    }

    @Test
    void deletingUserDeletesTheirRecipes() {
        LocalDatabase.assumeLocal(jdbc);
        requireV23();
        UUID author = newUser();
        UUID other = newUser();
        UUID recipe = newRecipe(author);
        UUID second = newRecipe(author);
        UUID othersRecipe = newRecipe(other);
        // the author reviewed their own recipe (an admin): reviewed_by is ON DELETE SET NULL, user_id now CASCADE
        jdbc.update("UPDATE recipes SET reviewed_by = ?, reviewed_at = now() WHERE id = ?", author, recipe);
        jdbc.update("INSERT INTO recipe_ingredients (recipe_id, ingredient_name, original_text, sort_order) "
                + "VALUES (?, 'flour', '200 g flour', 0)", recipe);
        addPhoto(recipe, path(author, "jpg"), 0);
        UUID comment = UUID.randomUUID();
        jdbc.update("INSERT INTO recipe_comments (id, recipe_id, user_id, body) VALUES (?, ?, ?, 'Lovely')",
                comment, recipe, other);
        jdbc.update("INSERT INTO recipe_comments (recipe_id, user_id, body) VALUES (?, ?, 'Thanks')", recipe, author);
        jdbc.update("INSERT INTO recipe_comments (recipe_id, user_id, body) VALUES (?, ?, 'On yours')",
                othersRecipe, author);
        jdbc.update("INSERT INTO recipe_ratings (recipe_id, user_id, rating) VALUES (?, ?, 5)", recipe, other);
        jdbc.update("INSERT INTO recipe_likes (user_id, recipe_id) VALUES (?, ?)", other, recipe);
        jdbc.update("INSERT INTO saved_recipes (user_id, recipe_id) VALUES (?, ?)", other, recipe);
        jdbc.update("INSERT INTO content_reports (reporter_id, recipe_id, reason) VALUES (?, ?, 'spam')",
                other, recipe);
        jdbc.update("INSERT INTO content_reports (reporter_id, comment_id, reason) VALUES (?, ?, 'spam')",
                other, comment);
        jdbc.update("INSERT INTO notifications (recipient_id, type, actor_id, recipe_id) "
                + "VALUES (?, 'RECIPE_LIKE', ?, ?)", author, other, recipe);
        UUID post = UUID.randomUUID();
        jdbc.update("INSERT INTO posts (id, user_id, video_path, video_poster_path, video_duration_seconds, recipe_id) "
                + "VALUES (?, ?, ?, ?, 10, ?)", post, other, path(other, "mp4"), path(other, "jpg"), recipe);

        deleteAccount(author);

        assertThat(count("SELECT count(*) FROM users WHERE id = ?", author)).isZero();
        assertThat(recipes(recipe)).isZero();
        assertThat(recipes(second)).isZero();
        assertThat(count("SELECT count(*) FROM recipes WHERE user_id = ?", author)).isZero();
        for (String table : List.of("recipe_ingredients", "recipe_photos", "recipe_comments", "recipe_ratings",
                "recipe_likes", "saved_recipes", "content_reports", "notifications")) {
            assertThat(count("SELECT count(*) FROM " + table + " WHERE recipe_id = ?", recipe)).as(table).isZero();
        }
        assertThat(count("SELECT count(*) FROM content_reports WHERE comment_id = ?", comment)).isZero();
        // the other person's recipe stays, without the author's comment on it
        assertThat(recipes(othersRecipe)).isOne();
        assertThat(count("SELECT count(*) FROM recipe_comments WHERE recipe_id = ?", othersRecipe)).isZero();
        // the post that linked the recipe stays, without the link
        assertThat(jdbc.queryForObject("SELECT recipe_id IS NULL FROM posts WHERE id = ?", Boolean.class, post))
                .isTrue();
    }

    @Test
    void deletingAnAccountQueuesItsRecipesFiles() {
        LocalDatabase.assumeLocal(jdbc);
        requireV23();
        UUID author = newUser();
        String clip = path(author, "mp4");
        String poster = path(author, "jpg");
        String photo0 = path(author, "jpg");
        String photo1 = path(author, "webp");
        UUID recipe = newRecipeWithVideo(author, clip, poster);
        addPhoto(recipe, photo0, 0);
        addPhoto(recipe, photo1, 1);
        String photoOnly = path(author, "png");
        addPhoto(newRecipe(author), photoOnly, 0);

        deleteAccount(author);

        assertThat(recipes(recipe)).isZero();
        assertThat(queued(clip)).containsExactly("recipe-videos");
        assertThat(queued(poster)).containsExactly("recipe-videos");
        assertThat(queued(photo0)).containsExactly("recipe-photos");
        assertThat(queued(photo1)).containsExactly("recipe-photos");
        assertThat(queued(photoOnly)).containsExactly("recipe-photos");

        // nothing uses them any more, so the job deletes them
        Map<Long, String> labels = jdbc.queryForList(
                        "SELECT id, path FROM storage_cleanup WHERE path IN (?, ?, ?, ?, ?)",
                        clip, poster, photo0, photo1, photoOnly).stream()
                .collect(Collectors.toMap(r -> ((Number) r.get("id")).longValue(), r -> (String) r.get("path")));
        assertThat(inUse(labels).values()).hasSize(5).containsOnly(false);
    }

    /** The author's own delete and an admin's Remove delete the recipe row: its files are queued. Live-safe. */
    @Test
    void deletedRecipeQueuesItsFiles() {
        requireV23();
        UUID owner = existingUser();
        String ownClip = path(owner, "mp4");
        String ownPoster = path(owner, "jpg");
        String ownPhoto = path(owner, "jpg");
        UUID own = newRecipeWithVideo(owner, ownClip, ownPoster);
        addPhoto(own, ownPhoto, 0);
        jdbc.update("DELETE FROM recipes WHERE id = ?", own);
        assertThat(queued(ownClip)).containsExactly("recipe-videos");
        assertThat(queued(ownPoster)).containsExactly("recipe-videos");
        assertThat(queued(ownPhoto)).containsExactly("recipe-photos");

        // nothing uses them any more, so the job deletes them
        Map<Long, String> labels = jdbc.queryForList("SELECT id, path FROM storage_cleanup WHERE path IN (?, ?, ?)",
                        ownClip, ownPoster, ownPhoto).stream()
                .collect(Collectors.toMap(r -> ((Number) r.get("id")).longValue(), r -> (String) r.get("path")));
        assertThat(inUse(labels).values()).hasSize(3).containsOnly(false);
    }

    @Test
    void recipePhotoKeptWhenStillUsed() {
        UUID owner = existingUser();
        String used = path(owner, "jpg");
        addPhoto(newRecipe(owner), used, 0);
        String clip = path(owner, "mp4");
        String poster = path(owner, "jpg");
        newRecipeWithVideo(owner, clip, poster);
        String free = path(owner, "webp");

        Map<Long, String> fixtures = Map.of(
                enqueue("recipe-photos", used), "photo still in recipe_photos",
                enqueue("recipe-photos", free), "free photo",
                // a path used in another bucket does not count
                enqueue("avatars", used), "photo path under avatars",
                enqueue("recipe-photos", clip), "recipe clip under recipe-photos",
                enqueue("recipe-videos", used), "photo path under recipe-videos");

        assertThat(inUse(fixtures)).containsOnly(
                Map.entry("photo still in recipe_photos", true),
                Map.entry("free photo", false),
                Map.entry("photo path under avatars", false),
                Map.entry("recipe clip under recipe-photos", false),
                Map.entry("photo path under recipe-videos", false));
    }

    /**
     * RecipeService.update deletes every photo row of the recipe and inserts the kept ones again, in one
     * transaction: all of them are queued, the kept ones count as in use, and only the removed one is deleted.
     */
    @Test
    void editingARecipe_queuesItsPhotos_andOnlyTheRemovedOneIsFree() {
        requireV23();
        UUID owner = existingUser();
        UUID recipe = newRecipe(owner);
        String kept0 = path(owner, "jpg");
        String removed = path(owner, "jpg");
        String kept2 = path(owner, "png");
        addPhoto(recipe, kept0, 0);
        addPhoto(recipe, removed, 1);
        addPhoto(recipe, kept2, 2);

        jdbc.update("DELETE FROM recipe_photos WHERE recipe_id = ?", recipe);
        addPhoto(recipe, kept0, 0);
        addPhoto(recipe, kept2, 1);

        Map<Long, String> labels = jdbc.queryForList("SELECT id, path FROM storage_cleanup WHERE path IN (?, ?, ?)",
                        kept0, removed, kept2).stream()
                .collect(Collectors.toMap(r -> ((Number) r.get("id")).longValue(),
                        r -> r.get("path").equals(removed) ? "removed" : "kept " + r.get("path")));
        assertThat(labels).hasSize(3);
        assertThat(inUse(labels)).containsOnly(
                Map.entry("kept " + kept0, true),
                Map.entry("removed", false),
                Map.entry("kept " + kept2, true));
    }

    @Test
    void datasetRecipeUntouched() {
        LocalDatabase.assumeLocal(jdbc);
        requireV23();
        UUID dataset = UUID.randomUUID();
        // spoonacular_id is unique: a negative id no import ever uses
        int spoonacularId = -ThreadLocalRandom.current().nextInt(1, Integer.MAX_VALUE);
        jdbc.update("INSERT INTO recipes (id, user_id, source, spoonacular_id, title, image, status, ever_approved) "
                + "VALUES (?, NULL, 'spoonacular', ?, 'Dataset fixture', 'https://img.example.test/x.jpg', "
                + "'approved', true)", dataset, spoonacularId);
        int ownerless = count("SELECT count(*) FROM recipes WHERE user_id IS NULL");
        UUID author = newUser();
        UUID recipe = newRecipe(author);
        // someone's comment on the dataset recipe goes with their account; the recipe stays
        jdbc.update("INSERT INTO recipe_comments (recipe_id, user_id, body) VALUES (?, ?, 'Nice')", dataset, author);

        deleteAccount(author);

        assertThat(recipes(recipe)).isZero();
        assertThat(recipes(dataset)).isOne();
        assertThat(count("SELECT count(*) FROM recipes WHERE user_id IS NULL")).isEqualTo(ownerless);
        assertThat(queued("https://img.example.test/x.jpg")).isEmpty();
    }

    /**
     * Supabase Auth deletes as supabase_auth_admin, which has no rights on recipes or the queue. A throwaway role in
     * the same position (rights on users only, plus BYPASSRLS so its delete sees the row) deletes the account: the
     * deletion must succeed, the recipe go, and its files be queued. The role exists only inside the rolled-back
     * test transaction. LOCAL ONLY: role DDL and SET ROLE never run on the shared database.
     */
    @Test
    void aDeletingRoleWithNoRightsOnRecipesOrTheQueue_stillDeletesTheAccountAndItsRecipes_andQueuesTheFiles() {
        LocalDatabase.assumeLocal(jdbc);
        requireV23();
        UUID author = newUser();
        String clip = path(author, "mp4");
        String poster = path(author, "jpg");
        String photo = path(author, "jpg");
        UUID recipe = newRecipeWithVideo(author, clip, poster);
        addPhoto(recipe, photo, 0);
        String role = "plateful_recipes_test_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        jdbc.execute("CREATE ROLE " + role + " NOLOGIN BYPASSRLS");
        jdbc.execute("GRANT " + role + " TO CURRENT_USER WITH SET TRUE");
        jdbc.execute("GRANT USAGE ON SCHEMA public TO " + role);
        jdbc.execute("GRANT SELECT, DELETE ON public.users TO " + role);
        for (String table : List.of("public.recipes", "public.recipe_photos", "public.storage_cleanup")) {
            assertThat(jdbc.queryForObject("SELECT has_table_privilege(?, ?, 'SELECT') "
                    + "OR has_table_privilege(?, ?, 'INSERT') OR has_table_privilege(?, ?, 'DELETE')",
                    Boolean.class, role, table, role, table, role, table)).as(table).isFalse();
        }

        jdbc.execute("SET LOCAL ROLE " + role);
        jdbc.execute("SET LOCAL search_path = auth");
        jdbc.update("DELETE FROM public.users WHERE id = ?", author);
        jdbc.execute("RESET ROLE");
        jdbc.execute("SET LOCAL search_path = public");

        assertThat(count("SELECT count(*) FROM users WHERE id = ?", author)).isZero();
        assertThat(recipes(recipe)).isZero();
        assertThat(queued(clip)).containsExactly("recipe-videos");
        assertThat(queued(poster)).containsExactly("recipe-videos");
        assertThat(queued(photo)).containsExactly("recipe-photos");
    }

    /** Read-only catalog checks: live-safe. */
    @Test
    void theForeignKeyCascades_andTheQueueFunctionsRunAsTheirOwner_andAnonAndAuthenticatedCannotExecuteThem() {
        requireV23();
        assertThat(jdbc.queryForObject("SELECT pg_get_constraintdef(oid) FROM pg_constraint "
                + "WHERE conname = 'recipes_user_id_fkey' AND conrelid = 'public.recipes'::regclass", String.class))
                .contains("REFERENCES users(id)").contains("ON UPDATE CASCADE").contains("ON DELETE CASCADE");
        assertThat(jdbc.queryForObject("SELECT pg_get_constraintdef(oid) FROM pg_constraint "
                + "WHERE conname = 'recipes_reviewed_by_fkey' AND conrelid = 'public.recipes'::regclass", String.class))
                .contains("ON DELETE SET NULL");
        assertThat(jdbc.queryForList("SELECT tgname FROM pg_trigger WHERE NOT tgisinternal AND tgenabled = 'O' "
                + "AND tgname IN ('recipes_queue_files_after_delete', 'recipe_photos_queue_file_after_delete')",
                String.class)).hasSize(2);

        for (String function : List.of("public.queue_files_of_deleted_recipes()",
                "public.queue_deleted_recipe_photos()")) {
            String owner = jdbc.queryForObject("SELECT pg_get_userbyid(proowner) FROM pg_proc "
                    + "WHERE oid = ?::regprocedure", String.class, function);
            assertThat(jdbc.queryForObject("SELECT prosecdef FROM pg_proc WHERE oid = ?::regprocedure",
                    Boolean.class, function)).as(function).isTrue();
            assertThat(jdbc.queryForObject("SELECT array_to_string(proconfig, ',') FROM pg_proc "
                    + "WHERE oid = ?::regprocedure", String.class, function)).contains("search_path=public, pg_temp");
            // the definer bypasses RLS only as the tables' owner, and only when RLS is not forced
            List<String> notOwnedOrForced = jdbc.queryForList("""
                    SELECT c.relname FROM pg_class c
                    WHERE c.oid IN ('public.recipes'::regclass, 'public.recipe_photos'::regclass,
                                    'public.storage_cleanup'::regclass)
                      AND (pg_get_userbyid(c.relowner) <> ? OR c.relforcerowsecurity)
                    """, String.class, owner);
            assertThat(notOwnedOrForced).as(function).isEmpty();
            for (String role : List.of("anon", "authenticated")) {
                assertThat(jdbc.queryForObject("SELECT has_function_privilege(?, ?, 'EXECUTE')",
                        Boolean.class, role, function)).as(role + " on " + function).isFalse();
            }
        }
    }
}
