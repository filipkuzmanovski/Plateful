# Follows, Profiles and Blocking Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Usernames and profile photos replace real names in public, people can follow each other and watch a Following feed, and anyone can block anyone.

**Architecture:** Migration V17 adds `users.username`/`avatar_path`, `follows`, `blocks`, `retired_usernames` and a profile target on `content_reports`. Every public DTO switches from first/last name to `UserDisplayDto(id, username, avatarUrl)`. Blocking is a `NOT EXISTS` on `blocks` inside each listing query (native and JPQL) plus a check in the visibility guards; admins are exempt. The Following feed is the existing `feedPage` query with one extra optional condition.

**Tech Stack:** Spring Boot 4, Java 21, Hibernate 7, Flyway, Supabase Postgres + Storage; React 19, TypeScript, Vite, Tailwind, TanStack Query, Vitest, MSW.

**Spec:** `docs/superpowers/specs/2026-12-03-follows-profiles-and-blocking-design.md`

## Global Constraints

- Backend: `export JAVA_HOME="$USERPROFILE/.jdks/ms-21.0.9"`, run from `RecipeAppBackend/`: `./mvnw -q test -Dtest=<Classes>`. **Never unfiltered.** Read counts from `target/surefire-reports` after clearing it.
- Before any backend compile run the spoonacular check in `docs/ai-features-handoff.md` section 6; if it prints `True`, stop.
- DbTests: exactly the annotations of `RecipeCuisineQueryDbTest` (`@Tag("db")`, `@EnabledIfEnvironmentVariable(named = "SUPABASE_DB_PASSWORD", matches = ".+")`, `@DataJpaTest`, `@AutoConfigureTestDatabase(replace = NONE)`, `@TestPropertySource(properties = "spring.flyway.enabled=false")`), no `@Import`, writes only inside the rolled-back transaction, never assume live tables are empty or full. Export the password as in the handoff doc, never print it.
- Flyway is disabled in DbTests: V17 reaches the live database only when the user restarts the backend after Task 1. Never apply migration SQL by hand.
- Frontend: from `recipe-app-frontend/`, `npx vitest run <files>`; at the end `npx vitest run` and `npm run build`.
- No emojis in the UI (`expectNoEmoji()` from `src/test/noEmoji.ts` in every new screen test).
- No public JSON answer contains `firstName` or `lastName`.
- Username: `^[a-z0-9._]{3,20}$`, not starting/ending with `.`, no `..`, lower-cased on input. Reserved: `admin, administrator, plateful, support, help, moderator, mod, staff, official, system, null, undefined, me`.
- Placeholder for a null username: "Plateful cook", initial "P".
- Copy is exact where the spec gives it.
- Stage explicit paths only. Commit messages end with `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.
- Never put the service-role key in the frontend. Never edit `.idea/`.
- `recipe-app-frontend/src/content/site.ts`, `src/features/ai/cook.test.tsx` and `tools/dataset/README.md` carry the user's own uncommitted edits. Never stage them; in Task 16 change only `legalLastUpdated` in `site.ts` and leave the file unstaged, telling the user.

## Review Focus

1. A follow or comment request racing a block (block committed between the check and the insert): the block's transaction deletes follows, and `FollowService.follow` re-checks the block inside its transaction after locking the pair, so no follow survives a block. Test in Task 6.
2. A username differing only in case ("Ana" vs "ana") or with surrounding spaces: treated as the same name, never two rows. Test in Task 2.
3. An admin who is blocked by a reported person opens that person's post, comment list and profile from the queue: all load. Test in Task 7.
4. A person with `username` null appearing in every public list (comments, ratings, reactions, feed, recipe credit): JSON has `username: null` and no real name; the UI shows "Plateful cook". Tests in Tasks 3 and 11.
5. An avatar path pointing at another person's folder, another bucket, `..`, or a file that is not in storage: refused with 400 `invalid_avatar`. Test in Task 4.

---

## File Structure

Backend (`RecipeAppBackend/src/main/java/mk/ukim/finki/wp/recipeappbackend/`):
- `resources/db/migration/V17__follows_profiles_and_blocking.sql` (new)
- `model/entities/User.java` (username, avatarPath), `Follow.java`, `FollowId.java`, `Block.java`, `BlockId.java`, `RetiredUsername.java` (new), `ContentReport.java` (reportedUserId, snapshot fields)
- `repository/FollowRepository.java`, `BlockRepository.java`, `RetiredUsernameRepository.java` (new); `UserRepository.java`, `PostRepository.java`, `RecipeCommentRepository.java`, `RecipeRatingRepository.java`, `CommentReactionRepository.java`, `PostSaveRepository.java`, `ContentReportRepository.java`, `StorageUsageRepository.java`
- `profile/UsernameRules.java`, `profile/AvatarPaths.java`, `profile/UsernameGuard.java` (new package)
- `service/FollowService.java`, `BlockService.java`, `AvatarService.java`, `Blocks.java` (new); `UserService.java`, `PostService.java`, `FeedService.java`, `CommentService.java`, `RatingService.java`, `ReactionService.java`, `PostEngagementService.java`, `PostVisibility.java`, `ReportService.java`, `AdminReportService.java`, `AdminModerationService.java`, `RecipeService.java`, `CookbookService.java`
- `controller/FollowController.java`, `BlockController.java` (new); `UserController.java`, `PostController.java`, `AdminReportController.java`, `AdminModerationController.java`
- `model/displayDTO/UserDisplayDto.java`, `MyProfileDto.java`, `ProfileDto.java` (new), `PostDto.java`, `ReportedItemDto.java`, `UsernameAvailabilityDto.java` (new); `model/createDTO/UserCreateDto.java`, `ReportCreateDto.java`, `AvatarSetDto.java` (new)
- `storage/PostFileDeleter.java` → takes a bucket; `storage/AvatarFilesListener.java` (new), `service/AvatarFileDeletedEvent.java` (new)
- `exception/UsernameRequiredException.java`, `InvalidUsernameException.java`, `InvalidAvatarException.java` (new), `GlobalExceptionHandler.java`
- `mail/RemovalEmails.java`, `RemovalEmailListener.java`, `service/ProfileActionedEvent.java` (new)
- `config/SecurityConfig.java`
- `docs/supabase/avatars-storage.sql` (new)

Frontend (`recipe-app-frontend/src/`):
- `lib/types.ts`, `api/users.ts`, `api/follows.ts` (new), `api/posts.ts`, `api/reports.ts`, `api/admin.ts`
- `auth/AuthProvider.tsx`, `auth/ProtectedRoute.tsx`, `components/AppShell.tsx`
- `features/profile/UserBadge.tsx` (new: avatar + @username or placeholder), `Avatar.tsx` (new), `UsernameField.tsx` (new), `ChooseUsernamePage.tsx` (new), `CompleteProfilePage.tsx`, `ProfileHeader.tsx`, `PublicProfilePage.tsx`, `MyProfilePage.tsx`, `FollowListPage.tsx` (new), `FollowButton.tsx` (new), `BlockDialog.tsx` (new), `ProfileSettings.tsx` (new), `BlockedList.tsx` (new), `AvatarPicker.tsx` + `cropAvatar.ts` (new)
- `features/feed/FeedPage.tsx`, `useFeed.ts`, `FeedItem.tsx`, `FeedActions.tsx`
- `features/recipe/RecipeCredit.tsx`, `CommentsSection.tsx` (+ ratings and reactions lists), `features/cookbooks/CookbooksPanel.tsx`
- `features/admin/` reports queue item for profiles
- `features/content/PrivacyPage.tsx`, `TermsPage.tsx`, `content/site.ts`
- `AppRoutes.tsx`

---

### Task 1: V17 schema, entities and repositories

**Files:**
- Create: `RecipeAppBackend/src/main/resources/db/migration/V17__follows_profiles_and_blocking.sql`, entities `Follow`, `FollowId`, `Block`, `BlockId`, `RetiredUsername`, repositories `FollowRepository`, `BlockRepository`, `RetiredUsernameRepository`, `docs/supabase/avatars-storage.sql`
- Modify: `User.java`, `ContentReport.java`
- Test: `repository/FollowsSchemaDbTest.java`

**Interfaces:**
- Produces: `User.getUsername()/setUsername(String)`, `getAvatarPath()/setAvatarPath(String)`; `ContentReport.reportedUserId`, `reportedUsername`, `reportedAvatarPath` (UUID, String, String); `ContentReport` state allows `"actioned"`.
- `FollowRepository extends JpaRepository<Follow, FollowId>`: `long countByIdFolloweeId(UUID)`, `long countByIdFollowerId(UUID)`, `boolean existsById(FollowId)`, `@Modifying int deleteBetween(UUID a, UUID b)` (deletes both directions), `Page<User> findFollowers(UUID userId, Pageable)`, `Page<User> findFollowing(UUID userId, Pageable)` (newest follow first), `long countByIdFollowerIdAndCreatedAtAfter(UUID, OffsetDateTime)`.
- `BlockRepository extends JpaRepository<Block, BlockId>`: `boolean existsBetween(UUID a, UUID b)` (either direction, JPQL), `Page<User> findBlockedBy(UUID blockerId, Pageable)`.
- `RetiredUsernameRepository extends JpaRepository<RetiredUsername, String>`.

- [ ] **Step 1: Write the migration** exactly as spec section 3, plus: drop and recreate `content_reports_check` so exactly one of `recipe_id, comment_id, post_id, reported_user_id` is non-null (use `num_nonnulls(...) = 1`); drop and recreate the state check as `state IN ('open','dismissed','actioned')` (find the constraint name with `\d content_reports` naming from V15: `content_reports_state_check`).
- [ ] **Step 2: Write `docs/supabase/avatars-storage.sql`** following `recipe-videos-storage.sql`: bucket `avatars`, public, `file_size_limit` 204800, mime `image/jpeg`, `image/webp`; insert, select and delete policies on the own folder; no update policy. Header comment: run once in the SQL editor.
- [ ] **Step 3: Write `FollowsSchemaDbTest`** (fails until the user's restart runs V17):
  - `selfFollow_rejected` — insert follows(a, a) throws `DataIntegrityViolationException`.
  - `selfBlock_rejected`.
  - `username_uniqueAndFormat` — two users with `ana` fails; `Ana` fails the check.
  - `profileReport_oneOpenPerReporter` — second open report on the same user fails; after setting the first to `actioned`, a new open one inserts.
  - `report_exactlyOneTarget` — a row with `post_id` and `reported_user_id` fails.
  - `repositories_countAndDelete` — `countByIdFolloweeId`, `existsBetween` both directions, `deleteBetween` removes both rows.
- [ ] **Step 4: Add entities and repositories**; map `username` as `VARCHAR(20)`; `ContentReport` new columns nullable.
- [ ] **Step 5: Compile and run the unit suite touching entities** — `./mvnw -q test -Dtest=ContentReportNativeAliasTest,ReportServiceTest` → PASS.
- [ ] **Step 6: Commit**, then **stop and ask the user** to run `docs/supabase/avatars-storage.sql` in the Supabase SQL editor and restart the backend so V17 runs.
- [ ] **Step 7: After the restart**, run `FollowsSchemaDbTest,ContentReportRepositoryDbTest,PostRepositoryDbTest` with the password → all pass, none skipped.

### Task 2: Username rules, profile endpoints and availability

**Files:**
- Create: `profile/UsernameRules.java`, `exception/InvalidUsernameException.java`, `model/displayDTO/UsernameAvailabilityDto.java`
- Modify: `UserCreateDto.java` (add `String username`), `MyProfileDto.java`, `UserService.java`, `UserController.java`, `SecurityConfig.java`, `GlobalExceptionHandler.java`
- Test: `profile/UsernameRulesTest.java`, `service/UserServiceTest.java` (create if absent), `controller/UserControllerTest.java`

**Interfaces:**
- Produces: `UsernameRules.normalize(String raw) -> String` (trim + lower-case); `UsernameRules.problem(String normalized) -> Optional<String>` returning `"format"` or `"reserved"`; `UserService.checkAvailable(String raw) -> UsernameAvailabilityDto(boolean available, String reason)` with reasons `format | reserved | taken | null`; `UserService.updateProfile(UUID id, UserCreateDto dto) -> MyProfileDto` (replaces `updateNames`); `MyProfileDto(id, firstName, lastName, username, avatarUrl, isAdmin, rejectedCount, hasPreferences)`.
- `InvalidUsernameException(String reason)` → 400 `{code: "invalid_username", reason}`; taken and retired → reason `taken`, message "That username is taken."
- Consumes: Task 1 repositories.

- [ ] **Step 1: Failing tests.** `UsernameRulesTest`: `normalize(" Ana.Cooks ") == "ana.cooks"`; `problem` is empty for `ana_1`, `a.b`; `"format"` for `ab`, 21 chars, `.ana`, `ana.`, `a..b`, `ana!`; `"reserved"` for `admin`, `me`. `UserServiceTest`: `updateProfile` with a name another user has (case different) throws `invalid_username`/`taken`; a retired name → `taken`; own current name → allowed; `getOrCreate` requires a username (null → `format`). `UserControllerTest`: `GET /api/users/username-available?username=x` unauthenticated → 401; authenticated → `{available, reason}`; `PUT /api/users/me` with `username` → 200 body has `username`.
- [ ] **Step 2: Run** `-Dtest=UsernameRulesTest,UserServiceTest,UserControllerTest` → FAIL.
- [ ] **Step 3: Implement.** Reserved list as a `Set.of` constant in `UsernameRules`. Uniqueness: rely on the unique index too — catch `DataIntegrityViolationException` on save and map to `taken`. In `SecurityConfig` add `"/api/users/username-available"`, `"/api/users/me/**"` to the authenticated GET block before the public block. `UserController` `PUT /me` calls `updateProfile`.
- [ ] **Step 4: Run** → PASS.
- [ ] **Step 5: Commit.**

### Task 3: Public identity — usernames replace real names

**Files:**
- Create: `profile/AvatarPaths.java` (URL part only here), `model/displayDTO/ProfileDto.java`
- Modify: `UserDisplayDto.java`, `PostDto.java`, `PostService.java`, `ReportedItemDto.java`, `AdminReportService.java`, `UserService.getById`, `application.properties` (`app.storage.avatars-public-base-url=${SUPABASE_URL}/storage/v1/object/public/avatars`, following the videos property)
- Test: `controller/PublicNamesTest.java` (new), existing DTO-shape tests that break

**Interfaces:**
- Produces: `UserDisplayDto(UUID id, String username, String avatarUrl)` with `static UserDisplayDto of(User user, AvatarPaths paths)`; `AvatarPaths.publicUrl(String pathOrNull) -> String` (null in, null out); `PostDto` fields `authorUsername`, `authorAvatarUrl` replace `authorName`; `ReportedItemDto` gets `authorUsername` and keeps `authorName` (real name, admin only); `ProfileDto(UUID id, String username, String avatarUrl, long followerCount, long followingCount, boolean followedByMe, boolean blockedByMe)` — counts are 0 and booleans false until Task 6/7 fill them.

- [ ] **Step 1: Failing test `PublicNamesTest`** (`@WebMvcTest` of `RecipeController, CommentController, RatingController, ReactionController, PostController, PostEngagementController, UserController` with mocked services returning DTOs built through the real `UserDisplayDto.of` from a `User` with first name "Realfirst", last name "Reallast", username null and "ana"): for each public GET endpoint, the response body string contains neither `firstName`, `lastName`, `Realfirst` nor `Reallast`; for the null-username author it contains `"username":null`.
- [ ] **Step 2: Run** → FAIL.
- [ ] **Step 3: Implement**; update every `UserDisplayDto.fromEntity` caller to `of(user, avatarPaths)`; `PostService.toDto` uses username and avatar; `CookbookDto` unchanged (owner only).
- [ ] **Step 4: Run** `PublicNamesTest` plus every test class that constructs these DTOs (`PostServiceTest, FeedServiceTest, AdminReportServiceTest, CommentServiceTest, RatingControllerTest, ReactionControllerTest, PostControllerTest, UserControllerTest, AdminReportControllerTest`) → PASS.
- [ ] **Step 5: Commit.**

### Task 4: Username guard and avatars

**Files:**
- Create: `profile/UsernameGuard.java`, `exception/UsernameRequiredException.java`, `exception/InvalidAvatarException.java`, `service/AvatarService.java`, `model/createDTO/AvatarSetDto.java`, `service/AvatarFileDeletedEvent.java`, `storage/AvatarFilesListener.java`
- Modify: `AvatarPaths.java` (validation), `PostFileDeleter.java` (bucket parameter), `PostFilesListener.java`, `StorageUsageRepository.java` (`boolean objectExists(String bucket, String name)`), `UserController.java`, `GlobalExceptionHandler.java`, and the guard call sites: `RecipeService` (create, update), `PostService` (create, update), `CommentService` (add, addToPost, edit), `RatingService.rate`, `ReactionService.react`, `ReportService.report`
- Test: `profile/UsernameGuardTest.java`, `profile/AvatarPathsTest.java`, `service/AvatarServiceTest.java`, `storage/PostFileDeleterTest.java`, the service tests of each call site, `controller/UserControllerTest.java`

**Interfaces:**
- Produces: `UsernameGuard.require(UUID userId)` throws `UsernameRequiredException` → 403 `{code: "username_required"}` "Pick a username first."; `PostFileDeleter.delete(String bucket, List<String> paths)`; `AvatarPaths.validate(UUID userId, String path)` throws `InvalidAvatarException` → 400 `invalid_avatar` unless path matches `^{userId}/[0-9a-f-]{36}\.(webp|jpg)$`; `AvatarService.set(UUID userId, String path) -> MyProfileDto`, `AvatarService.remove(UUID userId) -> MyProfileDto`, `AvatarService.adminRemove(UUID userId)`; endpoints `PUT /api/users/me/avatar` body `{path}`, `DELETE /api/users/me/avatar`.
- Consumes: `StorageGuard.isFull()`.

- [ ] **Step 1: Failing tests.**
  - `UsernameGuardTest`: user with null username → throws; with username → passes.
  - Each call-site service test gets one case: a user without a username → `UsernameRequiredException`, nothing saved.
  - `AvatarPathsTest`: own folder `.webp` ok; other user's folder, `../`, `.png`, missing uuid → `InvalidAvatarException`.
  - `AvatarServiceTest`: `set` when the object does not exist → `invalid_avatar`; when storage full → 503-style existing storage error with "Photo uploads are paused while we free up space."; success replaces the path and publishes `AvatarFileDeletedEvent(oldPath)`; `remove` clears and publishes; `set` requires a username.
  - `PostFileDeleterTest`: `delete("avatars", paths)` calls `/storage/v1/object/avatars`.
- [ ] **Step 2: Run** → FAIL.
- [ ] **Step 3: Implement.** The deletion listener runs after commit, like `PostFilesListener`. Reuse whatever exception `PostService.create` throws when `StorageGuard.isFull()`, with the photo message.
- [ ] **Step 4: Run** all tests named above → PASS.
- [ ] **Step 5: Commit.**

### Task 5: Block lookup and visibility

**Files:**
- Create: `service/Blocks.java`
- Modify: `PostVisibility.java`, `CommentParents.java`, `UserService.getById` (now returns `ProfileDto`)
- Test: `service/BlocksTest.java`, `service/PostVisibilityTest.java` (create if absent), `service/UserServiceTest.java`

**Interfaces:**
- Produces: `Blocks.between(UUID viewerId, UUID otherId) -> boolean` — false when either is null, when they are equal, or when `RecipeVisibility.isAdmin(viewerId)`; otherwise `BlockRepository.existsBetween`. `Blocks.viewerForQueries(UUID viewerId) -> UUID` — returns null for admins and anonymous viewers (queries treat null as "no block filter"), else the id. `PostVisibility.canSee` returns false and `requireLiveForInteraction` throws `PostUnavailableException` when `Blocks.between(viewer, author)`. `UserService.getById(UUID viewerId, UUID id) -> ProfileDto`: blocked-by-other → `ResourceNotFoundException`; blocked-by-viewer → stub `ProfileDto(id, username, null, 0, 0, false, true)`.

- [ ] **Step 1: Failing tests.** `BlocksTest`: admin viewer → false even with a row; both directions → true; null viewer → false. `PostVisibilityTest`: live post by someone who blocked the viewer → `canSee` false; interaction → throws; admin → true. `UserServiceTest`: the 404 and stub cases.
- [ ] **Step 2: Run** → FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** → PASS.
- [ ] **Step 5: Commit.**

### Task 6: Follows and blocks endpoints

**Files:**
- Create: `service/FollowService.java`, `service/BlockService.java`, `controller/FollowController.java`, `controller/BlockController.java`
- Modify: `UserService.getById` (counts, `followedByMe`, `blockedByMe`), `UserController`, `SecurityConfig` (nothing new public)
- Test: `service/FollowServiceTest.java`, `service/BlockServiceTest.java`, `controller/FollowControllerTest.java`, `controller/BlockControllerTest.java`, `repository/FollowsSchemaDbTest.java` (count queries)

**Interfaces:**
- Produces: `FollowService.follow(UUID me, UUID other)`, `unfollow(UUID me, UUID other)`, `followers(UUID me, Pageable) -> Page<UserDisplayDto>`, `following(UUID me, Pageable) -> Page<UserDisplayDto>`; `BlockService.block(UUID me, UUID other)`, `unblock`, `blocked(UUID me, Pageable) -> Page<UserDisplayDto>`.
- Endpoints: `PUT|DELETE /api/users/{id}/follow`, `PUT|DELETE /api/users/{id}/block`, `GET /api/users/me/followers`, `/me/following`, `/me/blocked` (page size 20, newest first).
- Rules: self → 400 `invalid_follow` / `invalid_block`; unknown user or block between → 404; follow requires a username (`UsernameGuard`); 200 follows per rolling 24 h → 429 `{code: "follow_limit"}` "You've followed a lot of people today. Try again tomorrow."; `block` deletes follows both ways in the same `@Transactional`; `follow` locks the target user row (`UserRepository.findForUpdateById`, add if missing) and re-checks `Blocks.between` inside the transaction; both idempotent.

- [ ] **Step 1: Failing tests** for every rule above, plus `ProfileDto` counts from `getById` and `followedByMe` true after follow.
- [ ] **Step 2: Run** → FAIL.
- [ ] **Step 3: Implement.** `BlockService.block` locks the other user row too, so a concurrent follow serialises behind it.
- [ ] **Step 4: Run** → PASS, including `FollowsSchemaDbTest` with the password.
- [ ] **Step 5: Commit.**

### Task 7: Blocks inside listing queries

**Files:**
- Modify: `PostRepository.feedPage` (+ `findProfilePosts` / saved queries used by `PostEngagementService`), `RecipeCommentRepository.findShownByRecipeId`, `findShownByPostId`, `RecipeRatingRepository` list query, `CommentReactionRepository` list query, `PostSaveRepository` saved list, `CommentService`, `RatingService`, `ReactionService`, `PostEngagementService`, `RecipeService.getByAuthor`, `FeedService`
- Test: `repository/BlockFilterDbTest.java` (new), service tests of each caller

**Interfaces:**
- Consumes: `Blocks.viewerForQueries(viewerId)`.
- Each query gets a nullable `:blockViewer` parameter and the condition (native form):
  ```sql
  AND (CAST(:blockViewer AS uuid) IS NULL OR NOT EXISTS (
        SELECT 1 FROM blocks b
        WHERE (b.blocker_id = CAST(:blockViewer AS uuid) AND b.blocked_id = <author>)
           OR (b.blocked_id = CAST(:blockViewer AS uuid) AND b.blocker_id = <author>)))
  ```
  JPQL form uses `NOT EXISTS (SELECT 1 FROM Block b WHERE ...)` on `Block.id.blockerId/blockedId`. Admin comment lists (`findByRecipeIdOrderByCreatedAtDesc`, `findByPostIdOrderByCreatedAtDesc`) are untouched.
- `CommentService.add/addToPost`: owner of the recipe/post in a block with the commenter → 403 `{code: "comment_blocked"}` "You can't comment here." `ReactionService.react`, `PostEngagementService.like/save/view`, `ReportService` on the other's post or comment → 404 (via `PostVisibility`/`CommentParents` from Task 5 plus a comment-author check in `CommentParents.requireInteractable`).
- `UserController` `/users/{id}/recipes` and `/users/{id}/posts`: blocked by that user → 404.

- [ ] **Step 1: Failing `BlockFilterDbTest`** (fixtures: viewer V, author A, other O; posts and comments by A and O; a block row V→A, and separately A→V): feed for V excludes A's posts with a full page of others still returned in order; comments lists for V exclude A's comments, page `totalElements` matches; ratings and reactions lists exclude A; saved posts exclude A's; with `blockViewer` null everything returns. Assertions filter to fixture ids.
- [ ] **Step 2: Failing service tests:** `CommentServiceTest` comment on blocker's post → `comment_blocked`; admin viewer passes `null` to the queries (verify argument); `PostEngagementServiceTest` like across block → `PostUnavailableException`.
- [ ] **Step 3: Run** → FAIL.
- [ ] **Step 4: Implement.**
- [ ] **Step 5: Run** the DbTest with the password and all touched service/controller tests → PASS.
- [ ] **Step 6: Commit.**

### Task 8: Following feed

**Files:**
- Modify: `PostRepository.feedPage` (add `:followingOf` nullable uuid), `FeedService.page`, `PostController` feed endpoint
- Test: `repository/PostRepositoryDbTest.java` (new cases), `service/FeedServiceTest.java`, `controller/PostControllerTest.java`

**Interfaces:**
- `feedPage(..., @Param("followingOf") UUID followingOf, @Param("blockViewer") UUID blockViewer, int limit)`; condition `AND (CAST(:followingOf AS uuid) IS NULL OR EXISTS (SELECT 1 FROM follows f WHERE f.follower_id = CAST(:followingOf AS uuid) AND f.followee_id = p.user_id))`.
- `FeedService.page(UUID viewerId, OffsetDateTime session, String cursor, boolean following) -> FeedPageDto`; `GET /api/posts/feed?following=true` signed out → 401 (check in the controller, since the route is public).

- [ ] **Step 1: Failing tests.** DbTest `followingFeed_onlyFollowedAuthors_sameOrder`: viewer follows A not B; A's posts in unwatched-then-watched newest order, B's absent. `FeedServiceTest`: `following=true` passes the viewer as `followingOf`. `PostControllerTest`: anonymous `following=true` → 401; `following=false` anonymous → 200.
- [ ] **Step 2: Run** → FAIL. **Step 3: Implement.** **Step 4: Run** → PASS. **Step 5: Commit.**

### Task 9: Profile reports and admin actions

**Files:**
- Modify: `ReportCreateDto` (`UUID userId`), `ReportService` (`reportUser`), `ContentReportRepository` (queue union adds `'profile'` kind on `reported_user_id`; `COUNT_REPORTED_ITEMS` adds it; `findOpenForUsers`), `AdminReportService` (queue items for profiles, `dismissProfile`), `ReportedItemDto` (add `username`, `avatarUrl`, `reportedUsername`, `reportedAvatarUrl`; `kind` `"profile"`), `AdminModerationService` (`removeAvatar`, `resetUsername`), `AdminReportController` (`POST /api/admin/reports/users/{id}/dismiss`), `AdminModerationController` (`POST /api/admin/users/{id}/remove-photo`, `POST /api/admin/users/{id}/reset-username`, body `{reason}` like other removals), `RemovalEmails` (`photoRemoved(reason)`, `usernameReset(oldName, reason)`), `RemovalEmailListener`, `service/ProfileActionedEvent.java` (new), `ReportService.mine` (accept `userId`)
- Test: `ReportServiceTest`, `AdminReportServiceTest`, `AdminModerationServiceTest`, `RemovalEmailsTest`, `AdminReportControllerTest`, `AdminModerationControllerTest`, `ContentReportRepositoryDbTest` (profile rows in the queue)

**Interfaces:**
- `ReportService.report` with `userId`: self → 400 `invalid_report`; an open report by the same reporter on the same user → existing "already reported" answer; a closed one does not block; snapshot `reportedUsername`, `reportedAvatarPath` from the user at report time; daily report limit applies.
- `removeAvatar(UUID adminId, UUID userId, String reason)` compares `user.avatarPath` with the newest open report's `reportedAvatarPath`; mismatch → 409 `{code: "photo_changed"}` "The photo has changed since this report."; else clears path, publishes `AvatarFileDeletedEvent`, marks open reports `actioned`, publishes `ProfileActionedEvent` (email).
- `resetUsername(UUID adminId, UUID userId, String reason)`: inserts `retired_usernames(oldName)` when not null, sets `username` null, marks open reports `actioned`, emails.
- `dismissProfile(UUID userId)`: open → `dismissed`.

- [ ] **Step 1: Failing tests** for each rule, including: re-report after `actioned` succeeds; queue shows a `profile` item with both current and reported username; reset name is then refused by `UserService.updateProfile` (`taken`).
- [ ] **Step 2: Run** → FAIL. **Step 3: Implement.** **Step 4: Run** (DbTest with password) → PASS. **Step 5: Commit.**

### Task 10: Frontend identity, status and username pages

**Files:**
- Modify: `lib/types.ts`, `api/users.ts`, `auth/AuthProvider.tsx`, `auth/ProtectedRoute.tsx`, `components/AppShell.tsx`, `auth/useSignInGate.ts`, `features/profile/CompleteProfilePage.tsx`, `AppRoutes.tsx`, `test/fixtures.ts`, `test/server.ts`
- Create: `features/profile/UsernameField.tsx`, `ChooseUsernamePage.tsx`
- Test: `features/profile/username.test.tsx`, `auth/needs-username.test.tsx`

**Interfaces:**
- Types: `UserDisplay { id: string; username: string | null; avatarUrl: string | null }`; `MyProfile { id; firstName; lastName; username: string | null; avatarUrl: string | null; isAdmin; rejectedCount; hasPreferences }`; `Profile extends UserDisplay { followerCount: number; followingCount: number; followedByMe: boolean; blockedByMe: boolean }`.
- API: `checkUsername(username) -> Promise<{ available: boolean; reason: 'format'|'reserved'|'taken'|null }>`; `createMe/updateMe({ firstName, lastName, username })`; `getUser(id) -> Profile`.
- Status adds `'needs-username'`: `statusFor(me)` returns it when `me.username === null`, checked before `needs-preferences`. Redirect to `/choose-username` exactly where `needs-profile` redirects.
- `UsernameField({ value, onChange, current? })`: lower-cases as you type, debounced (300 ms) availability check, messages: format "3 to 20 characters: letters, numbers, dots and underscores.", reserved "That username isn't available.", taken "That username is taken."; the field's help text is the spec's copy from section 5.

- [ ] **Step 1: Failing tests:** a signed-in profile with `username: null` on any route lands on `/choose-username`, showing "Pick a username."; saving calls `PUT /api/users/me` and then reaches the original page; taken name shows the message and disables Save; complete-profile sends `username`; `expectNoEmoji()`.
- [ ] **Step 2: Run** `npx vitest run src/features/profile/username.test.tsx src/auth/needs-username.test.tsx` → FAIL.
- [ ] **Step 3: Implement**; update fixtures so existing tests' users have usernames.
- [ ] **Step 4: Run** those plus `src/auth` → PASS. **Step 5: Commit.**

### Task 11: Usernames and photos everywhere

**Files:**
- Create: `features/profile/Avatar.tsx`, `UserBadge.tsx`
- Modify: `ProfileHeader.tsx`, `features/recipe/RecipeCredit.tsx`, `CommentsSection.tsx` (comments, ratings, reactions), `features/feed/FeedItem.tsx`, `features/cookbooks/CookbooksPanel.tsx`, `components/AppShell.tsx` (menu), `api/posts.ts` (`authorUsername`, `authorAvatarUrl`)
- Test: `features/profile/userBadge.test.tsx`, existing tests that assert names

**Interfaces:**
- `Avatar({ url, name, size: 'sm' | 'md' | 'lg' })` — photo or initial circle (initial of `name`, "P" for the placeholder).
- `UserBadge({ user: UserDisplay, link?: boolean })` — `@username` or "Plateful cook".

- [ ] **Step 1: Failing tests:** `UserBadge` renders `@ana`, and "Plateful cook" with initial "P" for null; a recipe page, comments list and feed item render the username and never a fixture's real first/last name (fixture real names "Realfirst Reallast").
- [ ] **Step 2: Run** → FAIL. **Step 3: Implement.** **Step 4: Run** the touched test files and a `grep -rn "firstName" src --include=*.tsx | grep -v test` — only `MyProfilePage`, settings, `CompleteProfilePage`, admin remain. **Step 5: Commit.**

### Task 12: Profiles, follow lists and blocking UI

**Files:**
- Create: `api/follows.ts`, `features/profile/FollowButton.tsx`, `BlockDialog.tsx`, `FollowListPage.tsx`
- Modify: `PublicProfilePage.tsx`, `MyProfilePage.tsx`, `ProfileHeader.tsx`, `AppRoutes.tsx` (`/me/followers`, `/me/following` protected), `api/reports.ts` (`userId` target), report dialog component (accepts a user target)
- Test: `features/profile/follows.test.tsx`

**Interfaces:**
- `follow(id)`, `unfollow(id)`, `block(id)`, `unblock(id)`, `getFollowers(page)`, `getFollowing(page)`, `getBlocked(page)` returning `Page<UserDisplay>`.
- `BlockDialog({ user, onBlocked })` with the spec's confirm copy.

- [ ] **Step 1: Failing tests:** header shows "N followers · N following"; Follow → Following, hover/focus shows Unfollow; More menu has Report and Block; blocking shows the stub "You blocked @name." with Unblock; a 404 profile shows the existing not-found page; my profile links the counts and shows "Only you can see your name."; following page Unfollow removes the row; `expectNoEmoji()`.
- [ ] **Step 2: Run** → FAIL. **Step 3: Implement.** **Step 4: Run** → PASS. **Step 5: Commit.**

### Task 13: Settings — photo, username, names, blocked list

**Files:**
- Create: `features/profile/ProfileSettings.tsx`, `AvatarPicker.tsx`, `cropAvatar.ts`, `BlockedList.tsx`
- Modify: `MyProfilePage.tsx` (Edit profile opens the settings section), `api/users.ts` (`setAvatar(path)`, `removeAvatar()`), `api/photos.ts` or a new `api/avatars.ts` for the storage upload (follow `api/videos.ts`'s upload helper)
- Test: `features/profile/settings.test.tsx`, `features/profile/cropAvatar.test.ts`

**Interfaces:**
- `cropAvatar(file: Blob, crop: { x: number; y: number; size: number }) -> Promise<Blob>`: 256 × 256 canvas, `toBlob('image/webp', 0.8)`, falling back to `image/jpeg` 0.85 when the result type is not webp.
- `AvatarPicker`: pick, show square crop (drag to move; pointer and arrow keys), Save uploads to `avatars/{userId}/{uuid}.webp|jpg` then `setAvatar`; on `setAvatar` failure deletes the uploaded file (best effort, as videos do).

- [ ] **Step 1: Failing tests** (canvas mocked): `cropAvatar` draws to 256 and returns webp, or jpeg when webp unsupported; settings saves username and names via `PUT /me`; Remove photo calls `DELETE /me/avatar`; storage-full answer shows "Photo uploads are paused while we free up space."; blocked list shows "You haven't blocked anyone." and Unblock removes a row; `expectNoEmoji()`.
- [ ] **Step 2: Run** → FAIL. **Step 3: Implement.** **Step 4: Run** → PASS. **Step 5: Commit.**

### Task 14: Feed tabs, follow and block in the feed

**Files:**
- Modify: `api/posts.ts` (`getFeed(session, cursor, following)`), `features/feed/useFeed.ts`, `FeedPage.tsx`, `FeedItem.tsx`, `FeedActions.tsx`
- Test: `features/feed/feed.test.tsx`

**Interfaces:**
- Tab state from `?tab=following`; the query key includes the tab; the Following tab is hidden signed out.
- Block from the More menu → `BlockDialog` → on success remove the author's posts from the loaded pages in the query cache.

- [ ] **Step 1: Failing tests:** two tabs "For you" and "Following" for signed-in, only the feed for signed-out; `?tab=following` requests `following=true`; empty Following shows "Follow cooks to see their posts here." and "Go to For you"; the small Follow button follows and becomes "Following"; it is absent on your own posts and on followed authors; Block removes that author's posts from the list; `expectNoEmoji()`.
- [ ] **Step 2: Run** → FAIL. **Step 3: Implement.** **Step 4: Run** → PASS. **Step 5: Commit.**

### Task 15: Admin profile reports UI

**Files:**
- Modify: `api/admin.ts` (profile item fields; `removePhoto(id, reason)`, `resetUsername(id, reason)`, `dismissProfile(id)`), the reports queue item component under `features/admin/`
- Test: `features/admin/` existing reports test file

- [ ] **Step 1: Failing tests:** a `profile` item shows the current photo and username, the reported ones, and the real name; Remove photo and Reset username ask for a reason like other removals; a 409 `photo_changed` shows "The photo has changed since this report."; Dismiss removes the item.
- [ ] **Step 2: Run** → FAIL. **Step 3: Implement.** **Step 4: Run** → PASS. **Step 5: Commit.**

### Task 16: Privacy, Terms, dev log and full verification

**Files:**
- Modify: `features/content/PrivacyPage.tsx`, `TermsPage.tsx`, `content/site.ts` (`legalLastUpdated` to the build's date; not staged, see Global Constraints), `docs/plateful-frontend-dev-log.txt` (PART 27: what was built, manual steps from spec section 8, what is not checked)
- Test: existing content page tests

- [ ] **Step 1:** Add the spec section 6.6 points; update content tests that assert the date.
- [ ] **Step 2:** Run the full frontend suite `npx vitest run` and `npm run build` → green.
- [ ] **Step 3:** Run the backend with `-Dtest='!RecipeAppBackendApplicationTests'` and the password exported → 0 failures; DbTests not skipped.
- [ ] **Step 4: Commit.**
