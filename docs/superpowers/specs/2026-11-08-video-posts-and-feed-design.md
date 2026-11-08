# Video posts and feed: design

Date: 8 November 2026. Sub-project 2 of 3 of the social plan. Sub-project 1,
reports and instant publishing (spec `2026-11-07`), is merged. Sub-project 3,
follows with a Following feed, comes next. Each gets its own spec, plan and
build.

## 1. Goal

Plateful should feel like "TikTok for food". People post short food videos
that go live at once, and everyone can swipe through them in a full-screen
feed, liking, saving and commenting as they go. Posts use the reporting and
hiding from sub-project 1 from their first day. Everything has to fit the
free Supabase plan.

What the user decided:

- A post is a separate short post, not part of a recipe: one video (up to 60
  seconds and 50 MB, as for recipe videos) and a caption. No photo posts.
- Posts go live at once. They can be reported, hide at 3 reports and appear
  in the admin Reports queue with Remove and Dismiss.
- The feed is vertical and full screen, one video at a time, autoplaying,
  with like, save and comment controls over the video.
- The feed shows video posts only, not recipe videos.
- Feed order: posts you have not watched come first, newest first, then the
  ones you have watched, newest first.
- Posts have their own likes, saves and comments. Comments work exactly like
  recipe comments: edit, like or dislike reactions, report, hide at 3
  reports.
- A post can link to one live recipe by any author. A "View recipe" button
  shows while that recipe is live.
- Free plan: the browser shrinks each clip before upload, the backend stops
  new posts when storage is nearly full, and the feed loads only what is on
  screen.
- Approach: comments and reports share their existing tables with posts,
  rather than getting parallel post tables.
- Follows and a Following feed are sub-project 3. Private messages are
  deferred.

## 2. Free plan limits

Checked on 8 November 2026 at supabase.com/pricing and the Supabase docs.

| Limit | Free plan |
|---|---|
| File storage | 1 GB for the whole project |
| Egress | 5 GB a month, plus 5 GB a month of cached egress |
| Largest file | 50 MB |
| Database | 500 MB |

Going over gives an email and a grace period, then restrictions (requests
refused, read-only, pausing) until the next billing month. Storage is the
real limit: unshrunk phone clips of 30 to 50 MB would fill 1 GB in about 20
posts. Shrunk to 720p at about 1.5 Mbit/s, a 60-second clip is about 12 MB.

## 3. Data (migration V16)

```sql
CREATE TABLE posts (
    id                     UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id                UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    caption                VARCHAR(300),
    video_path             TEXT NOT NULL,
    video_poster_path      TEXT NOT NULL,
    video_duration_seconds SMALLINT NOT NULL
                           CHECK (video_duration_seconds BETWEEN 1 AND 60),
    recipe_id              UUID REFERENCES recipes(id) ON DELETE SET NULL,
    hidden_at              TIMESTAMPTZ,
    created_at             TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at             TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_posts_created ON posts (created_at DESC, id DESC);
CREATE INDEX idx_posts_user_created ON posts (user_id, created_at DESC);

CREATE TABLE post_likes (
    user_id    UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    post_id    UUID NOT NULL REFERENCES posts(id) ON DELETE CASCADE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, post_id)
);
CREATE INDEX idx_post_likes_post ON post_likes (post_id);

CREATE TABLE post_saves (
    user_id    UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    post_id    UUID NOT NULL REFERENCES posts(id) ON DELETE CASCADE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, post_id)
);
CREATE INDEX idx_post_saves_user_created ON post_saves (user_id, created_at DESC);

CREATE TABLE post_views (
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    post_id UUID NOT NULL REFERENCES posts(id) ON DELETE CASCADE,
    seen_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, post_id)
);

-- Comments belong to a recipe or a post.
ALTER TABLE recipe_comments ALTER COLUMN recipe_id DROP NOT NULL;
ALTER TABLE recipe_comments
    ADD COLUMN post_id UUID REFERENCES posts(id) ON DELETE CASCADE,
    ADD CONSTRAINT recipe_comments_one_parent
        CHECK ((recipe_id IS NULL) <> (post_id IS NULL));
CREATE INDEX idx_recipe_comments_post_id ON recipe_comments (post_id);

-- Reports can name a post.
ALTER TABLE content_reports
    ADD COLUMN post_id UUID REFERENCES posts(id) ON DELETE CASCADE,
    ADD CONSTRAINT content_reports_reporter_id_post_id_key UNIQUE (reporter_id, post_id);
ALTER TABLE content_reports DROP CONSTRAINT content_reports_check;
ALTER TABLE content_reports ADD CONSTRAINT content_reports_check CHECK (
    num_nonnulls(recipe_id, comment_id, post_id) = 1);
CREATE INDEX idx_reports_open_post ON content_reports (post_id) WHERE state = 'open';

ALTER TABLE posts      ENABLE ROW LEVEL SECURITY;
ALTER TABLE post_likes ENABLE ROW LEVEL SECURITY;
ALTER TABLE post_saves ENABLE ROW LEVEL SECURITY;
ALTER TABLE post_views ENABLE ROW LEVEL SECURITY;
```

