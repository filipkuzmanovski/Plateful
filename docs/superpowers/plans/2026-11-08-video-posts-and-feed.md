# Video Posts and Feed Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Signed-in people post short food videos that go live at once. Everyone swipes through them in a full-screen feed, and signed-in people like, save, comment and report.

**Architecture:**
- New `posts`, `post_likes`, `post_saves` and `post_views` tables.
- `recipe_comments` and `content_reports` each gain a `post_id`, so comments, reactions, reports and hiding are shared with recipes. A `CommentParents` helper hides whether a comment belongs to a recipe or a post.
- The feed is keyset-paged with a client-fixed `session` time.
- The browser shrinks clips with Mediabunny before uploading them to the existing `recipe-videos` bucket.
- The backend guards total storage by reading `storage.objects`, and deletes post files after commit through the Storage API.

**Tech Stack:** Spring Boot 4, Java 21, Flyway, Postgres (Supabase), JPA; React 19, TypeScript, Tailwind v4, TanStack Query, Vitest, MSW, Mediabunny.

**Spec:** `docs/superpowers/specs/2026-11-08-video-posts-and-feed-design.md`

## Global Constraints

- JAVA_HOME = `~/.jdks/ms-21.0.9`. Never run unfiltered `mvnw test`. Run `./mvnw test "-Dtest=!RecipeAppBackendApplicationTests,!*DbTest"` or named classes.
- DbTests: opt-in on `SUPABASE_DB_PASSWORD`, `@DataJpaTest`, Flyway disabled, never `@Import`. Tests needing V16 skip with `assumeTrue` until it is live, using the `pg_constraint` check pattern from `GeneratedRecipeKindDbTest`.
- The migration is `V16__video_posts.sql`, exactly the SQL in spec section 3.
- Limits:
  - caption at most 300 characters, blank meaning none;
  - 5 posts per person per rolling 24 hours;
  - storage budget property `app.storage.post-budget-bytes`, default `943718400` (900 MB);
  - feed page size 10;
  - a view counts after 2 seconds;
  - fallback upload cap without shrinking 20 MB (`20_971_520`);
  - shrink target at most 720 px on the short side, about 1.5 Mbit/s video and 96 kbit/s audio;
  - uploads use `cacheControl: '31536000'`.
- Error codes:
  - `invalid_post` (400), `invalid_recipe` (400) and `post_limit` (429);
  - `storage_full` (507);
  - `unavailable` (404) for a hidden post;
  - `already_handled` (409) for a dismiss with nothing open;
  - bad video paths use the existing `InvalidVideoException` 400.
- `SUPABASE_SERVICE_ROLE_KEY` is read only from the environment (`app.storage.service-role-key=${SUPABASE_SERVICE_ROLE_KEY:}`). It is never logged, never in a DTO, and never in the frontend.
- Fixed copy from spec section 6:
  - "Hidden while an admin looks at reports."
  - "No posts yet. Be the first."
  - "You're all caught up."
  - "This post is no longer available."
  - "Posting is paused while we free up space."
  - "You've posted 5 times today. You can post again tomorrow."
  - "Preparing video… N%"
  - "Your browser can't shrink this video. Try a shorter clip or another browser."
  - "View recipe"
- No emojis in the UI. Colours come from the role-named tokens in `src/index.css`.
- Commits stage explicit paths only and never `tools/dataset/README.md`. `src/content/site.ts` has uncommitted user edits in the main checkout. Only `legalLastUpdated` changes here.
- All Java paths are under `RecipeAppBackend/src/main/java/mk/ukim/finki/wp/recipeappbackend/`, with tests under the matching `src/test` path. Frontend paths are under `recipe-app-frontend/src/`.

## Review Focus

1. **Views recorded mid-visit:** a post watched during the visit must not repeat or be skipped on the next page. Pinned by `feed_viewDuringVisit_doesNotMoveOrRepeat` (Task 3).
2. **Post comments leaking into a recipe's comment list or reactions query:** the recipe list must never include them. Pinned by `recipeComments_neverIncludePostComments` in `PostRepositoryDbTest` (Task 1) and `CommentServiceTest.getForRecipe_ignoresPostComments` (Task 4).
3. **A post comment on a hidden post:** it can't be reacted to, edited or reported, and the post's 404 wins. Pinned by `reportPostComment_onHiddenPost_is404` (Task 5) and `react_onCommentOfHiddenPost_isRefused` (Task 4).
4. **The storage sum when `storage.objects` has a row with null metadata,** for example an upload in progress: it counts as 0, not an error. Pinned by `storageUsed_ignoresNullMetadata` in `PostRepositoryDbTest` (Task 1).
5. **An off-screen post downloading its full video:** only the active post has a `src`, and the next has `preload="metadata"`. Pinned by `feed_onlyActivePostHasVideoSource` (Task 7).

