# Recipes go with the account: plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans. Steps use checkbox (`- [ ]`) syntax.

**Goal:** When an account is deleted, its recipes are deleted too, and every recipe's photos and video leave storage when the recipe goes (deleted by its author, removed by an admin, or deleted with the account).

**Why:** The user chose this on 7 December 2026 ("Delete their recipes") after seeing a deleted account's recipe files stay in storage. Until now recipes stayed with `user_id = null`, and no recipe delete ever removed its files. The Privacy page already promises "we delete your account data and your content".

**Architecture:** One migration, V23. The `recipes.user_id` foreign key becomes `ON DELETE CASCADE`. Two statement-level triggers queue the files of deleted recipes and deleted recipe photos in `storage_cleanup` (V21). The existing `StorageCleanupJob` deletes them every 5 minutes, after checking each file is no longer used.

**Tech:** Spring Boot 4 / Java 21 / Flyway on Supabase Postgres + Storage.

## Decisions

- **Existing rows are not touched.** V23 changes only what happens from now on. The two ownerless user recipes already in the database ("Testing recipe" and "Testing review queue") stay until the user decides separately.
- **What is deleted with an account:** the person's own recipes (rows where `user_id` is the deleted user). Everything that hangs off those recipes already cascades: ingredients, photos, ratings, comments, likes, saves, cookbook entries, nutrition estimates, reports and notifications. A post that linked one of those recipes keeps existing with `recipe_id = null` (unchanged FK).
- **Dataset recipes** (`user_id` null, imported) are not affected by account deletion.
- **Files queued on every recipe delete**, not only on account deletion. A single trigger path is simpler than a backend listener plus a trigger, and the job's in-use check keeps any file that is still referenced:
  - `recipes` AFTER DELETE: queue `video_path` and `video_poster_path` (bucket `recipe-videos`).
  - `recipe_photos` AFTER DELETE: queue `path` (bucket `recipe-photos`). Editing a recipe deletes and re-inserts its photo rows. The re-inserted paths count as in use, so they are kept. A photo the author removed while editing is deleted, which closes another existing leak.
- **The in-use check gains `recipe-photos`.** In `StorageCleanupRepository`, a `recipe-photos` file is in use while any `recipe_photos.path` equals it. Today an unknown bucket falls to `ELSE true`, meaning "keep forever".
- **Not in scope:**
  - Replacing a recipe's video while editing does not queue the old video.
  - Files left by recipes deleted before V23 are not cleaned up.

## Global constraints

- These are the same rules as the notifications plan.
- Read `.superpowers/sdd/2026-12-07-recipes-go-with-account/implementer-common.md` before anything else.
- V23 goes live on the shared Supabase database as soon as the user's dev backend restarts after the file lands, so it must be right the first time. A mistake is fixed with a V24; V23 is never edited.
- **Account deletion must never fail.** Supabase deletes accounts as `supabase_auth_admin`, which has no rights on public tables, and triggers reached through foreign-key cascades run as that role. So both trigger functions must:
  - be `SECURITY DEFINER`;
  - set `SET search_path = public, pg_temp`;
  - use schema-qualified names;
  - catch every exception and raise it only as a `WARNING`;
  - have `EXECUTE` revoked from `PUBLIC, anon, authenticated`.
  
  Copy the pattern in V21.
- Never run DDL or migration SQL against Supabase by hand.

## Task 1: V23, the in-use check and tests

**Files:**
- Create: `RecipeAppBackend/src/main/resources/db/migration/V23__recipes_go_with_account.sql`
- Modify: `repository/StorageCleanupRepository.java`, and the `Recipe` entity only if its `user` mapping needs it
- Tests: extend the existing StorageCleanup DbTest, or add one; add `RecipeAccountDeletionDbTest` if the existing tests cannot show the cascade

- [ ] **V23:**
  - Drop `recipes_user_id_fkey` and add it again as `FOREIGN KEY (user_id) REFERENCES public.users(id) ON UPDATE CASCADE ON DELETE CASCADE`.
  - Add two functions and two `AFTER DELETE ... REFERENCING OLD TABLE ... FOR EACH STATEMENT` triggers as described above, with a header comment in V21's style explaining why.
- [ ] **StorageCleanupRepository:** add the `recipe-photos` branch to the in-use check.
- [ ] **DbTests on the live database** (V23 is live only after the user restarts; skip with `Assumptions` while `to_regclass` or the new trigger is missing, and keep writes inside the rolled-back transaction):
  - `deletingUserDeletesTheirRecipes`: delete a fixture user's `users` row, and their recipe is gone.
  - `deletedRecipeQueuesItsFiles`: the video, poster and photo paths are in `storage_cleanup`.
  - `recipePhotoKeptWhenStillUsed`: the in-use check is true for a path still in `recipe_photos`.
  - `datasetRecipeUntouched`: a recipe with `user_id` null survives.
- [ ] **Local Postgres simulation**, the same as the notifications Task 1. Use a throwaway cluster from the PostgreSQL 18 binaries in a temp folder, apply V1..V23, and stub `auth.users` plus the roles `anon`, `authenticated` and `supabase_auth_admin`. Give `supabase_auth_admin` rights on `auth.users` only, then `SET ROLE supabase_auth_admin` and `DELETE FROM auth.users` for a user who owns a recipe with photos, a video, comments and a report.
  - Expected: the delete succeeds, and the recipe and its rows are gone.
  - Expected: `storage_cleanup` holds the recipe's files.
  - Repeat with EXECUTE on the functions revoked and with a forced failure inside the trigger. The delete must still succeed, with only a warning.
  - Delete the cluster afterwards. Report the exact commands and output.
- [ ] Dev log: a new `PART 30 — RECIPES GO WITH THE ACCOUNT` at the end of `docs/plateful-frontend-dev-log.txt`. It holds a short entry and these manual steps:
  1. Restart the dev backend so V23 applies.
  2. Create a throwaway account with a recipe that has a photo.
  3. Delete the account in Supabase.
  4. After about 5 minutes, check that the recipe is gone from the site and its files are gone from `recipe-photos` and `recipe-videos`.
- [ ] Commit with explicit paths.