V15's one-of-two check on `content_reports` got the name Postgres chose,
`content_reports_check`, which `ContentReportRepositoryDbTest` already asserts.
V16 replaces it with a one-of-three check under the same name, so that test
keeps passing.

The table keeps the name `recipe_comments` to avoid touching every query.
Every existing comment query filters by `recipe_id`, so post comments never
show up in them. A test checks this.

Files go in the existing `recipe-videos` bucket with the same paths: the clip
as `{userId}/{uuid}.mp4` and the poster as `{userId}/{uuid}.jpg`. Nothing new
needs to run in the Supabase SQL editor.

## 4. Rules

### 4.1 Posting

`POST /api/posts` with `{ caption, recipeId, video: { path, posterPath,
durationSeconds } }`, signed in, with the MFA filter guarding it like other
writes.

- The caption is trimmed. Blank means none. It can be up to 300 characters,
  otherwise 400, code `invalid_post`.
- The video paths and duration go through the same check as recipe videos
  (`RecipeVideoPaths.validate`): your own folder, a valid file name and 1 to
  60 seconds. Otherwise the existing 400 from `InvalidVideoException`, with
  the message under `errors.video`.
- `recipeId`, if given, must be a live recipe (`status = 'approved' AND
  hidden_at IS NULL`). Otherwise 400, code `invalid_recipe`.
- At most 5 posts per person per rolling 24 hours, counted from `posts`. The
  6th gives 429, code `post_limit`.
- **Storage guard.** The backend adds up `(metadata->>'size')::bigint` over
  every row of `storage.objects`, across all buckets. If the total is above
  `app.storage.post-budget-bytes`, which defaults to 900 MB, the answer is
  507, code `storage_full`. The total already includes the new post's files,
  since they were uploaded before this call.
- `GET /api/posts/can-post` runs the guard and the daily limit without
  creating anything. It answers `{ allowed, reason }`, where reason is null,
  `storage_full` or `post_limit`. The posting page calls it before
  uploading.
- A new post is live at once. The answer is the post as the feed shows it.

### 4.2 Editing and deleting

- `PUT /api/posts/{id}` with `{ caption, recipeId }`, author only (otherwise
  403). It applies the same caption and recipe checks. The video never
  changes. A hidden post stays hidden after an edit.
- `DELETE /api/posts/{id}`, author only. It deletes the post with its likes,
  saves, views, comments and reports through the cascades, then deletes the
  files after commit (4.7).
- Editing, deleting, reporting, dismissing and admin removal of a post take a
  `PESSIMISTIC_WRITE` lock on the post row. For a post comment the order is
  the post first, then the comment, matching recipes.

### 4.3 Visibility

A post is live when `hidden_at IS NULL`.

- `PostVisibility.canSee(post, viewer)`: live, or the viewer is its author,
  or an admin on aal2.
- To anyone else a hidden post is a 404, code `unavailable`.
- Likes, saves, comments and reactions on a hidden post are refused (404,
  code `unavailable`), for its author and admins too, as for recipes.
- The recipe link shows only when that recipe is live right now. Otherwise
  the post shows no link, and the post itself is not affected.

### 4.4 The feed

`GET /api/posts/feed?session=<ISO time>&cursor=<opaque>`, open to everyone.
A page holds 10 posts.

- It shows live posts with `created_at <= session`. The server sets `session`
  on the first page, which leaves it out, and returns it with every page. The
  client sends it back for the rest of the visit, so posts created or watched
  during the visit do not move or repeat. Using the server's clock means a
  client clock that runs ahead cannot do that either.
- Signed in, the order is: posts with no view before `session` first, then
  posts viewed before `session`, each part newest first by `(created_at,
  id)`. Signed out, the order is newest first.
- The cursor is keyset paging on `(watched group, created_at, id)`, encoded
  as an opaque string. A bad cursor gives 400.
- Each item has: id, caption, video URL, poster URL, duration, author id and
  name, posted date, like count, comment count (live comments only), whether
  you liked it, whether you saved it, the linked recipe's id and title when
  live, and whether it is yours.
- `GET /api/posts/{id}` returns one post in the same shape, following 4.3.
  The page at `/posts/:id` shows it first, then continues with the feed.
