# Follows, profiles and blocking: design

Date: 3 December 2026. Sub-project 3 of 3 of the social plan. Sub-project 1,
reports and instant publishing (spec `2026-11-07`), and sub-project 2, video
posts and feed (spec `2026-11-08`), are merged and live (V15, V16).

## 1. Goal

Plateful is "TikTok for food". Sub-project 2 gave everyone one feed of
everyone's posts. This sub-project lets people choose whose posts they want
to keep up with, gives each person a public identity that is not their real
name, and lets anyone shut another person out.

What the user decided:

- A "Following" tab in the feed shows posts only from people you follow.
- Every person gets a username and an optional profile photo. Profiles show a
  follower count.
- Blocking.
- The username replaces the real name everywhere in public. A person's real
  name is visible only to them and to admins. Existing users pick a username
  on their next sign-in. The reason is the same one that deferred private
  messages: sign-ups start at 13, and real names of young users should not be
  public.
- Approach: plain `follows` and `blocks` tables; block filtering inside the
  database queries, not after them; follower counts counted on read; real
  names removed from the API answers, not only from the screen.

What the user accepted as proposed (Claude's proposals, approved in the
conversation):

- The Following tab is for signed-in people only. Following nobody shows
  "Follow cooks to see their posts here" with a link to the main feed.
- Follow buttons sit on profiles and next to the author's name in the feed.
- Profiles show "Followers" and "Following" counts to everyone. The lists
  behind them are visible only to the profile's owner.
- The browser crops and shrinks a profile photo to a small square before
  upload. Photos live in their own public `avatars` bucket. With no photo,
  the initial circle stays. Photos can be reported and removed by an admin.
- Blocking removes any follow between the two people, both ways. Neither
  sees the other's posts, comments or profile, and neither can follow the
  other. The blocked person is not told. A blocked list in settings allows
  unblocking.

## 2. Non-goals

- Private accounts and follow requests. Following is instant.
- Notifications ("X followed you").
- Searching for people. People are found through the feed, recipes and
  comments.
- Follower lists visible to other people.
- Suggested accounts, and ranking the feed by follows.
- Private messages (still deferred).
- Profile URLs by username (`/@name`). Profiles stay at `/users/:id`.
- Hiding blocked people's recipes from browse and search (see 4.5).

## 3. Data (migration V17)

```sql
ALTER TABLE users
    ADD COLUMN username    VARCHAR(20),
    ADD COLUMN avatar_path TEXT,
    ADD CONSTRAINT users_username_format
        CHECK (username ~ '^[a-z0-9._]{3,20}$');
CREATE UNIQUE INDEX users_username_key ON users (username);

CREATE TABLE follows (
    follower_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    followee_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (follower_id, followee_id),
    CHECK (follower_id <> followee_id)
);
CREATE INDEX idx_follows_followee ON follows (followee_id, created_at DESC);
CREATE INDEX idx_follows_follower_created ON follows (follower_id, created_at DESC);
ALTER TABLE follows ENABLE ROW LEVEL SECURITY;

CREATE TABLE blocks (
    blocker_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    blocked_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (blocker_id, blocked_id),
    CHECK (blocker_id <> blocked_id)
);
CREATE INDEX idx_blocks_blocked ON blocks (blocked_id);
ALTER TABLE blocks ENABLE ROW LEVEL SECURITY;

-- profile reports: a fourth report target, with a snapshot of what was reported
ALTER TABLE content_reports
    ADD COLUMN reported_user_id     UUID REFERENCES users(id) ON DELETE CASCADE,
    ADD COLUMN reported_username    VARCHAR(20),
    ADD COLUMN reported_avatar_path TEXT;
-- replace content_reports_check so exactly one of recipe_id, comment_id,
-- post_id, reported_user_id is set
-- replace the state check so state is one of 'open', 'dismissed', 'actioned'
-- one OPEN profile report per reporter per person (they may report again
-- after the earlier report is closed)
CREATE UNIQUE INDEX content_reports_open_user_per_reporter
    ON content_reports (reporter_id, reported_user_id)
    WHERE state = 'open' AND reported_user_id IS NOT NULL;
CREATE INDEX idx_reports_open_user ON content_reports (reported_user_id)
    WHERE state = 'open';

-- usernames an admin reset: nobody can pick them again
CREATE TABLE retired_usernames (
    username   VARCHAR(20) PRIMARY KEY,
    retired_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
ALTER TABLE retired_usernames ENABLE ROW LEVEL SECURITY;
```

