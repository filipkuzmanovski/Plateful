# Notifications Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Tell people when someone follows them, comments on their post or recipe, likes or rates their work, or likes their comment: a bell with an unread count in the header and a `/notifications` page.

**Architecture:** A `notifications` table (Flyway V22) written by a listener that runs after the action's transaction commits, so a failed write can never fail the action. Likes and ratings on the same target update one grouped row. A read API filters by blocks and hidden comments at read time. The frontend polls the unread count every 60 seconds.

**Tech Stack:** Spring Boot 4 / Java 21 / Hibernate 7 / Flyway on Supabase Postgres; React 19, TypeScript, Vite, TanStack Query 5, Vitest, MSW.

**Spec:** `docs/superpowers/specs/2026-12-06-notifications-design.md`. Every choice the spec leaves to the builder is made below.

## Global Constraints

- Backend: `export JAVA_HOME="$USERPROFILE/.jdks/ms-21.0.9"`, run from `RecipeAppBackend/`: `./mvnw -q test -Dtest=<Classes>`. **Never unfiltered.** Read counts from `target/surefire-reports` after clearing it.
- Before any backend compile run the spoonacular check in `docs/ai-features-handoff.md` section 6; if it prints `True`, stop.
- DbTests: exactly the annotations of `RecipeCuisineQueryDbTest` (`@Tag("db")`, `@EnabledIfEnvironmentVariable(named = "SUPABASE_DB_PASSWORD", matches = ".+")`, `@DataJpaTest`, `@AutoConfigureTestDatabase(replace = NONE)`, `@TestPropertySource(properties = "spring.flyway.enabled=false")`), no `@Import`, writes only inside the rolled-back transaction, never assume live tables are empty or full. Never print the password.
- **Migrations go live at once:** the user's dev backend runs from this folder and applies a new Flyway file as soon as it lands. V22 must be right the first time; a mistake is fixed by a new migration (V23), never by editing V22. Never apply migration SQL by hand. A DbTest that needs V22 skips itself (JUnit `Assumptions`) while the table does not exist.
- V22 creates no trigger. If any task ever needs one: `SECURITY DEFINER`, `SET search_path = public, pg_temp`, schema-qualified names, `EXECUTE` revoked from `PUBLIC, anon, authenticated` (Supabase deletes accounts as `supabase_auth_admin`).
- The `notifications` table has row level security enabled and no policies.
- Writing a notification never makes the action fail and never runs for your own action on your own thing.
- No public JSON answer contains `firstName` or `lastName`.
- Placeholder for a null username: "Plateful cook", initial "P".
- Admins are exempt from blocks everywhere else (`Blocks.between`, `Blocks.viewerForQueries`); notifications are the exception: the block filters here apply to admins too, so use `BlockRepository.existsBetween` / a raw NOT EXISTS, not `Blocks`.
- No emojis in the UI (`expectNoEmoji()` from `src/test/noEmoji.ts` in every new screen test).
- Frontend: from `recipe-app-frontend/`, `npx vitest run <files>`; `npx tsc -b` before committing.
- Stage explicit paths only. Commit messages end with `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.
- Never put the service-role key in the frontend. Never edit `.idea/`.
- `recipe-app-frontend/src/content/site.ts`, `recipe-app-frontend/src/features/ai/cook.test.tsx` and `tools/dataset/README.md` carry the user's own uncommitted edits. Never stage or change them. (So `legalLastUpdated` is not bumped; the user is told.)
- Each task adds its own short entry to a new dev log section `PART 29 — NOTIFICATIONS` at the end of `docs/plateful-frontend-dev-log.txt` (Task 1 creates the heading in the style of `PART 28 — SOCIAL POLISH`).

## Review Focus

- Like, unlike, like again (or a fast double-click) on the same post: still one notification row, count unchanged, no error for the liker. (Task 2 test `likeUnlikeLikeKeepsOneRow`.)
- Two different people liking the same post at the same moment: both succeed and the row ends with count 2, never a unique-index error reaching the liker. (Task 1 writer upserts with `ON CONFLICT`; Task 1 test `concurrentBumpsUpsert` exercises the conflict path by inserting twice.)
- A person without a username opens the app: the bell's count call answers 200 (reads are not guarded), so nothing loops on 403. (Task 3 test `unreadCountWithoutUsername`.)
- The author deletes a comment that produced a notification: the notification is gone (FK cascade) and the page does not 404 on it. (Task 1 DbTest `deletingCommentRemovesNotification`.)
- Someone liked your post, then you blocked them: their grouped row disappears from the list and the count, also for an admin recipient. (Task 3 tests `blockedLatestActorHidden`, `adminRecipientAlsoFiltered`.)

---

### Task 1: Table, entity and writer

**Files:**
- Create: `RecipeAppBackend/src/main/resources/db/migration/V22__notifications.sql`
- Create: `model/entities/Notification.java`, `model/enums/NotificationType.java` (or next to the entity if there is no enums package), `repository/NotificationRepository.java`, `notification/NotificationWriter.java`
- Test: `notification/NotificationWriterDbTest.java`
- Modify: `docs/plateful-frontend-dev-log.txt` (PART 29 heading + entry)

(Java paths are under `RecipeAppBackend/src/main/java/mk/ukim/finki/wp/recipeappbackend/` and the matching test folder.)

**V22 table `notifications`:**
- `id uuid primary key default gen_random_uuid()`
- `recipient_id uuid not null references users(id) on delete cascade`
- `type varchar(20) not null check (type in ('FOLLOW','POST_COMMENT','RECIPE_COMMENT','POST_LIKE','RECIPE_LIKE','RECIPE_RATING','COMMENT_LIKE'))`
- `actor_id uuid not null references users(id) on delete cascade` (the latest actor)
- `actor_count int not null default 1 check (actor_count >= 1)`
- `post_id uuid references posts(id) on delete cascade`, `recipe_id uuid references recipes(id) on delete cascade`, `comment_id uuid references recipe_comments(id) on delete cascade`
- `created_at timestamptz not null default now()`, `read_at timestamptz`
- Index `(recipient_id, created_at desc)`; partial unique index for grouping: `unique (recipient_id, type, coalesce(post_id, recipe_id, comment_id)) where type in ('POST_LIKE','RECIPE_LIKE','RECIPE_RATING','COMMENT_LIKE')`
- Index `(created_at)` for retention. `ALTER TABLE notifications ENABLE ROW LEVEL SECURITY;` No policies, no trigger.

**Interfaces:**
- Produces: `enum NotificationType { FOLLOW, POST_COMMENT, RECIPE_COMMENT, POST_LIKE, RECIPE_LIKE, RECIPE_RATING, COMMENT_LIKE }` with `boolean grouped()`.
- Produces: `NotificationWriter` (Spring `@Component`) with
  - `void single(UUID recipientId, NotificationType type, UUID actorId, UUID postId, UUID recipeId, UUID commentId)` — inserts one row (FOLLOW, *_COMMENT).
  - `void grouped(UUID recipientId, NotificationType type, UUID actorId, UUID targetId)` — one native `INSERT … ON CONFLICT (…) WHERE … DO UPDATE` statement: on conflict sets `actor_id`, `created_at = now()`, `read_at = null`, `actor_count` = the distinct count recomputed from the source table (`post_likes` by post, `recipe_likes` by recipe, `recipe_ratings` by recipe, `comment_reactions` by comment where `is_like`), excluding the recipient, minimum 1. If the existing row's `actor_id` already equals the new actor, it does nothing (no bump, stays read). Distinct counting choice: recomputed from the source tables at bump time (stated in the report).
  - Both are no-ops when `recipientId` is null or equals `actorId`.
- `NotificationRepository extends JpaRepository<Notification, UUID>`; read queries come in Task 3.

- [ ] **Step 1:** DbTest (skips via `Assumptions` when `to_regclass('public.notifications')` is null) with tests: `singleInsertsRow`, `selfActionWritesNothing`, `groupedTwoActorsOneRowCountTwo` (insert two real `post_likes` rows for two existing users in the rolled-back transaction, call `grouped` for each: one row, `actor_count = 2`, `actor_id` = the second), `sameActorAgainNoBump` (row read, same actor → `read_at` unchanged), `concurrentBumpsUpsert` (two `grouped` calls for different actors leave one row), `deletingCommentRemovesNotification`.
- [ ] **Step 2:** Run, see them skip (V22 not live yet) or fail; write V22, entity, enum, repository, writer.
- [ ] **Step 3:** Run the DbTest. While V22 is not live they skip: say so in the report; the controller verifies them after the dev backend has applied V22 (the file going live is expected).
- [ ] **Step 4:** Dev log PART 29 heading + entry. Commit.

### Task 2: Events from the actions

**Files:**
- Create: `notification/NotificationEvent.java` (record), `notification/NotificationListener.java`
- Modify: `service/FollowService.java`, `service/CommentService.java` (`add`, `addToPost`), `service/PostEngagementService.java` (`like`), `service/LikeService.java` (`like`), `service/RatingService.java` (`rate`), `service/ReactionService.java` (`react`)
- Test: `notification/NotificationListenerTest.java` (Mockito), and additions to each service's existing unit test

**Interfaces:**
- Consumes: `NotificationWriter.single/grouped`, `NotificationType` (Task 1).
- Produces: `record NotificationEvent(UUID recipientId, NotificationType type, UUID actorId, UUID postId, UUID recipeId, UUID commentId)`.

Rules:
- Each service publishes with `ApplicationEventPublisher` inside its transaction, only when the action really created something new: a new follow, a new comment (top-level or reply; the recipient is the post author or recipe owner), a new post like, a new recipe like, a **first** rating by that person on that recipe (changing a rating publishes nothing), a comment reaction that becomes a like (new like, or dislike switched to like; a dislike publishes nothing).
- Skip when the recipient is null (dataset recipes have no owner) or is the actor.
- `NotificationListener`: `@TransactionalEventListener(phase = AFTER_COMMIT)` plus `@Transactional(propagation = REQUIRES_NEW)`; drops the event when `blockRepository.existsBetween(recipient, actor)` (no admin exemption); routes to `single` or `grouped` by `type.grouped()` (target id = post, recipe or comment id); catches every exception and logs it at WARN with the type and ids only. Never rethrows.

- [ ] **Step 1:** Listener tests: `routesGroupedTypes`, `routesSingleTypes`, `skipsWhenBlocked`, `skipsSelf`, `writerFailureIsSwallowed` (writer throws → no exception out).
- [ ] **Step 2:** Service tests (one per service, using its existing test class): the event is published with the right recipient, type and ids; not published for self, for an owner-less recipe, for a dislike, for a rating update, for a repeated like that changes nothing. `likeUnlikeLikeKeepsOneRow` lives in the Task 1 DbTest style if a service test cannot show it; otherwise assert the writer is called and rely on `sameActorAgainNoBump`.
- [ ] **Step 3:** Implement; run all touched test classes; dev log entry; commit.

### Task 3: Read API, filters and retention

**Files:**
- Create: `controller/NotificationController.java`, `notification/NotificationService.java`, `notification/NotificationRetentionJob.java`, DTO records `NotificationDto`, `NotificationActorDto`, `NotificationTargetDto`, `UnreadCountDto`, `MarkReadRequest`
- Modify: `repository/NotificationRepository.java`, `config/SecurityConfig.java` if `/api/notifications/**` needs a rule (signed in only)
- Test: `NotificationControllerTest` (WebMvc, like the other controller tests), `NotificationQueryDbTest` (skips without V22), `NotificationRetentionJobTest`

**Interfaces:**
- Consumes: Task 1 table and entity.
- Produces (frontend relies on these exact shapes):
  - `GET /api/notifications?page=0` → `{ items: NotificationDto[], hasMore: boolean }`, 20 per page, newest first (`created_at desc, id desc`).
  - `NotificationDto { id, type, createdAt, read, actor: { id, username, avatarUrl }, othersCount, target: { kind: 'USER'|'POST'|'RECIPE', id, title?, commentId?, excerpt? } }`. `othersCount = actor_count - 1`. FOLLOW → kind `USER`, id = actor id. POST_* → `POST`, post id. RECIPE_* → `RECIPE`, recipe id, `title` = recipe title. COMMENT_LIKE → kind `POST` or `RECIPE` from the comment's `post_id`/`recipe_id`, plus `commentId`. *_COMMENT → plus `commentId` and `excerpt` = first 80 characters of the comment text (trimmed, "…" appended when cut). `username` may be null.
  - `GET /api/notifications/unread-count` → `{ count }`.
  - `POST /api/notifications/read` body `{ upTo: ISO instant }` → 204; sets `read_at = now()` on the caller's rows with `read_at is null and created_at <= upTo`.
- All three are signed-in only (401 otherwise) and **not** behind `UsernameGuard`.

Filters (list and count, every viewer including admins): leave out rows whose `actor_id` is in a block with the recipient either way (NOT EXISTS on `blocks`), and rows whose `comment_id` points at a comment with `hidden_at is not null`. Only the caller's own rows, ever.

Retention: `NotificationRetentionJob` `@Scheduled(initialDelay = 120_000, fixedDelay = 86_400_000)` deletes rows with `created_at < now() - interval '90 days'`; logs the count at INFO; catches and logs failures.

- [ ] **Step 1:** Controller tests: `listRequiresSignIn` (401), `listShape` (JSON fields exactly as above, no `firstName`/`lastName`), `unreadCountWithoutUsername` (200 for a person with null username), `markReadReturns204`, `markReadNeedsUpTo` (400 without it).
- [ ] **Step 2:** DbTest: `onlyOwnRows`, `blockedLatestActorHidden` (both block directions), `adminRecipientAlsoFiltered`, `hiddenCommentHidden`, `paging20AndHasMore`, `markReadUpToLeavesNewerUnread`, `unreadCountMatchesFilters`.
- [ ] **Step 3:** Retention test (repository mocked or DbTest): rows older than 90 days deleted, newer kept.
- [ ] **Step 4:** Implement; run the three classes; dev log entry; commit.

### Task 4: Bell in the header

**Files:**
- Create: `recipe-app-frontend/src/api/notifications.ts`, `recipe-app-frontend/src/features/notifications/useUnreadCount.ts`
- Modify: `recipe-app-frontend/src/components/AppShell.tsx` (`CountBadge` gains the "9+" cap), MSW handlers in `src/test/` for the three endpoints
- Test: `recipe-app-frontend/src/components/appShell.test.tsx`

**Interfaces:**
- Consumes: Task 3 endpoints.
- Produces: `getNotifications(page: number): Promise<{ items: Notification[]; hasMore: boolean }>`, `getUnreadCount(): Promise<number>`, `markNotificationsRead(upTo: string): Promise<void>`, TS types `Notification`, `NotificationType`; query keys `['notifications', 'unread']` and `['notifications', 'list']`; `useUnreadCount(): number` (`refetchInterval: 60_000`, `refetchIntervalInBackground: false`, `refetchOnWindowFocus: true`, `retry: false`, enabled only when auth status is `ready` with a profile).

UI: a link to `/notifications` with the lucide `Bell` icon, left of the profile menu on desktop, accessible name "Notifications" or "Notifications, 3 unread"; `CountBadge` shows the count, "9+" above 9 (the Reports badge gets the same cap). On phones, a "Notifications" item with the badge in the user menu, like Reports. Hidden when signed out.

- [ ] **Step 1:** Tests: `bellHiddenSignedOut`, `bellShowsUnreadCount` ("Notifications, 3 unread"), `bellNoBadgeAtZero` (name "Notifications"), `badgeCapsAtNinePlus` (12 → "9+"), `phoneMenuHasNotifications`, `expectNoEmoji()`.
- [ ] **Step 2:** Implement; run; `npx tsc -b`; dev log entry; commit.

### Task 5: Notifications page

**Files:**
- Create: `recipe-app-frontend/src/features/notifications/NotificationsPage.tsx`, `NotificationItem.tsx`, `notificationText.ts`
- Modify: `recipe-app-frontend/src/AppRoutes.tsx` (`/notifications` inside `ProtectedRoute`)
- Test: `recipe-app-frontend/src/features/notifications/notifications.test.tsx`, `notificationText.test.ts`

**Interfaces:**
- Consumes: Task 4 api functions, types and query keys.

Behaviour:
- Heading "Notifications". Each row: actor avatar (initial fallback, "P" for null), text, relative time in the app's existing relative-time style, unread dot plus tinted background when `read` is false. The whole row links to its target.
- Text (exact copy; `@name` is the username or "Plateful cook"; `and N others` only when `othersCount > 0`, "1 other" singular):
  - FOLLOW "@ana followed you"
  - POST_COMMENT "@ana commented on your post: {excerpt}"
  - RECIPE_COMMENT "@ana commented on your recipe {title}: {excerpt}"
  - POST_LIKE "@ana liked your post" / "@ana and 3 others liked your post"
  - RECIPE_LIKE "@ana liked your recipe {title}" / "@ana and 3 others liked your recipe {title}"
  - RECIPE_RATING "@ana rated your recipe {title}" / "@ana and 3 others rated your recipe {title}"
  - COMMENT_LIKE "@ana liked your comment" / "@ana and 3 others liked your comment"
- Links: USER → `/users/{id}` (or `/me` for yourself); POST → `/posts/{id}`, plus `?comment={commentId}` when present; RECIPE → `/recipes/{id}`, plus `?comment={commentId}`.
- "Load more" fetches the next page while `hasMore` (useInfiniteQuery).
- After the first page loads with items, call `markNotificationsRead(items[0].createdAt)` once, then set the unread-count cache to 0. Rows keep their unread look until the page is left.
- Empty state: "Nothing yet. When people follow you or like, rate or comment on your posts and recipes, it shows up here."
- Error state with Retry, like the feed.

- [ ] **Step 1:** `notificationText.test.ts`: every type, singular "1 other", plural, null username.
- [ ] **Step 2:** Page tests: `listsItemsWithLinks` (post comment link has `?comment=`), `marksReadOnce` (MSW sees one POST with the first item's `createdAt`), `loadMoreFetchesPage1`, `emptyState`, `errorRetry`, `unreadDotOnlyOnUnread`, `expectNoEmoji()`.
- [ ] **Step 3:** Implement; run; `npx tsc -b`; dev log entry; commit.

### Task 6: Privacy paragraph and manual steps

**Files:**
- Modify: the Privacy page source (find it under `recipe-app-frontend/src/features/content/`) and its test; `docs/plateful-frontend-dev-log.txt`

- Privacy gains: "Notifications. When you follow someone, or like, rate or comment on their posts, recipes or comments, they get a notification showing your username and photo. Saves are never notified. Notifications are deleted after 90 days." Test asserts the text. Do not touch `site.ts`.
- Dev log PART 29 ends with numbered manual steps: restart the dev backend so V22 applies (if it has not already); with two accounts, follow, comment on a post and a recipe, like a post, recipe and comment, rate a recipe, and check each appears with the right link; like with a third account and check "and 1 other"; block the liker and check the row disappears; check the badge clears after opening the page.
- [ ] Run the content tests; commit.