- `PUT /api/posts/{id}/view`, signed in, records a view. An existing view
  keeps its first `seen_at`. The client sends it after 2 seconds of playing
  on screen, once per post per visit.

### 4.5 Likes, saves and comments

- `PUT` and `DELETE /api/posts/{id}/like` and `/api/posts/{id}/save`, signed
  in, idempotent. They refuse a hidden post (4.3).
- `GET /api/users/me/saved-posts?page=` lists your saved posts that you can
  see, newest saved first. A saved post that has since been hidden is left
  out.
- Post comments go through `CommentService` with the same rules as recipe
  comments:
  - `GET /api/posts/{id}/comments` lists them;
  - `GET /api/posts/{id}/comments/reactions/me` gives your reactions;
  - `POST /api/posts/{id}/comments` adds one.

  Editing, deleting and reactions use the existing `/api/comments/{id}`
  endpoints, which find the parent (recipe or post) from the comment.
- A hidden comment is left out of lists for everyone except its author and
  admins, as in sub-project 1.

### 4.6 Reports and the admin queue

- `POST /api/reports` accepts `postId` as a third choice. Exactly one of
  `recipeId`, `commentId` and `postId` must be set. All the rules from
  sub-project 1, 3.3 apply: reasons, note, visible to the reporter, not your
  own, once per person, 20 a day. The third distinct reporter hides the post.
  Reporting a post comment locks the post, then the comment.
- `GET /api/reports/mine` accepts `postId`, and `commentIds` covers post
  comments too.
- The admin queue (`GET /api/admin/reports`) includes posts, with kind
  `post`, the caption as text and the poster URL. A comment entry carries
  either `recipeId` or `postId`.
- `POST /api/admin/reports/posts/{id}/dismiss` works like the recipe dismiss:
  open reports become dismissed and `hidden_at` is cleared. With no open
  reports it gives 409, code `already_handled`.
- `POST /api/admin/posts/{id}/remove` with a reason works like the recipe
  remove. It deletes the post, emails the reason to the author after commit
  and deletes the files after commit. The comment remove endpoint works for
  post comments unchanged.

### 4.7 Deleting files

- After a post is deleted, by its author or by an admin, the backend deletes
  its clip and poster through the Supabase Storage API (`DELETE
  /storage/v1/object/recipe-videos` with both paths), in an after-commit
  listener.
- This uses a new `SUPABASE_SERVICE_ROLE_KEY` environment variable, which the
  user sets on the backend. When it is missing or the call fails, the backend
  logs a warning and continues. The delete never fails because of storage.
- The key is read only from the environment, and never logged or sent to the
  browser.

## 5. Shrinking in the browser

- A `shrinkVideo(file, onProgress)` wrapper around Mediabunny (MPL-2.0, npm
  `mediabunny`, exact version pinned) converts the clip to MP4 (H.264 video,
  AAC audio):
  - video at most 720 pixels on its short side, about 1.5 Mbit/s;
  - audio at 96 kbit/s.
- When the shrunk file is not smaller than the original MP4, the original is
  used.
- When the browser cannot shrink (no WebCodecs, or the conversion fails), a
  clip of up to 20 MB uploads unchanged. A bigger one is refused with "Your
  browser can't shrink this video. Try a shorter clip or another browser."
- The picker's existing checks run first: MP4, WebM or MOV, up to 50 MB and
  60 seconds, and plays in the browser. The poster is taken from the clip as
  `VideoPicker` does now.
- Uploads set `cacheControl` to one year. The files never change, because
  every upload gets a new name.

## 6. Screens

### 6.1 The feed

- `/feed`, with a "Feed" link in the header and menu for everyone.
- Full screen, one post per screen, vertical scroll snapping. Swipe, the
  arrow keys or the scroll wheel move to the next post. On wide screens the
  video sits in a centred 9:16 column on a dark backdrop.
- Only the post on screen has its video loaded and playing. The next post's
  video has `preload="metadata"`. The others show only their poster image.
  An `IntersectionObserver` picks the post on screen.
- Videos start muted, because browsers block autoplay with sound, and they
  loop. Tapping the video pauses or plays it. A speaker button turns sound on
  for the rest of the visit.
- Right side, top to bottom:
  - like, with its count;
  - comments, with the count;
  - save;
  - share, which copies the `/posts/:id` link;
  - a More menu: Report for others' posts; Edit and Delete for your own.

  Signed-out visitors who press like, save or comment go to sign in, as on
  recipes.
- Bottom left: the author's name, linking to their profile; the caption on
  two lines, which a tap expands; and "View recipe" when the linked recipe is
  live.
- Comments open as a sheet sliding up over the bottom of the screen on narrow
  screens, and as a side panel on wide screens. They reuse the recipe comment
  components, pointed at the post endpoints.