- `actioned` is new: it marks reports closed by Remove photo or Reset
  username, so the queue history shows which action was taken. (Claude's
  call.) Recipe, comment and post reports keep their existing rules.

- Usernames are stored lower case; the format check enforces it. The API
  lower-cases input before checking it, so "Ana.Cooks" becomes "ana.cooks".
- `username` stays nullable, because existing rows have none. The API makes
  it required for every new profile and every profile edit.
- RLS is enabled with no policies, like `content_reports`: only the backend
  reads these tables.
- The `avatars` bucket is set up by a SQL file the user runs once in the
  Supabase SQL editor, `docs/supabase/avatars-storage.sql`, following
  `recipe-videos-storage.sql`: public read, insert, select and delete only
  in the person's own folder (`{userId}/...`), 200 KB limit,
  `image/jpeg` and `image/webp`.

## 4. Rules

### 4.1 Usernames

- 3 to 20 characters: lower-case letters, digits, `.` and `_`. It cannot
  start or end with `.`, and cannot contain `..`.
- Reserved names are refused: `admin`, `administrator`, `plateful`,
  `support`, `help`, `moderator`, `mod`, `staff`, `official`, `system`,
  `null`, `undefined`, `me`. (Claude's call; the list lives in one place.)
- Unique. A taken name answers "That username is taken." A name in
  `retired_usernames` answers the same.
- A person with no username yet (existing users before their next visit, or
  after an admin reset) is shown in public as "Plateful cook", with the
  initial circle "P", still linking to their profile. The API sends
  `username: null`; the frontend renders the placeholder. (Claude's call:
  a backfilled generated name would be public under a name the person never
  chose, and hiding their content would hide recipes others rely on.)
- `GET /api/users/username-available?username=` answers
  `{ available, reason }` for the form's live check. Signed in only: in
  `SecurityConfig` it must be declared before the public `GET /api/users/*`
  rule, or that rule opens it to everyone.
- A person can change their username at any time in settings. The old name is
  free at once. (Claude's call: no cooldown, because links use ids, not
  names.)

### 4.2 Real names leave the API

- `UserDisplayDto` becomes `{ id, username, avatarUrl }`. It is what every
  public answer uses: recipes, ratings, comments, comment reactions, posts,
  public profiles.
- `PostDto.authorName` becomes `authorUsername` plus `authorAvatarUrl`.
- `MyProfileDto` keeps `firstName` and `lastName` and adds `username`,
  `avatarUrl`. It goes only to the person themself.
- The admin Reports queue (`ReportedItemDto`) shows both the username and
  the real name. Admins need the real name.
- `CookbookDto` is shown only to its owner, so it keeps the real name.
- Removal emails go to the person themself and keep the real name.
- No public answer anywhere contains `firstName` or `lastName`. A test checks
  this across the public endpoints (see 7).

### 4.3 Profiles and photos

- `GET /api/users/{id}` answers
  `{ id, username, avatarUrl, followerCount, followingCount, followedByMe,
  blockedByMe }`. The last two are false for signed-out visitors.
- Counts are `COUNT(*)` on `follows` using its indexes, and they leave out
  pairs where either side has blocked the other (blocking deletes those
  follows anyway, see 4.5).
- Photo upload:
  1. The browser lets the person pick an image, crops it to a centred square
     (the person can drag to choose the square), and draws it at 256 × 256 on
     a canvas, exported as WebP at quality 0.8 (JPEG where the browser cannot
     export WebP). Typically 15 to 40 KB.
  2. It uploads to `avatars/{userId}/{uuid}.webp`.
  3. `PUT /api/users/me/avatar` with `{ path }` saves it. The backend checks
     the path is in the person's own folder and the bucket, and that the file
     exists. It then deletes the previous photo file.
  4. `DELETE /api/users/me/avatar` removes the photo and its file.
- The file deleter from sub-project 2 (`PostFileDeleter`) is generalised to
  take the bucket name, so photos are deleted the same way.
- The storage guard from sub-project 2 also applies: when storage is nearly
  full, new photos are refused with "Photo uploads are paused while we free
  up space."
- `avatarUrl` is the public URL of the file, or null.

### 4.4 Follows

- `PUT /api/users/{id}/follow` and `DELETE /api/users/{id}/follow`.
  Signed in, idempotent. Following yourself answers 400. Following someone
  in a block with you (either way) answers 404, as if they did not exist.
- `GET /api/users/me/followers?page=` and `GET /api/users/me/following?page=`
  list `UserDisplayDto` rows, newest first, 20 a page. Owner only, by
  construction (`me`).
- Rate limit: 200 follows a day per person (Claude's call, to stop scripted
  mass-following; the same counter style as posting).

### 4.5 Blocking

- `PUT /api/users/{id}/block` and `DELETE /api/users/{id}/block`. Signed in,
  idempotent. Blocking yourself answers 400.
- Blocking deletes both follow rows between the two people in the same
  transaction. Unblocking does not restore them.
- `GET /api/users/me/blocked?page=` lists the people you blocked, for the
  settings page.
- "In a block" below means either person has blocked the other. For two
  people in a block:
  - Feeds (main and Following): neither sees the other's posts.
  - `GET /api/posts/{id}` for the other's post answers 404.
  - Comments: neither sees the other's comments, on any recipe or post,
    with one exception: the owner of a recipe or post sees every comment on
    it, so they can still delete old comments from someone in a block with
    them (the user's call, 4 December 2026).
    Neither can comment on the other's recipes or posts: 403 with "You can't
    comment here."
  - Ratings: the rating list leaves out the other's ratings. The recipe's
    average stays as it is.
  - Profile: `GET /api/users/{id}` and the person's recipe and post lists
    answer 404 to the blocked person. The blocker sees a stub instead:
    `{ id, username, blockedByMe: true }` with no counts, photo or content,
    so they can unblock from the profile.
  - Likes and saves already made stay, and like and comment counts are
    unchanged (Claude's call: counts stay global, like likes; a list one
    comment shorter than its count is acceptable).
  - Saved posts: the saved list leaves out the other person's posts while
    the block lasts. They come back after an unblock.
  - Acting by id on the other person's post or comment (like, save, view,
    comment, react, report) answers 404, as if it did not exist. Reaction
    lists ("who reacted") leave the other person out.
  - Recipes in browse and search stay visible (non-goal; recipes are
    reference content, and filtering the recipe search Specification is a
    bigger change). Opening a blocked person's recipe page works, but its
    comments and ratings follow the rules above.
- All of this is enforced in the database queries with a
  `NOT EXISTS (SELECT 1 FROM blocks ...)` condition for both directions, so
  paging stays correct. The feed query (`PostRepository.feedPage`) is native
  SQL; the comment queries in `RecipeCommentRepository` are JPQL, and the
  condition is added there in JPQL.
- Signed-out visitors see everything that is live; blocks apply only to
  signed-in viewers.
- Blocks never filter what an admin sees. An admin viewing a reported
  person's post, comment or profile always gets it, even if that person
  blocked the admin's account. A person can still block an admin account; it
  only stops follows between them. (Claude's call: moderation must not be
  escapable by blocking the moderator.)

### 4.6 The Following feed

- `GET /api/posts/feed?session=&cursor=&following=true`, signed in. The
  same query as the main feed (`PostRepository.feedPage`) with one more
  condition: the author is someone the viewer follows. Order, sessions,
  watched/unwatched groups and keyset paging are the same.
- `following=true` signed out answers 401.

### 4.7 Profile reports

- The existing `POST /api/reports` with a new `userId` target (exactly one of
  `recipeId`, `commentId`, `postId`, `userId`), the usual reason and note, signed in.
  One open report per reporter per person; after an admin closes it, the
  same person can report again (a new photo or name may be a new problem).
  You cannot report yourself.
- Each report stores the username and photo path the person had when it was
  made. The admin sees the current photo and name next to the reported
  ones. "Remove photo" removes the current photo only if it is still the
  reported one; otherwise the admin is told "The photo has changed since
  this report." and can Dismiss or look again. The reported photo file may
  already be gone; the admin then sees "Photo already replaced."
- Profile reports never hide anything automatically. (Claude's call: a photo
  or username is not content that hurts by staying up a few hours, and an
  automatic hide lets three accounts erase someone's identity.)
- They appear in the admin Reports queue as a "Profile" item showing the
  photo, the username and the real name. The admin can:
  - **Remove photo**: clears `avatar_path`, deletes the file, marks the open
    reports `actioned`, and emails the person the reason.
  - **Reset username**: adds the name to `retired_usernames`, sets
    `username` to null (so the person must pick a new one on their next
    visit), marks the open reports `actioned`, and emails them.
  - **Dismiss**: marks the open reports `dismissed`.

## 5. Existing users and sign-up

- `GET /api/users/me` already answers 404 when no profile exists, which the
  frontend reads as `needs-profile`. A profile with `username` null now
  gives a new status, `needs-username`.
- `needs-username` sends the person to `/choose-username` from any page,
  the same way `needs-profile` sends them to `/complete-profile`. The page
  says "Pick a username. This is the name people see on your posts, recipes
  and comments. Your real name stays private." It has the live availability
  check.
- `/complete-profile` (new sign-ups) asks for first name, last name and
  username together, with the same text under the username.
- `PUT /api/users/me` takes `firstName`, `lastName` and `username`.
- The backend enforces it too, not only the redirect: while `username` is
  null, every endpoint that publishes or acts in public (create or edit a
  recipe, post or comment; rate; react; follow; report; upload a photo)
  answers 403 with `{ code: "username_required" }` and "Pick a username
  first." Reading, saving, liking, blocking, settings and `PUT /me` stay
  open. (Claude's call: the frontend redirect alone would let a reset user,
  or anyone calling the API directly, keep publishing without a name.)

## 6. Screens

### 6.1 Feed

- Two tabs at the top of `/feed`, over the video: "For you" (the current
  feed) and "Following". The Following tab shows only when signed in. The
  chosen tab is kept in the URL (`/feed?tab=following`) so back and refresh
  keep it.
- Following someone with no posts yet, or whose posts are all watched, ends
  with "You're all caught up."
- Following nobody: "Follow cooks to see their posts here." with a "Go to
  For you" button.
- Next to the author's username at the bottom left: the photo (or initial)
  and a small "Follow" button when the viewer does not follow them and is not
  the author. It turns into "Following" for the visit and disappears on the
  next load.
- The More menu gets "Block @name" for others' posts, with a confirm dialog:
  "Block @name? They won't be able to see your posts, comments or profile,
  and you won't see theirs. They won't be told." After blocking, the feed
  skips their posts from then on (the current list is filtered in place).

### 6.2 Profiles

- `ProfileHeader` shows the photo, or the initial of the username, then
  `@username` as the heading, then "N followers · N following", then the
  recipe count as now.
- Public profile: a Follow / Following button (Following shows "Unfollow"
  on hover and focus) and a More menu with "Report" and "Block".
- My profile: the counts are links to `/me/followers` and
  `/me/following` (my profile lives at `/me`). My real name shows under the username with "Only you
  can see your name." An "Edit profile" button opens settings.
- Followers page: a list of photo + username rows linking to profiles.
  Following page: the same, each with an Unfollow button.
- Blocked profile (the blocker's view): "You blocked @name." with an
  Unblock button. The blocked person sees the normal "not found" page.

### 6.3 Settings

- Profile section: photo (Change, Remove), username (with availability
  check), first and last name ("Only you and Plateful admins can see your
  name.").
- Blocked accounts section: a list with Unblock buttons; empty state "You
  haven't blocked anyone."
- Where settings live today is left to the builder; the existing profile
  editing page is the natural home.

### 6.4 Everywhere names appear

- Recipe credit, comments, ratings, comment reactions, cookbooks list,
  header menu: show `@username` (and the small photo where a name already
  has an initial circle). A grep for `firstName` in the frontend must find
  only the signed-in person's own profile, settings, complete-profile and
  admin.

### 6.5 Admin

- The Reports queue shows "Profile" items as in 4.7.

### 6.6 Privacy and Terms

- Privacy: usernames, photos and follower counts are public; real names are
  visible only to the person and admins; who you follow and who follows you
  is visible only to you (others see counts); blocking is private; photos
  are stored in Supabase Storage and deleted when removed or replaced.
- Terms: usernames and photos must follow the same content rules as posts;
  admins can remove a photo or reset a username.
- `SITE.legalLastUpdated` moves to the release date.

## 7. Testing

- Backend unit and controller tests for every endpoint and rule above,
  including: username format, reserved names, case folding, taken name;
  follow/unfollow idempotency, self-follow, follow across a block; block
  removes follows both ways; 404 and 403 answers across a block; profile
  report actions.
- A public-answer test: call each public endpoint that returns people
  (recipe, recipe list, comments, ratings, post, feed, public profile, user
  posts, user recipes) and assert that no JSON field named `firstName` or
  `lastName` appears anywhere, including for an author whose `username` is
  null.
- The `username_required` guard on every endpoint listed in section 5, and
  the admin exemption from block filtering.
- Profile reports: re-reporting after close, the snapshot, "photo has
  changed", and retired usernames refused.
- DbTests on real Postgres (same annotations as `RecipeCuisineQueryDbTest`,
  writes only inside the rolled-back transaction):
  - Following feed: only followed authors; order and paging as the main
    feed.
  - Blocks in both directions remove posts from both feeds and comments
    from both comment queries, with correct page sizes.
  - Counts leave out nothing else; unique and check constraints on V17.
  - The DbTests must not assume the live tables are empty or full (lesson
    from sub-project 2's feed test).
- Frontend tests (Vitest + MSW): tabs and URL state, Following empty state,
  follow button in the feed, block confirm and in-place filtering, profile
  header with and without photo, the username pages with the availability
  check, the `needs-username` redirect, settings, followers and following
  pages, photo crop and shrink (with the canvas mocked), and no real name
  rendered on public screens.

## 8. Manual steps for the user

1. Run `docs/supabase/avatars-storage.sql` once in the Supabase SQL editor.
2. Restart the backend after merging so V17 runs.
3. Sign in with an existing account: you should land on "Pick a username".

## 9. Review focus

1. No real name in any public answer.
2. Blocks enforced in the queries in both directions, with paging intact.
3. The Following feed reuses the main feed query rather than copying it.
4. Avatar paths checked to the person's own folder; old files deleted.
5. Existing users cannot get past `needs-username`.
6. No emojis in the UI.

## 10. Left to the builder

- The crop interaction's exact look and controls.
- Where settings live in the existing profile pages.
- Query shapes, as long as the block and follow conditions are in SQL.
- Error copy not given above, in the style of the existing pages.
