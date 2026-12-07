-- A deleted account takes its recipes with it, and a deleted recipe leaves no files behind.
--
-- Until now a recipe stayed when its author's account went (recipes.user_id was set to null), and no recipe
-- delete ever removed its photos or video from storage. From now on:
--   * recipes.user_id is ON DELETE CASCADE: deleting the users row (auth.users -> users -> recipes) deletes the
--     person's own recipes, and everything hanging off them goes by its existing cascades (ingredients, photos,
--     ratings, comments, likes, saves, cookbook entries, nutrition estimates, reports, notifications). A post
--     that linked one of those recipes stays, with recipe_id set to null (that FK is unchanged). Dataset
--     recipes (user_id null) are not touched. Existing rows are not touched either: recipes already left
--     without an author stay until someone decides about them.
--   * every deleted recipe queues its clip and poster (recipe-videos bucket), and every deleted recipe photo
--     row queues its file (recipe-photos bucket), in storage_cleanup (V21). This covers the author's own
--     delete, an admin's Remove and the account cascade alike, and also a photo the author removed while
--     editing: an edit deletes all photo rows and inserts the kept ones again in the same transaction, so the
--     kept paths are queued too, but StorageCleanupJob checks each file again before deleting it and keeps
--     any path still in recipe_photos (or, for recipe-videos, still used by a recipe or post).
--
-- Like V20 and V21: on Supabase a trigger queued by a cascade from auth.users ran as the OUTER role
-- (supabase_auth_admin, V20), which has no rights on public tables, and a direct delete always fires it as the
-- deleting role, so both functions are SECURITY DEFINER (run as their owner, the migration role, who owns these
-- tables; row level security is not forced), with search_path pinned and every name schema-qualified. A failure
-- to queue must never fail the account deletion or the recipe delete: it is caught and only raised as a WARNING,
-- and the files then stay in storage.

ALTER TABLE public.recipes DROP CONSTRAINT recipes_user_id_fkey;
ALTER TABLE public.recipes
    ADD CONSTRAINT recipes_user_id_fkey
    FOREIGN KEY (user_id) REFERENCES public.users (id) ON UPDATE CASCADE ON DELETE CASCADE;

CREATE FUNCTION public.queue_files_of_deleted_recipes()
    RETURNS trigger
    LANGUAGE plpgsql
    SECURITY DEFINER
    SET search_path = public, pg_temp
AS $$
BEGIN
    BEGIN
        -- recipes.image is not queued: for user recipes it is the public URL of photo 0 or of the poster
        -- (queued here or by the photo trigger), and for dataset recipes an external URL.
        INSERT INTO public.storage_cleanup (bucket, path)
        SELECT 'recipe-videos', f.path
          FROM gone_recipes g
         CROSS JOIN LATERAL (VALUES (g.video_path), (g.video_poster_path)) AS f (path)
         WHERE f.path IS NOT NULL;
    EXCEPTION WHEN OTHERS THEN
        RAISE WARNING 'storage_cleanup: could not queue the files of deleted recipes (%: %)',
            SQLSTATE, SQLERRM;
    END;
    RETURN NULL;
END;
$$;

CREATE FUNCTION public.queue_deleted_recipe_photos()
    RETURNS trigger
    LANGUAGE plpgsql
    SECURITY DEFINER
    SET search_path = public, pg_temp
AS $$
BEGIN
    BEGIN
        INSERT INTO public.storage_cleanup (bucket, path)
        SELECT 'recipe-photos', g.path
          FROM gone_photos g
         WHERE g.path IS NOT NULL;
    EXCEPTION WHEN OTHERS THEN
        RAISE WARNING 'storage_cleanup: could not queue the deleted recipe photos (%: %)',
            SQLSTATE, SQLERRM;
    END;
    RETURN NULL;
END;
$$;

REVOKE ALL ON FUNCTION public.queue_files_of_deleted_recipes() FROM PUBLIC, anon, authenticated;
REVOKE ALL ON FUNCTION public.queue_deleted_recipe_photos() FROM PUBLIC, anon, authenticated;

CREATE TRIGGER recipes_queue_files_after_delete
    AFTER DELETE ON public.recipes
    REFERENCING OLD TABLE AS gone_recipes
    FOR EACH STATEMENT
    EXECUTE FUNCTION public.queue_files_of_deleted_recipes();

CREATE TRIGGER recipe_photos_queue_file_after_delete
    AFTER DELETE ON public.recipe_photos
    REFERENCING OLD TABLE AS gone_photos
    FOR EACH STATEMENT
    EXECUTE FUNCTION public.queue_deleted_recipe_photos();
