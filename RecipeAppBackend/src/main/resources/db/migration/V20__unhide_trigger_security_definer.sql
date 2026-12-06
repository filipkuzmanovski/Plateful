-- V19's trigger function ran as the role doing the delete. Its header said a cascade runs as the table owner;
-- that holds for the cascade's own DELETE, but the AFTER triggers that DELETE queues fire as the OUTER role.
-- Supabase Auth deletes accounts as supabase_auth_admin, which has no rights on recipes, posts, recipe_comments
-- or content_reports, so with V19 an account deletion failed with "permission denied for table recipes".
--
-- SECURITY DEFINER makes the function run as its owner (the migration role), who owns those tables, whose
-- row level security is not forced, so it reads and updates them whoever deletes. search_path is already
-- pinned (public, pg_temp) by V19 and every name in the body is schema-qualified. Trigger functions cannot be
-- called directly, and firing a trigger does not check EXECUTE; the grants are dropped anyway so the API roles
-- have nothing to call.
ALTER FUNCTION public.unhide_items_without_open_reports() SECURITY DEFINER;
REVOKE ALL ON FUNCTION public.unhide_items_without_open_reports() FROM PUBLIC, anon, authenticated;
