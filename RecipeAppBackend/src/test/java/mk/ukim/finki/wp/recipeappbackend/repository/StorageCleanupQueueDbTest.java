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

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase.Replace.NONE;

/**
 * Checks V21 against the real Postgres: deleting an account queues its profile photo and its posts' clips and
 * posters in storage_cleanup, a post deleted while its author stays queues nothing (the backend deletes those
 * files itself), and the deletion works for a role with no rights on posts or the queue (Supabase Auth deletes as
 * supabase_auth_admin; a throwaway role stands in for it, created inside the rolled-back test transaction). Also
 * checks the repository's queue read and remove. What V23 added (recipes deleted with the account, their files
 * queued) is checked in RecipeAccountDeletionDbTest.
 * <p>
 * The account-deletion tests are LOCAL ONLY (they skip unless the database is localhost or 127.0.0.1, see
 * {@link LocalDatabase}): they create users (auth.users and users), and one creates and grants a role and uses
 * SET ROLE, which must never happen on the shared Supabase database, even in a rolled-back transaction. The other
 * tests are live-safe: they use an existing person from public.users (skipping when there is none), never create
 * users or auth rows, and write only public rows.
 * <p>
 * Skips until the backend has applied V21 (Flyway is disabled here on purpose); once a history row exists it must
 * say success. Every write stays in the rolled-back test transaction, and no test assumes the queue is empty:
 * each looks only at its own fixture paths and rows.
 */
@Tag("db")
@EnabledIfEnvironmentVariable(named = "SUPABASE_DB_PASSWORD", matches = ".+")
@DataJpaTest
@AutoConfigureTestDatabase(replace = NONE)
@TestPropertySource(properties = "spring.flyway.enabled=false")
class StorageCleanupQueueDbTest {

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

    /** An existing person, read from public.users; skips the test when there is none. Never written to. */
    private UUID existingUser() {
        List<UUID> ids = jdbc.queryForList("SELECT id FROM users ORDER BY created_at, id LIMIT 1", UUID.class);
        assumeTrue(!ids.isEmpty(), "needs at least one existing user in public.users");
        return ids.get(0);
    }

    // LOCAL ONLY. users.id references auth.users(id), so a throwaway user needs a row in both.
    private UUID newUser(String avatarPath) {
        LocalDatabase.assumeLocal(jdbc);
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO auth.users (id) VALUES (?)", id);
        jdbc.update("INSERT INTO users (id, first_name, last_name, email, avatar_path) "
                + "VALUES (?, 'Cleanup', 'Fixture', ?, ?)", id, "cleanup-" + id + "@example.test", avatarPath);
        return id;
    }

    private static String path(UUID user, String ext) {
        return user + "/" + UUID.randomUUID() + "." + ext;
    }