---

### Task 1: V16, entities and repositories

**Files:**
- Create: `resources/db/migration/V16__video_posts.sql` (under `RecipeAppBackend/src/main/`)
- Create: `model/entities/Post.java`, `PostLike.java` and `PostLikeId.java`, `PostSave.java` and `PostSaveId.java`, `PostView.java` and `PostViewId.java`
- Create: `repository/PostRepository.java`, `PostLikeRepository.java`, `PostSaveRepository.java`, `PostViewRepository.java`, `StorageUsageRepository.java`
- Modify: `model/entities/RecipeComment.java`: make `recipe` nullable and add `@ManyToOne(fetch = LAZY) @JoinColumn(name = "post_id") Post post`
- Modify: `model/entities/ContentReport.java`: add `UUID postId`
- Test: `repository/PostRepositoryDbTest.java`

**Interfaces:**
- Produces:
  - `Post`: Lombok builder with `id`, `user` (`User`, LAZY), `caption`, `videoPath`, `videoPosterPath`, `videoDurationSeconds` (`Integer`), `recipe` (`Recipe`, LAZY, nullable), `hiddenAt`, `createdAt` (`@CreationTimestamp`), `updatedAt` (`@UpdateTimestamp`), and `boolean isLive()` returning `hiddenAt == null`.
  - `PostRepository`:
    - `Optional<Post> findForUpdateById(UUID)`: `PESSIMISTIC_WRITE`;
    - `long countByUserIdAndCreatedAtAfter(UUID, OffsetDateTime)`;
    - `Page<Post> findByUserIdAndHiddenAtIsNullOrderByCreatedAtDescIdDesc(UUID, Pageable)`;
    - `Page<Post> findByUserIdOrderByCreatedAtDescIdDesc(UUID, Pageable)`;
    - `List<Post> findWithAuthorByIdIn(Collection<UUID>)`: entity graph `user` and `recipe`;
    - the feed queries from Task 3, which Task 3 adds.
  - `PostLikeRepository`: `countByPostIds(Collection<UUID>)` returning a `PostCount(UUID postId, long count)` projection, and `findLikedPostIds(UUID userId, Collection<UUID> postIds)`.
  - `PostSaveRepository`: `findSavedPostIds(UUID, Collection<UUID>)`, and `Page<PostSave> findByUserIdOrderByCreatedAtDesc(UUID, Pageable)` with the post fetched.
  - `PostViewRepository`: `@Modifying` native `insertIfAbsent(UUID userId, UUID postId)` as `INSERT … ON CONFLICT DO NOTHING`.
  - `StorageUsageRepository.totalBytes()`: native `SELECT COALESCE(SUM((metadata->>'size')::bigint), 0) FROM storage.objects`, as a Spring `@Repository` with `JdbcTemplate`, since there is no entity.
  - `RecipeCommentRepository.countLiveByPostIds(Collection<UUID>)` returning `PostCount`, counting only `hidden_at IS NULL`.

- [ ] **Step 1: Write `PostRepositoryDbTest`, which skips unless `posts` exists.**
  - `insertPost_withDurationOutOfRange_isRejected`: duration 61 violates `posts_video_duration_seconds_check`.
  - `comment_withBothOrNeitherParent_isRejected`: `recipe_comments_one_parent`.
  - `report_withTwoTargets_isRejected`: `content_reports_check`.
  - `deletingPost_cascadesLikesSavesViewsCommentsReports`.
  - `deletingRecipe_setsPostRecipeIdNull`.
  - `recipeComments_neverIncludePostComments`: `findShownByRecipeId` and `findMyReactionsForRecipe` return only the recipe's comments.
  - `storageUsed_ignoresNullMetadata`: `totalBytes()` runs and is at least 0. Read-only: it must not insert into `storage.objects`.
  - `countLiveByPostIds_skipsHiddenComments`.
- [ ] **Step 2: Run it.** With the password set and V16 not live, it skips. Without the password, it is skipped.
- [ ] **Step 3: Implement.**
  - V16 exactly as spec section 3.
  - The entities, using the shape of `RecipeLike` and `SavedRecipe` for the composite ids.
  - The repositories.
  - Keep `RecipeComment.getRecipe()` as it is. Existing callers are fixed in Task 4.
- [ ] **Step 4: Run** `./mvnw test "-Dtest=!RecipeAppBackendApplicationTests,!*DbTest"`. All pass and it compiles.
- [ ] **Step 5: Commit** with `feat: V16 posts tables and repositories`.

### Task 2: Posting, editing, deleting and the storage guard