- A post's author sees "Hidden while an admin looks at reports." over their
  own hidden post at `/posts/:id`.
- Empty feed: "No posts yet. Be the first." with a Post button for signed-in
  people. End of the feed: "You're all caught up."
- `/posts/:id` opens the feed at that post. A missing or hidden post shows
  "This post is no longer available." and then the feed.

### 6.2 Posting

- `/posts/new`, signed in, with a "Post" item next to "New recipe" in the
  header and in the menu.
- Steps:
  1. The page calls `can-post`. If storage is full it shows "Posting is
     paused while we free up space." If you have reached the daily limit it
     shows "You've posted 5 times today. You can post again tomorrow." The
     picker is disabled in both cases.
  2. Pick a clip. "Preparing video… 40%" shows while it shrinks.
  3. Upload the clip and poster, with progress.
  4. Write a caption, with a 300-character counter, and optionally pick a
     recipe from a search box that uses the existing recipe search.
  5. Press Post. You land on `/posts/:id`.
- If creating the post fails after the upload, the page deletes the files it
  uploaded (best effort, as recipe videos do now) and shows the error.
- Editing (`/posts/:id/edit`) shows the video read-only, with the caption and
  recipe fields.

### 6.3 Profiles and saved

- Your own profile gets a "Posts" tab, and public profiles get a "Posts"
  section. Each is a grid of poster thumbnails with the duration, opening
  `/posts/:id`. Your own hidden posts show a Hidden badge.
- `GET /api/users/{id}/posts?page=` lists a person's live posts. For the
  author it also lists their hidden posts, with a `hidden` flag.
- The "Saved" tab on your profile has two sections, Recipes and Posts.

### 6.4 Admin

The Reports queue shows Post entries with a poster thumbnail and the caption.
Open goes to `/posts/:id`. Remove and Dismiss work as for recipes. A post
comment's Open goes to its post.

### 6.5 Privacy and Terms

- Privacy gains a "Posts" part:
  - what a post stores;
  - that Plateful records which posts you have watched, only to order your
    feed, deleted with your account or the post;
  - that videos are re-encoded in your browser before upload.
- Terms says posts go live at once, can be hidden after reports and can be
  removed by an admin, who gives a reason.
- `SITE.legalLastUpdated` moves to the date this ships.

## 7. Testing

- Backend unit and controller tests cover every rule in section 4:
  - each error code;
  - the storage guard above and below the budget;
  - the daily limit;
  - feed order and keyset paging, including posts watched during the visit
    not moving;
  - signed-out order;
  - hidden posts left out of the feed, profiles and saved lists;
  - interactions refused on hidden posts;
  - post comments with edit, reactions, report and hiding;
  - recipe comment lists never including post comments;
  - reporting and dismissing posts;
  - admin removal sending the email and deleting the files;
  - the file delete with and without the service key.
- `PostRepositoryDbTest` checks V16's tables, constraints, the feed query and
  the storage sum on real Postgres. It skips until V16 is live, using the
  same `pg_constraint` check as earlier DbTests, and is opt-in on
  `SUPABASE_DB_PASSWORD` with no `@Import`.
- Frontend tests cover:
  - the feed: the on-screen post plays, the others have no video source, the
    view is sent after 2 seconds, like, save, share, the More menu, the
    comment sheet, the empty and end states, and the hidden notice;
  - posting: the can-post messages, shrink progress, the fallback rule, the
    caption counter, the recipe picker, and cleanup on failure;
  - `shrinkVideo` with a fake Mediabunny;
  - the profile Posts tab and grid, and the Saved sections;
  - the Reports queue with posts;
  - the Privacy and Terms text.
- A browser check with made-up data, deleted afterwards, at desktop and phone
  width in light and dark. Shrinking is checked in the browser with a real
  clip.

## 8. Review focus

1. A hidden post, or a post comment, leaking into a list: the feed, a
   profile, saved posts, or a recipe's comments.
2. Feed paging: no post repeated or skipped when views are recorded during
   the visit.
3. Two people sending the third report on a post at once: it must hide once.
4. The storage guard's SQL reading `storage.objects` correctly, and the
   service key never logged or sent to the browser.
5. Lock order for post comments (post, then comment) in every path.
6. Bandwidth: no off-screen post downloading its full video.

## 9. Not in this sub-project

- Follows and a Following feed (sub-project 3), and private messages.
- Recipe videos in the feed, and photo posts.
- Shrinking recipe videos (possible later, reusing `shrinkVideo`).
- Ranking by popularity, and view counts shown to authors.
- Cleaning up files left by earlier deletions, or posts deleted with an
  account.
- Changing a post's video after posting.
