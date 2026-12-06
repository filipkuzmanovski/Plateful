# Social polish Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Fix what the user found while testing follows, profiles and blocking, add a people search, and clear the fixes parked in dev log PARTs 25 to 27.

**Architecture:** Small, independent changes on branch `fix/social-polish`, each one task with its own tests. Database changes go in new Flyway migrations (V18 onward).

**Tech Stack:** Spring Boot 4 / Java 21 / Hibernate 7 / Flyway on Supabase Postgres + Storage; React 19, TypeScript, Vite, TanStack Query 5, Vitest, MSW.

**Spec:** No separate spec. The binding sources are the spec of the previous sub-project,
`docs/superpowers/specs/2026-12-03-follows-profiles-and-blocking-design.md`, plus the user's decisions of 6 December 2026 below. Where they differ, the user's decisions win.

User's decisions (6 December 2026):
- Usernames keep the capitals the person types. `Filip` shows as `Filip` everywhere. Uniqueness, reserved names and retired names compare case-insensitively, so `filip` and `Filip` are the same name.
- Admins stay exempt from blocks (no change).
- Recipes stay visible across a block (no change).
- Comment authors open the author's profile.
- People can be searched by username.

## Global Constraints

- Backend: `export JAVA_HOME="$USERPROFILE/.jdks/ms-21.0.9"`, run from `RecipeAppBackend/`: `./mvnw -q test -Dtest=<Classes>`. **Never unfiltered.** Read counts from `target/surefire-reports` after clearing it.
- Before any backend compile run the spoonacular check in `docs/ai-features-handoff.md` section 6; if it prints `True`, stop.
- DbTests: exactly the annotations of `RecipeCuisineQueryDbTest` (`@Tag("db")`, `@EnabledIfEnvironmentVariable(named = "SUPABASE_DB_PASSWORD", matches = ".+")`, `@DataJpaTest`, `@AutoConfigureTestDatabase(replace = NONE)`, `@TestPropertySource(properties = "spring.flyway.enabled=false")`), no `@Import`, writes only inside the rolled-back transaction, never assume live tables are empty or full. Never print the password.
- Flyway is disabled in DbTests: a new migration reaches the live database only when the user restarts the backend after merging. Never apply migration SQL by hand. A DbTest that needs a new migration must skip itself (JUnit `Assumptions`) while the migration is not live, never fail.
- Frontend: from `recipe-app-frontend/`, `npx vitest run <files>`; `npx tsc -b` before committing.
- No emojis in the UI (`expectNoEmoji()` from `src/test/noEmoji.ts` in every new screen test).
- No public JSON answer contains `firstName` or `lastName`.
- Username format: 3 to 20 characters from `A-Z a-z 0-9 . _`, not starting or ending with `.`, no `..`. Reserved (case-insensitive): `admin, administrator, plateful, support, help, moderator, mod, staff, official, system, null, undefined, me`.
- Placeholder for a null username: "Plateful cook", initial "P".
- Admins are exempt from blocks (`Blocks.between`, `Blocks.viewerForQueries`); keep it that way.
- Stage explicit paths only. Commit messages end with `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.
- Never put the service-role key in the frontend. Never edit `.idea/`.
- `recipe-app-frontend/src/content/site.ts`, `recipe-app-frontend/src/features/ai/cook.test.tsx` and `tools/dataset/README.md` carry the user's own uncommitted edits. Never stage or change them.
- Each task adds its own short entry to a new dev log section `PART 28 — SOCIAL POLISH` at the end of `docs/plateful-frontend-dev-log.txt` (Task 1 creates the heading in the file's existing style).

## Review Focus

- A person whose stored username is lowercase today (`mikica`) must keep working: sign-in, profile, saving their profile without changing the name.
- Two people saving `Filip` and `filip` at the same moment: exactly one wins; the other gets "That username is taken."
- People search with characters that mean something to SQL `LIKE` (`_`, `%`, `\`) must match them literally.
- A comment by someone with no username still opens their profile.
- Unhiding after reporters delete their accounts must never unhide something an admin removed or something that still has open reports.

---

### Task 1: Usernames keep their capitals

**Files:** a new migration `V18__username_case.sql`; `profile/UsernameRules.java`, `profile/UsernameGuard.java`, `UserRepository`, `RetiredUsernameRepository`, `UserService`, `AdminModerationService` (the reset and the reported-name retire), and their tests; frontend `features/profile/UsernameField.tsx` and its tests; Privacy, Terms or help copy that says usernames are lowercase.

- V18: replace the format check with `^[A-Za-z0-9._]{3,20}$`; replace the unique index `users_username_key` with a unique index on `lower(username)`; retired names compared by `lower(...)` (store them lower-cased, or index `lower(username)`; implementer's choice, stated in the report). Keep every other V17 rule. Existing rows are lowercase already, so no data change.
- Backend: stop lower-casing on save. Every lookup and comparison (availability check, taken, reserved, retired, reset, reported-name retire, `findByUsername`) is case-insensitive. A unique-index violation on save still answers "taken".
- A person may change only the case of their own name (`filip` to `Filip`); that is not "taken".
- Frontend: the field keeps what is typed; the format regex allows `A-Z`. The `current` comparison that lets a person keep their own name is case-sensitive for "unchanged" but a case-only change of your own name must still check as available.
- Tests: save `Filip` and read back `Filip`; `filip` taken when `Filip` exists (and the reverse); reserved `Admin` refused; retired `Bob` blocks `bob`; case-only change of own name allowed; frontend typing `Filip` keeps `Filip`. A DbTest for the new unique index that skips while V18 is not live.

### Task 2: Comment authors open their profile

**Files:** `features/recipe/CommentsSection.tsx`, `features/feed/FeedComments.tsx`, the "who reacted" list if it shows names, and their tests.

- The author's avatar and name in every comment list link to `/users/{authorId}`. Your own comment links to `/me`. A null username shows "Plateful cook" and still links.
- If the comment DTO lacks the author id, add it (backend `RecipeCommentDisplayDto`, user id only, never names).
- Tests: clicking the author name in a recipe comment and in a feed comment navigates to the profile.

### Task 3: People search

**Backend:** `GET /api/users/search?q=` — public (signed out allowed). `q` is trimmed; 1 to 20 characters, else 400. Matches usernames that contain `q`, case-insensitive, with `LIKE` wildcards escaped. People whose username starts with `q` come first, then alphabetical (case-insensitive). At most 20 results, no paging. Leaves out people with no username and, for a signed-in non-admin viewer, anyone in a block with them either way. Each result: `{ id, username, avatarUrl, followerCount }`.

**Frontend:** on the home (browse) page, when the search box has a query, a "People" row shows up to 8 matches above the recipe results: avatar, username, follower count ("1 follower" / "N followers"), each linking to the profile (`/me` for yourself). No row when there are no matches. Recipe search behaves as before.

Tests: backend ordering, escaping of `_` and `%`, block filter both ways, admin sees blocked people, anonymous allowed, 400 for empty and 21-character queries; frontend row shown with matches, hidden without, links correct.

### Task 4: Blocked authors' comments on your own content

Parked in PART 27. On your own recipe or post you now see comments by people in a block with you; Like, Dislike and Report on those answer 404. Add a boolean `authorInBlock` to the comment display DTO, true only when the viewer is in a block with the comment's author (never true for admins or anonymous). The frontend hides Like, Dislike and Report on such a comment and keeps Delete. Tests on both sides.

### Task 5: Comment counts leave out hidden comments

Parked in PART 25. Every comment count shown to people (recipe cards, recipe page, post overlay) counts only shown comments (`hidden_at IS NULL`). Tests: a hidden comment does not change the count.

### Task 6: Hidden items come back when their reports are gone

Parked in PART 25. A recipe, post or comment hidden by reports, whose open reports all disappear because the reporters deleted their accounts, leaves the admin queue but stays hidden. Find how account deletion removes report rows (backend code or database cascade) and make such an item shown again once it has no open reports left. Never unhide an item an admin removed, or one that still has an open report. If a database trigger is needed it goes in a new migration. Tests prove both the unhide and the two "never" cases.

### Task 7: Deleted accounts leave no files behind

Parked in PART 26. Find how an account is deleted. When it is, the files of that person's posts (video and poster), their profile photo, and any other storage objects the app keeps per user are deleted from Supabase Storage after the database delete commits, the same way a single post delete removes its files today. A storage failure is logged and never blocks the account deletion. Tests with the storage client mocked.

### Task 8: Upload percentage

Parked in PART 26. While a post video uploads, the button or status reads "Uploading video… 42%" (whole numbers, updated as bytes go up). Use whatever the current upload path allows (for example an `XMLHttpRequest` upload with `upload.onprogress`, or the storage client's progress option if it has one); keep the service-role key out of the frontend. Tests: a mocked upload reporting progress shows the percentage.

### Task 9: Admin Open link jumps to the comment

Parked in PART 25. In the admin Reports queue, Open on a reported comment goes to the page holding it and brings that comment into view: a recipe comment at `/recipes/{id}?comment={commentId}`, a post comment at `/posts/{id}?comment={commentId}` with the comments panel open. If the comment is not on the first loaded page, load pages until it is found or the list ends; if it is not found, the page simply shows as usual. The comment gets a brief highlight. Tests for both kinds.