**Files:**
- Create: `service/PostService.java`, `service/PostVisibility.java`, `service/PostFilesDeletedEvent.java`
- Create: `storage/StorageGuard.java`, `storage/PostFileDeleter.java`, `storage/PostFilesListener.java`
- Create: `exception/PostException.java`, `exception/PostUnavailableException.java`
- Create: `controller/PostController.java`
- Create: `model/createDTO/PostCreateDto.java`, `PostUpdateDto.java`
- Create: `model/displayDTO/PostDto.java`, `CanPostDto.java`
- Modify: `exception/GlobalExceptionHandler.java`, `resources/application.properties`, `config/SecurityConfig.java` (public `GET /api/posts/feed`, `GET /api/posts/{id}`, `GET /api/users/{id}/posts`)
- Test: `PostServiceTest`, `PostControllerTest`, `StorageGuardTest`, `PostFileDeleterTest`

**Interfaces:**
- Consumes: Task 1 repositories; `RecipeVideoPaths.validate(UUID, RecipeVideoCreateDto)` and `publicUrl(String)`; `RecipeVisibility.isAdmin(UUID)`.
- Produces:
  - `PostCreateDto(String caption, UUID recipeId, @NotNull @Valid RecipeVideoCreateDto video)` and `PostUpdateDto(String caption, UUID recipeId)`.
  - `PostDto(UUID id, String caption, String videoUrl, String posterUrl, int durationSeconds, UUID authorId, String authorName, OffsetDateTime postedAt, long likeCount, long commentCount, boolean likedByMe, boolean savedByMe, UUID recipeId, String recipeTitle, boolean mine, boolean hidden)`. `recipeId` and `recipeTitle` are null unless the recipe is live. `hidden` is true only when the viewer is the author or an admin.
  - `PostService`:
    - `PostDto create(UUID userId, PostCreateDto)`;
    - `PostDto update(UUID userId, UUID postId, PostUpdateDto)`;
    - `void delete(UUID userId, UUID postId)`;
    - `PostDto get(UUID viewerId, UUID postId)`;
    - `CanPostDto canPost(UUID userId)`;
    - `List<PostDto> toDtos(List<Post>, UUID viewerId)`, a batch: one query each for like counts, comment counts, liked ids and saved ids. Tasks 3 and 5 reuse it.
  - `PostVisibility`:
    - `boolean canSee(Post, UUID viewerId)`;
    - `void requireVisible(Post, UUID)`, which throws `PostUnavailableException`;
    - `void requireLiveForInteraction(Post, UUID)`, which throws `PostUnavailableException` for everyone when hidden.
  - `StorageGuard.isFull()` compares `StorageUsageRepository.totalBytes()` with the budget property.
  - `PostFilesDeletedEvent(String videoPath, String posterPath)` is published inside the deleting transaction. `PostFilesListener` handles it `@Async @TransactionalEventListener(AFTER_COMMIT)` and calls `PostFileDeleter.delete(List<String> paths)`.
  - `PostFileDeleter` sends `DELETE {supabaseUrl}/storage/v1/object/recipe-videos` with body `{"prefixes":[...]}` and headers `Authorization: Bearer <key>` and `apikey: <key>`, using `RestClient`. It needs a new property `app.storage.supabase-url=https://bwnbvtbhcmeifsmlvmgl.supabase.co`. When the key is blank, or on any exception, it logs a warning naming the paths only and returns.
  - Endpoints:
    - `POST /api/posts` returns 201 with a `PostDto`;
    - `GET /api/posts/can-post` returns `CanPostDto(boolean allowed, String reason)`;
    - `GET /api/posts/{id}`;
    - `PUT /api/posts/{id}`;
    - `DELETE /api/posts/{id}` returns 204.

- [ ] **Step 1: Write failing tests.**
  - `PostServiceTest`:
    - `create_trimsCaptionAndBlankIsNull`;
    - `create_captionOver300_isInvalidPost`;
    - `create_recipeNotLive_isInvalidRecipe`;
    - `create_sixthIn24h_isPostLimit`;
    - `create_storageFull_isStorageFull`;
    - `create_badVideoPath_throwsInvalidVideo`;
    - `create_returnsLiveDtoWithRecipeLink`;
    - `update_byStranger_isForbidden`;
    - `update_keepsHiddenAt`;
    - `delete_publishesFilesEventWithBothPaths`;
    - `get_hiddenPost_strangerGetsUnavailable_authorAndAdminSeeIt`;
    - `toDtos_hidesLinkWhenRecipeHidden`;
    - `canPost_reportsStorageFullBeforePostLimit`.
  - `StorageGuardTest`: `isFull_aboveBudget`, `notFull_atBudget`.
  - `PostFileDeleterTest`, with `MockRestServiceServer`:
    - `delete_sendsBothPathsWithServiceKey`;
    - `delete_blankKey_skipsWithoutRequest`;
    - `delete_serverError_doesNotThrow`;
    - `delete_neverLogsKey`, which captures the log output and asserts the key string is absent.
  - `PostControllerTest` (`@WebMvcTest` with `@Import(SecurityConfig.class)`, as `ReportControllerTest` does):
    - `create_signedOut_is401`;
    - `create_returns201`;
    - `storageFull_is507WithCode`;
    - `postLimit_is429WithCode`;
    - `get_signedOut_isAllowed`;
    - `hidden_is404Unavailable`.
