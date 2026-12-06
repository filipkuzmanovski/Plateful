-- A deleted account leaves no files behind. Accounts are deleted in Supabase (auth.users), and the database
-- removes the person's rows on its own (auth.users -> users -> posts, ON DELETE CASCADE), so the backend never
-- sees it. These triggers write the storage paths of what went into storage_cleanup, and the backend's
-- StorageCleanupJob deletes those files from Supabase Storage and then the queue rows.
--
-- What is queued:
--   * a deleted user's profile photo (avatars bucket);
--   * the clip and poster of a post deleted because its author's users row is gone (recipe-videos bucket).
--     A post deleted while its author still exists (the author's own delete, an admin's Remove) is left out:
--     the backend already deletes those files itself after commit.
-- Recipes stay when their author goes (user_id is set to null), so their photos and videos are not queued.
-- The job checks again before deleting and keeps any queued file that a recipe, post or profile still uses.
--
-- Like V20: a trigger queued by a cascade from auth.users runs as the OUTER role (supabase_auth_admin), which
-- has no rights on public tables, so both functions are SECURITY DEFINER (run as their owner, the migration
-- role, who owns these tables; row level security is not forced), with search_path pinned and every name
-- schema-qualified. A failure to queue must never fail the account deletion: it is caught and only raised as
-- a WARNING, and the files then stay in storage.

CREATE TABLE public.storage_cleanup (
    id         BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    bucket     TEXT NOT NULL,
    path       TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
ALTER TABLE public.storage_cleanup ENABLE ROW LEVEL SECURITY;

CREATE FUNCTION public.queue_avatar_of_deleted_users()
    RETURNS trigger
    LANGUAGE plpgsql
    SECURITY DEFINER
    SET search_path = public, pg_temp
AS $$
BEGIN
    BEGIN
        INSERT INTO public.storage_cleanup (bucket, path)
        SELECT 'avatars', g.avatar_path
          FROM gone_users g
         WHERE g.avatar_path IS NOT NULL;
    EXCEPTION WHEN OTHERS THEN
        RAISE WARNING 'storage_cleanup: could not queue the profile photos of deleted users (%: %)',
            SQLSTATE, SQLERRM;
    END;
    RETURN NULL;
END;
$$;

CREATE FUNCTION public.queue_files_of_posts_of_deleted_users()
    RETURNS trigger
    LANGUAGE plpgsql
    SECURITY DEFINER
    SET search_path = public, pg_temp
AS $$
BEGIN
    BEGIN
        -- The cascade deletes the users row before it deletes the posts, so an author with no users row
        -- left is an author whose account went.
        INSERT INTO public.storage_cleanup (bucket, path)
        SELECT 'recipe-videos', f.path
          FROM gone_posts g
         CROSS JOIN LATERAL (VALUES (g.video_path), (g.video_poster_path)) AS f (path)
         WHERE f.path IS NOT NULL
           AND NOT EXISTS (SELECT 1 FROM public.users u WHERE u.id = g.user_id);
    EXCEPTION WHEN OTHERS THEN
        RAISE WARNING 'storage_cleanup: could not queue the files of deleted posts (%: %)',
            SQLSTATE, SQLERRM;
    END;
    RETURN NULL;
END;
$$;

REVOKE ALL ON FUNCTION public.queue_avatar_of_deleted_users() FROM PUBLIC, anon, authenticated;
REVOKE ALL ON FUNCTION public.queue_files_of_posts_of_deleted_users() FROM PUBLIC, anon, authenticated;

CREATE TRIGGER users_queue_avatar_after_delete
    AFTER DELETE ON public.users
    REFERENCING OLD TABLE AS gone_users
    FOR EACH STATEMENT
    EXECUTE FUNCTION public.queue_avatar_of_deleted_users();

CREATE TRIGGER posts_queue_files_after_delete
    AFTER DELETE ON public.posts
    REFERENCING OLD TABLE AS gone_posts
    FOR EACH STATEMENT
    EXECUTE FUNCTION public.queue_files_of_posts_of_deleted_users();