    private UUID newPost(UUID user, String video, String poster) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO posts (id, user_id, video_path, video_poster_path, video_duration_seconds) "
                + "VALUES (?, ?, ?, ?, 10)", id, user, video, poster);
        return id;
    }

    private UUID newRecipeWithVideo(UUID user, String video, String poster) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO recipes (id, user_id, title, status, ever_approved, video_path, video_poster_path, "
                + "video_duration_seconds) VALUES (?, ?, 'Cleanup fixture', 'approved', true, ?, ?, 10)",
                id, user, video, poster);
        return id;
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

    private int users(UUID id) {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM users WHERE id = ?", Integer.class, id);
        return n == null ? 0 : n;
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

    @Test
    void deletingAnAccount_queuesItsProfilePhotoAndItsPostsClipsAndPosters() {
        LocalDatabase.assumeLocal(jdbc);
        String avatar = path(UUID.randomUUID(), "webp");
        UUID user = newUser(avatar);
        String clip1 = path(user, "mp4");
        String poster1 = path(user, "jpg");
        String clip2 = path(user, "webm");
        String poster2 = path(user, "jpg");
        newPost(user, clip1, poster1);
        newPost(user, clip2, poster2);

        deleteAccount(user);

        assertThat(users(user)).isZero();
        assertThat(queued(avatar)).containsExactly("avatars");
        for (String file : List.of(clip1, poster1, clip2, poster2)) {
            assertThat(queued(file)).as(file).containsExactly("recipe-videos");
        }
    }

    @Test
    void aPostDeletedWhileItsAuthorStays_queuesNothing() {
        UUID author = existingUser();
        String clip = path(author, "mp4");
        String poster = path(author, "jpg");
        UUID post = newPost(author, clip, poster);

        // the author's own delete and an admin's Remove delete the row; the backend deletes those files
        jdbc.update("DELETE FROM posts WHERE id = ?", post);
        assertThat(queued(clip)).isEmpty();
        assertThat(queued(poster)).isEmpty();
    }

    @Test
    void anAccountWithNoPhotoAndNoPostsLeft_isDeleted_andQueuesNothing() {
        LocalDatabase.assumeLocal(jdbc);
        UUID author = newUser(null);
        String clip = path(author, "mp4");
        String poster = path(author, "jpg");
        jdbc.update("DELETE FROM posts WHERE id = ?", newPost(author, clip, poster));

        // no photo and no posts left: the deletion succeeds and still queues none of those files
        deleteAccount(author);
        assertThat(users(author)).isZero();
        assertThat(queued(clip)).isEmpty();
        assertThat(queued(poster)).isEmpty();
    }

    @Test
    void theQueueFunctionsRunAsTheirOwner_whoOwnsTheTables_andAnonAndAuthenticatedCannotExecuteThem() {
        for (String function : List.of("public.queue_avatar_of_deleted_users()",
                "public.queue_files_of_posts_of_deleted_users()")) {
            String owner = jdbc.queryForObject("SELECT pg_get_userbyid(proowner) FROM pg_proc "
                    + "WHERE oid = ?::regprocedure", String.class, function);
            assertThat(jdbc.queryForObject("SELECT prosecdef FROM pg_proc WHERE oid = ?::regprocedure",
                    Boolean.class, function)).as(function).isTrue();
            assertThat(jdbc.queryForObject("SELECT array_to_string(proconfig, ',') FROM pg_proc "
                    + "WHERE oid = ?::regprocedure", String.class, function)).contains("search_path=public, pg_temp");
            // the definer bypasses RLS only as the tables' owner, and only when RLS is not forced
            List<String> notOwnedOrForced = jdbc.queryForList("""
                    SELECT c.relname FROM pg_class c
                    WHERE c.oid IN ('public.users'::regclass, 'public.posts'::regclass,
                                    'public.storage_cleanup'::regclass)
                      AND (pg_get_userbyid(c.relowner) <> ? OR c.relforcerowsecurity)
                    """, String.class, owner);
            assertThat(notOwnedOrForced).as(function).isEmpty();
            for (String role : List.of("anon", "authenticated")) {
                assertThat(jdbc.queryForObject("SELECT has_function_privilege(?, ?, 'EXECUTE')",
                        Boolean.class, role, function)).as(role + " on " + function).isFalse();
            }
        }
        // the queue is closed to the API roles: RLS on, no policy
        assertThat(jdbc.queryForObject("SELECT relrowsecurity FROM pg_class WHERE oid = 'public.storage_cleanup'::regclass",
                Boolean.class)).isTrue();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM pg_policies WHERE schemaname = 'public' "
                + "AND tablename = 'storage_cleanup'", Integer.class)).isZero();
    }

    /**
     * Supabase Auth deletes as supabase_auth_admin, which has no rights on posts or the queue, and a trigger queued
     * by a cascade runs as that outer role. A throwaway role in the same position (rights on users only, plus
     * BYPASSRLS so its delete sees the row) deletes the account: the deletion must succeed and the files be queued.
     * The role is created inside the rolled-back test transaction, so it never exists outside it. LOCAL ONLY: role
     * DDL and SET ROLE never run on the shared database.
     */
    @Test
    void aDeletingRoleWithNoRightsOnPostsOrTheQueue_stillDeletesTheAccount_andTheFilesAreQueued() {
        LocalDatabase.assumeLocal(jdbc);
        String avatar = path(UUID.randomUUID(), "jpg");
        UUID user = newUser(avatar);
        String clip = path(user, "mov");
        String poster = path(user, "jpg");
        newPost(user, clip, poster);
        String role = "plateful_cleanup_test_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        jdbc.execute("CREATE ROLE " + role + " NOLOGIN BYPASSRLS");
        jdbc.execute("GRANT " + role + " TO CURRENT_USER WITH SET TRUE");
        jdbc.execute("GRANT USAGE ON SCHEMA public TO " + role);
        jdbc.execute("GRANT SELECT, DELETE ON public.users TO " + role);
        for (String table : List.of("public.posts", "public.storage_cleanup")) {
            assertThat(jdbc.queryForObject("SELECT has_table_privilege(?, ?, 'SELECT') "
                    + "OR has_table_privilege(?, ?, 'INSERT')", Boolean.class, role, table, role, table))
                    .as(table).isFalse();
        }

        jdbc.execute("SET LOCAL ROLE " + role);
        jdbc.execute("SET LOCAL search_path = auth");
        jdbc.update("DELETE FROM public.users WHERE id = ?", user);
        jdbc.execute("RESET ROLE");
        jdbc.execute("SET LOCAL search_path = public");

        assertThat(users(user)).isZero();
        assertThat(queued(avatar)).containsExactly("avatars");
        assertThat(queued(clip)).containsExactly("recipe-videos");
        assertThat(queued(poster)).containsExactly("recipe-videos");
    }

    @Test
    void oldest_marksTheFilesThatARecipePostRecipePhotoOrProfileStillUses() {
        UUID owner = existingUser();
        String recipeClip = path(owner, "mp4");
        String recipePoster = path(owner, "jpg");
        UUID recipe = newRecipeWithVideo(owner, recipeClip, recipePoster);
        String recipePhoto = path(owner, "jpg");
        jdbc.update("INSERT INTO recipe_photos (recipe_id, path, position) VALUES (?, ?, 0)", recipe, recipePhoto);
        String postClip = path(owner, "mp4");
        String postPoster = path(owner, "jpg");
        newPost(owner, postClip, postPoster);
        // A profile photo in use: locally a fixture user's; on the shared database an existing person's photo, if
        // anyone has one (no user is created or changed there).
        String avatar;
        if (LocalDatabase.isLocal(LocalDatabase.url(jdbc))) {
            avatar = path(UUID.randomUUID(), "webp");
            newUser(avatar);
        } else {
            avatar = jdbc.queryForList("SELECT avatar_path FROM users WHERE avatar_path IS NOT NULL "
                    + "ORDER BY id LIMIT 1", String.class).stream().findFirst().orElse(null);
        }
        String freeClip = path(owner, "mp4");
        String freeAvatar = path(owner, "webp");
        String freePhoto = path(owner, "jpg");

        Map<Long, String> fixtures = new HashMap<>(Map.ofEntries(
                Map.entry(enqueue("recipe-videos", recipeClip), "recipe clip"),
                Map.entry(enqueue("recipe-videos", recipePoster), "recipe poster"),
                Map.entry(enqueue("recipe-videos", postClip), "post clip"),
                Map.entry(enqueue("recipe-videos", postPoster), "post poster"),
                Map.entry(enqueue("recipe-photos", recipePhoto), "recipe photo"),
                Map.entry(enqueue("recipe-videos", freeClip), "free clip"),
                Map.entry(enqueue("avatars", freeAvatar), "free avatar"),
                Map.entry(enqueue("recipe-photos", freePhoto), "free photo"),
                // a path used in another bucket does not count, and an unknown bucket is never deleted from
                Map.entry(enqueue("avatars", recipeClip), "recipe clip under avatars"),
                Map.entry(enqueue("recipe-photos", recipeClip), "recipe clip under recipe-photos"),
                Map.entry(enqueue("elsewhere", path(owner, "jpg")), "unknown bucket")));
        Map<String, Boolean> expected = new HashMap<>(Map.ofEntries(
                Map.entry("recipe clip", true),
                Map.entry("recipe poster", true),
                Map.entry("post clip", true),
                Map.entry("post poster", true),
                Map.entry("recipe photo", true),
                Map.entry("free clip", false),
                Map.entry("free avatar", false),
                Map.entry("free photo", false),
                Map.entry("recipe clip under avatars", false),
                Map.entry("recipe clip under recipe-photos", false),
                Map.entry("unknown bucket", true)));
        if (avatar != null) {
            fixtures.put(enqueue("avatars", avatar), "avatar");
            expected.put("avatar", true);
        }

        // a large limit, so the fixture rows are read whatever else is queued
        Map<String, Boolean> inUse = repository.oldest(100_000).stream()
                .filter(f -> fixtures.containsKey(f.id()))
                .collect(Collectors.toMap(f -> fixtures.get(f.id()), QueuedFile::inUse));

        assertThat(inUse).isEqualTo(expected);
    }

    @Test
    void oldest_readsInQueueOrderUpToTheLimit_andRemoveDeletesOnlyTheGivenRows() {
        UUID owner = UUID.randomUUID(); // only names the fixture paths
        long first = enqueue("avatars", path(owner, "webp"));
        long second = enqueue("recipe-videos", path(owner, "mp4"));
        long third = enqueue("recipe-videos", path(owner, "jpg"));

        List<QueuedFile> all = repository.oldest(100_000);
        List<Long> ids = all.stream().map(QueuedFile::id).toList();
        assertThat(ids).isSorted();
        assertThat(ids).containsSubsequence(first, second, third);
        Map<Long, QueuedFile> byId = all.stream().collect(Collectors.toMap(QueuedFile::id, Function.identity()));
        assertThat(byId.get(second).bucket()).isEqualTo("recipe-videos");
        assertThat(repository.oldest(1)).hasSize(1);

        repository.remove(List.of(first, third));

        List<Long> left = jdbc.queryForList("SELECT id FROM storage_cleanup WHERE id IN (?, ?, ?)", Long.class,
                first, second, third);
        assertThat(left).containsExactly(second);
        repository.remove(List.of());
    }
}