- [ ] **Step 2: Run them and see them fail.** `./mvnw test "-Dtest=PostServiceTest,PostControllerTest,StorageGuardTest,PostFileDeleterTest"`.
- [ ] **Step 3: Implement.**
  - `PostException` copies the `ReportException` pattern: static `invalid(String)`, `invalidRecipe()`, `limit()` and `storageFull()`, each carrying its status and code. `storageFull()` uses `HttpStatus.INSUFFICIENT_STORAGE`.
  - The handler maps `PostException` to its status and `code`, and `PostUnavailableException` to 404 with code `unavailable`.
  - In `create`, check in this order: caption, video, recipe, daily limit, storage.
  - `update` and `delete` lock with `findForUpdateById`.
- [ ] **Step 4: Run the tests and the full non-DB suite. All pass.**
- [ ] **Step 5: Commit** with `feat: create, edit and delete video posts with a storage guard`.

### Task 3: Feed, views, likes, saves and profile posts

**Files:**
- Create: `service/FeedService.java`, `service/FeedCursor.java`, `service/PostEngagementService.java`
- Create: `model/displayDTO/FeedPageDto.java`
- Modify: `repository/PostRepository.java` (feed queries), `controller/PostController.java`
- Create: `controller/PostEngagementController.java`
- Test: `FeedServiceTest`, `FeedCursorTest`, `PostEngagementServiceTest`, `PostEngagementControllerTest`; extend `PostRepositoryDbTest` with `feedQuery_ordersUnwatchedFirstThenNewest`

**Interfaces:**
- Consumes: `PostService.toDtos`, `PostVisibility`.
- Produces:
  - `FeedPageDto(List<PostDto> items, String nextCursor)`. `nextCursor` is null at the end.
  - `FeedCursor`: a record of `(int group, OffsetDateTime createdAt, UUID id)`, with `String encode()` and `static FeedCursor decode(String)`. It is base64url of `group|epochMicros|uuid`. A bad value throws `PostException.invalid("Bad cursor.")`.
  - `FeedService.page(UUID viewerIdOrNull, OffsetDateTime session, String cursor)`.
  - Endpoints:
    - `GET /api/posts/feed?session=&cursor=`;
    - `PUT /api/posts/{id}/view` returns 204;
    - `PUT` and `DELETE /api/posts/{id}/like`, and `PUT` and `DELETE /api/posts/{id}/save`, each returning 204;
    - `GET /api/users/me/saved-posts?page=` returns `Page<PostDto>`;
    - `GET /api/users/{id}/posts?page=` returns `Page<PostDto>`, 12 per page.

- [ ] **Step 1: Write failing tests.**
  - `FeedCursorTest`: `roundTrips`; `garbage_isInvalidPost`.
  - `FeedServiceTest`:
    - `signedOut_newestFirst`;
    - `signedIn_unwatchedBeforeWatched`;
    - `excludesPostsAfterSession`;
    - `excludesHidden_evenForAuthor`;
    - `pagesOfTen_withNextCursorNullAtEnd`;
    - `feed_viewDuringVisit_doesNotMoveOrRepeat`: views with `seen_at >= session` count as unwatched, so a post viewed after page 1 stays in group 0 and page 2 starts after it.
  - `PostEngagementServiceTest`:
    - `like_isIdempotent`;
    - `like_hiddenPost_isUnavailable`;
    - `view_hiddenPost_isUnavailable`;
    - `savedPosts_leaveOutHidden`;
    - `profilePosts_authorSeesHiddenWithFlag_strangerDoesNot`.
  - `PostEngagementControllerTest`: `like_signedOut_is401`; `savedPosts_returnsPage`.
- [ ] **Step 2: Run them and see them fail.**
- [ ] **Step 3: Implement the feed query** as a native keyset query in `PostRepository`:

```sql
WITH f AS (
  SELECT p.id, p.created_at,
         CASE WHEN v.seen_at IS NOT NULL AND v.seen_at < :session THEN 1 ELSE 0 END AS grp
  FROM posts p
  LEFT JOIN post_views v ON v.post_id = p.id AND v.user_id = :viewer
  WHERE p.hidden_at IS NULL AND p.created_at <= :session
)
SELECT id FROM f
WHERE :hasCursor = false
   OR grp > :cGroup
   OR (grp = :cGroup AND (created_at < :cCreated OR (created_at = :cCreated AND id < :cId)))
ORDER BY grp ASC, created_at DESC, id DESC
LIMIT 11
```

  It returns ids. Load the posts with `findWithAuthorByIdIn`, then restore the order. Fetching 11 shows whether a next page exists, and the cursor is built from the 10th row's `(grp, created_at, id)`, so the query also returns `grp` and `created_at` in a projection. Signed out, pass a random UUID as the viewer, which has no views.

- [ ] **Step 4: Implement** the engagement service with `insertIfAbsent` for views and `save` or `deleteById` for likes and saves, after `requireLiveForInteraction`.
- [ ] **Step 5: Run the tests and the full non-DB suite. All pass.**
- [ ] **Step 6: Commit** with `feat: post feed, views, likes, saves and profile posts`.

### Task 4: Post comments on the shared comment tables

**Files:**
- Create: `service/CommentParents.java`
- Modify: `service/CommentService.java`, `service/ReactionService.java`, `model/displayDTO/RecipeCommentDisplayDto.java` (if it reads the recipe id, add a nullable `postId`), `model/createDTO/RecipeCommentCreateDto.java` (`toEntity` overload taking a `Post`), `repository/RecipeCommentRepository.java` (`findShownByPostId`, `findByPostIdOrderByCreatedAtDesc`, `findPostIdById`), `repository/CommentReactionRepository.java` (`findMyReactionsForPost`)
- Modify: `controller/CommentController.java`, adding:
  - `GET /api/posts/{postId}/comments`;
  - `GET /api/posts/{postId}/comments/reactions/me`;
  - `POST /api/posts/{postId}/comments`.
- Test: extend `CommentServiceTest`, `ReactionServiceTest` and `CommentControllerTest`

**Interfaces:**
- Consumes: `PostVisibility`, `PostRepository.findForUpdateById`.
- Produces:
  - `CommentParents.requireInteractable(RecipeComment, UUID viewerId)`: the recipe or post interaction rule.
  - `CommentParents.requireVisible(RecipeComment, UUID)`.
  - `CommentParents.ownerOf(RecipeComment)` returns `User` or null: the recipe's or post's owner, used by delete moderation.
  - `CommentParents.lockParentThenComment(UUID commentId)` returns the locked `RecipeComment`. It looks up the parent id by scalar query, then locks the parent row with `findForReviewById` or `findForUpdateById`, then calls `findForUpdateById` on the comment.
  - `CommentService.addToPost(UUID userId, UUID postId, RecipeCommentCreateDto)`, `getForPost(UUID viewerId, UUID postId, Pageable)` and `getMyReactionsForPost(UUID userId, UUID postId)`.

- [ ] **Step 1: Write failing tests.**
  - `CommentServiceTest`:
    - `addToPost_hiddenPost_isUnavailable`;
    - `getForPost_hidesHiddenCommentsFromStrangers`;
    - `editPostComment_byAuthor_works`;
    - `deletePostComment_byPostOwner_isAllowed`;
    - `getForRecipe_ignoresPostComments`, which verifies the recipe repository method is used and no post query runs.
  - `ReactionServiceTest`: `react_onPostComment_works`; `react_onCommentOfHiddenPost_isRefused`.
  - `CommentControllerTest`: `postComments_signedOut_canList_cannotAdd`.
- [ ] **Step 2: Run them and see them fail.**
- [ ] **Step 3: Implement.** Replace every `comment.getRecipe()` in `CommentService` and `ReactionService` with `CommentParents` calls. Recipe behaviour stays the same; the existing tests prove it.
- [ ] **Step 4: Run the tests and the full non-DB suite. All pass.**
- [ ] **Step 5: Commit** with `feat: comments and reactions on posts`.

### Task 5: Reporting posts, the admin queue and removal

**Files:**
- Modify: `model/createDTO/ReportCreateDto.java` (`UUID postId`), `model/displayDTO/MyReportsDto.java` (`List<UUID> postIds`), `service/ReportService.java`, `controller/ReportController.java` (`mine` takes `postId`)
- Modify: `repository/ContentReportRepository.java`:
  - a third `UNION ALL` branch for posts in `findQueue`;
  - a third sub-count in `COUNT_REPORTED_ITEMS`;
  - `countOpenDistinctReportersForPost`, `existsByReporterIdAndPostId`, `findOpenForPosts` and `dismissOpenForPost`.
- Modify: `model/displayDTO/ReportedItemDto.java` (add nullable `UUID postId` and `String posterUrl`), `service/AdminReportService.java` (posts in the queue, `dismissPost`), `controller/AdminReportController.java` (`POST /posts/{id}/dismiss`)
- Modify: `service/AdminModerationService.java` (`removePost`; `removeComment` uses `CommentParents` for the title: the post caption, or "your post"), `controller/AdminModerationController.java` (`POST /api/admin/posts/{id}/remove`)
- Create: `service/PostRemovedEvent.java`. Modify: `mail/RemovalEmailListener.java` and `mail/RemovalEmails.java` (post removal email)
- Test: extend `ReportServiceTest`, `AdminReportServiceTest`, `AdminModerationServiceTest`, `ReportControllerTest`, `AdminReportControllerTest` and `RemovalEmailListenerTest` (or the existing removal email test), plus `ContentReportNativeAliasTest`

**Interfaces:**
- Consumes: `CommentParents.lockParentThenComment`, `PostRepository.findForUpdateById`, `PostFilesDeletedEvent`.
- Produces:
  - `ReportedItemDto(String kind, UUID id, UUID recipeId, UUID postId, String text, String posterUrl, String authorName, OffsetDateTime postedAt, int openCount, boolean hidden, List<OpenReportDto> reports)`. Kind is `recipe`, `comment` or `post`. A post comment has `postId` set and `recipeId` null.
  - `MyReportsDto(List<UUID> recipeIds, List<UUID> commentIds, List<UUID> postIds)`.
  - `PostRemovedEvent(UUID postId, String caption, String reason, String authorEmail, UUID authorId, UUID adminId)`.

- [ ] **Step 1: Write failing tests.**
  - `ReportServiceTest`:
    - `reportPost_thirdDistinctReporter_hides`;
    - `reportPost_own_isOwnContent`;
    - `reportPost_twice_isAlreadyReported`;
    - `reportPost_hidden_is404`;
    - `reportPostComment_onHiddenPost_is404`;
    - `twoTargets_isInvalidReport`;
    - `mine_returnsPostIds`.
  - `AdminReportServiceTest`:
    - `queue_includesPostWithPosterAndCaption`;
    - `queue_postComment_carriesPostId`;
    - `dismissPost_clearsHidden`;
    - `dismissPost_twice_isAlreadyHandled`.
  - `AdminModerationServiceTest`: `removePost_deletesAndPublishesEmailAndFilesEvents`; `removePostComment_usesPostForEmailTitle`.
  - The removal email test: `postRemoved_sendsReasonToAuthor`.
  - `ContentReportNativeAliasTest`: the queue SQL contains the post branch with the quoted `"openCount"` alias.
- [ ] **Step 2: Run them and see them fail.**
- [ ] **Step 3: Implement** following the recipe paths line for line, with the post row lock instead of the recipe lock.
- [ ] **Step 4: Run the tests and the full non-DB suite. All pass.**
- [ ] **Step 5: Commit** with `feat: report, dismiss and remove posts`.

### Task 6: Frontend, the post API, shrinking and the posting page

**Files:**
- Modify: `package.json`: `npm install mediabunny@1.65.2 --save-exact`
- Create: `api/posts.ts`, `api/posts.test.ts`, `features/posts/shrinkVideo.ts`, `features/posts/shrinkVideo.test.ts`
- Create: `features/posts/NewPostPage.tsx`, `features/posts/EditPostPage.tsx`, `features/posts/PostVideoField.tsx`, `features/posts/RecipeLinkPicker.tsx`, `features/posts/newPost.test.tsx`
- Modify: `api/videos.ts` (`uploadVideo` and `uploadPoster` accept an optional `{ cacheControl }`; posts pass `'31536000'`), `AppRoutes.tsx` (`/posts/new` and `/posts/:id/edit`, protected), `components/AppShell.tsx` ("Post" next to "New recipe", and in the menu)

**Interfaces:**
- Consumes: `capturePoster`, `MAX_VIDEO_BYTES`, `MAX_VIDEO_SECONDS`, `ACCEPTED_VIDEO_TYPES`, `deleteVideoFiles` and `publicVideoUrl` from `api/videos.ts`; the existing recipe search in `api/recipes.ts`. If `capturePoster` is private to `VideoPicker`, move it to `features/authoring/capturePoster.ts` and export it.
- Produces:
  - `api/posts.ts`:
    - `type Post` mirroring `PostDto`;
    - `createPost`, `updatePost`, `deletePost` and `getPost`;
    - `canPost(): Promise<{ allowed: boolean; reason: 'storage_full' | 'post_limit' | null }>`;
    - `getFeed(session: string | null, cursor: string | null): Promise<{ items: Post[]; nextCursor: string | null; session: string }>`;
    - `recordView`, `likePost`, `unlikePost`, `savePost` and `unsavePost`;
    - `getSavedPosts(page)`, `getUserPosts(userId, page)`;
    - `getPostComments`, `addPostComment` and `getMyPostReactions`.
  - `features/posts/shrinkVideo.ts`:
    - `shrinkVideo(file: File, onProgress: (pct: number) => void): Promise<File | null>`. It returns the shrunk MP4, the original when the original is an MP4 no bigger than the result, or null when the browser cannot shrink.
    - It uses Mediabunny's `Conversion` with video `{ width/height capped so the short side is ≤ 720, bitrate: 1_500_000, codec: 'avc' }` and audio `{ bitrate: 96_000, codec: 'aac' }`.
    - It also exports `FALLBACK_MAX_BYTES = 20_971_520`.

- [ ] **Step 1: Write failing tests.**
  - `shrinkVideo.test.ts`, with `vi.mock('mediabunny')`:
    - `returnsConvertedFile`;
    - `reportsProgressAsPercent`;
    - `returnsNullWhenConversionUnsupported`;
    - `keepsOriginalMp4WhenSmaller`.
  - `newPost.test.tsx`, with MSW:
    - `storageFull_showsPausedMessageAndDisablesPicker`;
    - `postLimit_showsDailyMessage`;
    - `showsPreparingProgress`;
    - `unshrinkableOver20MB_isRefusedWithMessage`;
    - `unshrinkableUnder20MB_uploadsOriginal`;
    - `captionCounterAt300`;
    - `pickRecipe_sendsRecipeId`;
    - `createFails_deletesUploadedFiles`;
    - `success_navigatesToPost`;
    - `edit_showsVideoReadOnly_andSavesCaption`.
- [ ] **Step 2: Run** `npx vitest run src/features/posts src/api/posts.test.ts` and see them fail.
- [ ] **Step 3: Implement.** `PostVideoField` runs, in order: the picker checks, then shrink, then the fallback rule, then the poster, then both uploads.
- [ ] **Step 4: Run** `npx tsc -b --noEmit` and `npx vitest run`. All pass.
- [ ] **Step 5: Commit** with `feat(frontend): post a video with in-browser shrinking`.

### Task 7: Frontend, the feed

**Files:**
- Create: `features/feed/FeedPage.tsx`, `features/feed/FeedItem.tsx`, `features/feed/FeedActions.tsx`, `features/feed/FeedComments.tsx`, `features/feed/useFeed.ts`, `features/feed/useActivePost.ts`, `features/feed/feed.test.tsx`
- Modify: `features/recipe/CommentsSection.tsx`: replace the `recipeId` prop with `target: { kind: 'recipe' | 'post'; id: string }`, which picks the API functions and query keys. Update its callers.
- Modify: `features/reports/ReportButton.tsx`, `ReportDialog.tsx`, `useMyReports.ts` and `api/reports.ts` (a `{ postId }` target, and `postIds` in `MyReports`)
- Modify: `AppRoutes.tsx` (`/feed` and `/posts/:id`, public), `components/AppShell.tsx` ("Feed" link for everyone)

**Interfaces:**
- Consumes: `api/posts.ts` from Task 6, and `CommentsSection` with `target`.
- Produces:
  - `useFeed(startPostId?: string)`: a TanStack `useInfiniteQuery` keyed `['feed']`. The first page is fetched without `session`. Every later page sends back the `session` the first page returned (`FeedPageDto.session`, per the Task 3 ruling). With `startPostId`, `getPost` goes first and that id is removed from later pages.
  - `useActivePost(container)` returns the index of the post at least 60% visible, using `IntersectionObserver`.

- [ ] **Step 1: Write failing tests in `feed.test.tsx`.**
  - `feed_onlyActivePostHasVideoSource`: the active post has `src`, the next has `preload="metadata"` and no autoplay, and the others render only the poster `<img>`.
  - `startsMuted_speakerTogglesSoundForVisit`.
  - `recordsViewAfterTwoSeconds_once`, with fake timers.
  - `signedOut_likeGoesToLogin`.
  - `like_updatesCount`.
  - `save_toggles`.
  - `share_copiesPostLink`.
  - `moreMenu_reportForOthers_editDeleteForOwn`.
  - `commentsOpenAsSheet_andUsePostEndpoints`.
  - `viewRecipe_onlyWhenRecipeIdPresent`.
  - `emptyFeed_showsBeTheFirst`.
  - `end_showsAllCaughtUp`.
  - `missingStartPost_showsNoLongerAvailable_thenFeed`.
  - `ownHiddenPost_showsHiddenNotice`.
  - Existing `comments.test.tsx` and `reports.test.tsx` stay green after the `target` change.
- [ ] **Step 2: Run them and see them fail.**
- [ ] **Step 3: Implement.**
  - Layout: a scroll container with `snap-y snap-mandatory h-dvh overflow-y-auto`, and items with `snap-start h-dvh`. Wide screens get a centred `aspect-[9/16] max-h-dvh` column on a `bg-ink` (or the darkest role token) backdrop.
  - Arrow keys scroll to the next or previous item.
  - Comments show in a bottom sheet below `md` and a right panel at `md` and above.
  - Use existing icons from `lucide-react`.
- [ ] **Step 4: Run** `npx tsc -b --noEmit` and `npx vitest run`. All pass.
- [ ] **Step 5: Commit** with `feat(frontend): swipeable video feed`.

### Task 8: Frontend, profile posts, saved posts and the admin queue

**Files:**
- Create: `features/posts/PostGrid.tsx`, `features/posts/postGrid.test.tsx`
- Modify: `features/profile/ProfileTabs.tsx` (tab `posts`, label "Posts", after "My recipes"), `features/profile/MyProfilePage.tsx`, `PublicProfilePage.tsx` (Posts section), `features/saved/SavedRecipesPanel.tsx` (Recipes and Posts sections), `features/admin/ReportsPage.tsx` and `api/admin.ts` (kind `post`: poster thumbnail, caption, Open to `/posts/:id`, Dismiss to `/api/admin/reports/posts/{id}/dismiss`, Remove to `/api/admin/posts/{id}/remove`; a comment with `postId` opens `/posts/:postId`)
- Test: `postGrid.test.tsx`; extend `profileTabs.test.tsx`, `profiles.test.tsx`, `savedStubs.test.tsx` (or a new `savedPosts.test.tsx`) and `reportsPage.test.tsx`

**Interfaces:**
- Consumes: `getUserPosts`, `getSavedPosts`, `Post`.
- Produces: `PostGrid({ posts: Post[] })`: poster thumbnails with the duration as `m:ss`, a Hidden badge when `post.hidden`, each linking to `/posts/:id`.

- [ ] **Step 1: Write failing tests.**
  - `grid_showsDurationAndHiddenBadge`.
  - `profileTabs_postsTabInUrl`.
  - `publicProfile_showsPosts`.
  - `saved_hasRecipesAndPostsSections`.
  - `reportsQueue_postEntry_openDismissRemove`.
  - `reportsQueue_postComment_opensPost`.
- [ ] **Step 2: Run them and see them fail. Implement. Run tsc and the full vitest run. All pass.**
- [ ] **Step 3: Commit** with `feat(frontend): posts on profiles, saved posts and admin queue`.

### Task 9: Privacy, Terms, browser check and dev log

**Files:**
- Modify: the Privacy and Terms content (find them under `features/content/` and `content/`), and `content/site.ts` (`legalLastUpdated` to the ship date only)
- Modify: `features/content/content.test.tsx`
- Modify: `docs/plateful-frontend-dev-log.txt`: a new PART 26, "VIDEO POSTS AND FEED". Lines at most 80 columns, CRLF, in the same sections as PART 25.

- [ ] **Step 1: Write failing content tests** for the Privacy "Posts" part (what is stored, watched posts used only to order the feed, re-encoding in the browser) and the Terms sentence. Implement. Run tsc, the full vitest run, `npm run build` and `npx oxlint`.
- [ ] **Step 2: Browser check** (by the controller, not a subagent). Run the backend and frontend. Then, with made-up data that is deleted afterwards:
  1. Post a real short clip and watch the shrink progress.
  2. Check the feed swipe, autoplay, mute, like, save, comment sheet, report and View recipe.
  3. Check the profile grid and the Saved Posts section.
  4. Check the admin queue's post entry with Dismiss.

  Do this at desktop and phone width, in light and dark. Confirm in the network panel that only the active video downloads. V16 must be live for this. If it is not, stop and ask the user to restart the backend.
- [ ] **Step 3: Write dev log PART 26** with: why it exists, your decisions, how it works, decisions taken along the way, checks done, not checked yet, deferred, and your manual steps. The manual steps are: set `SUPABASE_SERVICE_ROLE_KEY` on the backend, restart so V16 runs, and run `PostRepositoryDbTest` and `ContentReportRepositoryDbTest` with the password set.
- [ ] **Step 4: Commit** with `docs: dev log PART 26, video posts and feed`, plus a separate `docs: privacy and terms for video posts` commit for the content change.
