# Notifications: design

Social sub-project 4 for Plateful. Date: 6 December 2026.

## Intent

People should find out when something happens involving them: someone followed them, commented on their
post or recipe, liked or rated their work, or liked their comment. It is the reason to come back to the app
after posting. The user asked for this and handed the choices to Claude ("just dive in with your own
picks"), so every decision below is Claude's call unless marked otherwise.

## Goals

- A bell in the header with the number of unread notifications.
- A notifications page listing what happened, newest first, each item linking to the thing it is about.
- Likes and ratings on the same item are grouped into one line ("ana and 3 others liked your post"), so a
  popular post does not bury everything else.
- Blocking applies: nobody in a block with you appears in your notifications.

## Non-goals

- Email or phone push notifications.
- Live updates (websockets, Supabase Realtime). The bell refreshes on a timer.
- Per-type mute settings.
- Notifications for saves (private), dislikes (negative), views, or admin actions (those already email).
- Notifications about recipes imported from the dataset (they have no owner).

## Anti-goals

- A notification that reveals something private: who saved a post, who blocked whom, a hidden comment's
  text to anyone but its author and admins.
- A notification storm: one line per like on a popular post.
- A notification that fails the action that caused it. Liking a post must succeed even if writing the
  notification fails.

## Approaches

1. **Stored notifications, polled (chosen).** A `notifications` table written by the backend when the
   action happens; the frontend asks for the unread count every 60 seconds and when the window regains
   focus. Simple, testable with the existing DbTest setup, reuses the admin report badge pattern.
2. **Computed on read.** No table; the notifications page queries follows, likes, comments and ratings
   newer than a "last seen" time. No write path to keep in sync, but grouping, read state and paging
   across six tables get complicated and slow.
3. **Supabase Realtime.** Instant, but adds a websocket client, row-level security policies for the
   frontend to read the table directly, and a second way of reaching the database. Too much for the
   benefit at this size.

## The events

| Type | Who is told | Text | Links to | Grouped |
|---|---|---|---|---|
| `FOLLOW` | the person followed | "@ana followed you" | the follower's profile | no |
| `POST_COMMENT` | the post's author | "@ana commented on your post: " + first 80 characters | the post with the comment in view (`/posts/{id}?comment={cid}`) | no |
| `RECIPE_COMMENT` | the recipe's owner | "@ana commented on your recipe {title}: " + first 80 characters | `/recipes/{id}?comment={cid}` | no |
| `POST_LIKE` | the post's author | "@ana liked your post" / "@ana and 3 others liked your post" | the post | per post |
| `RECIPE_LIKE` | the recipe's owner | "@ana liked your recipe {title}" / "and N others" | the recipe | per recipe |
| `RECIPE_RATING` | the recipe's owner | "@ana rated your recipe {title}" / "and N others" | the recipe | per recipe |
| `COMMENT_LIKE` | the comment's author | "@ana liked your comment" / "and N others" | the comment in view | per comment |

- Never for your own action on your own thing.
- The `?comment=` deep link already exists (admin Open link, social polish Task 9).
- Captions are not shown for posts (they may be empty); the recipe title is.

## Behaviour

- **Grouping.** A grouped notification is one row per (recipient, type, target). A new like or rating on
  that target bumps it: latest actor, actor count + 1, time = now, unread again. The text names the latest
  actor; "and N others" counts the rest. The count counts distinct people (a person who unlikes and likes
  again is counted once: the row keeps the set of actor ids, or the count is recomputed from the
  likes table when read; the implementer picks and says which).
- **Undo.** Unliking, unfollowing or removing a rating does not remove or change a notification
  (common practice; avoids churn). Deleting a comment deletes its `*_COMMENT` notification. Deleting the
  post, recipe or comment, or either account, deletes the notifications about it (foreign keys with
  ON DELETE CASCADE).
- **Blocks.** No notification is created between two people in a block. If a block starts later, the
  notifications page and the unread count leave out notifications whose (latest) actor is in a block with
  the viewer; a grouped row whose latest actor is blocked is left out entirely (Claude's call: simpler
  than recomputing the next actor). Admins are exempt from blocks everywhere else, but notifications are
  about the admin's own content, so the same filter applies to them.
- **Hidden content.** A notification about a comment hidden by reports is left out while it is hidden
  (its text must not travel). A notification about a hidden post or recipe stays (the owner can still
  see their own hidden item).
- **Read state.** Opening the notifications page marks everything up to the newest shown item as read.
  Unread items have a dot and a tinted background until the page is left.
- **Retention.** Notifications older than 90 days are deleted by a daily job.
- **Usernames.** Text uses the actor's current username (joined at read time), so a renamed or reset
  name shows correctly; a null username shows "Plateful cook".

## API

- `GET /api/notifications?page=` — signed in. 20 per page, newest first. Each item:
  `{ id, type, createdAt, read, actor: { id, username, avatarUrl }, othersCount, target: { kind, id,
  title?, commentId?, excerpt? } }`. No first or last names.
- `GET /api/notifications/unread-count` — `{ count }`, signed in.
- `POST /api/notifications/read` — body `{ upTo: <createdAt of the newest item shown> }`; marks those as
  read. Idempotent.
- People without a username get the same 403 `username_required` as other signed-in calls only if the
  existing guard applies to reads; the bell must not break the "Pick a username" flow (the count call is
  allowed without a username, answering 0, or the bell is hidden until a username exists; implementer's
  choice, stated).

## Frontend

- A bell icon (lucide `Bell`) in the header for signed-in people, left of the profile menu, with the
  existing `CountBadge` when the count is above 0 (shows "9+" above 9). Accessible name "Notifications"
  or "Notifications, 3 unread". On phones it is in the user menu like Reports.
- `/notifications`: heading "Notifications", the list (avatar, text, relative time, unread dot), "Load
  more" for the next page, empty state "Nothing yet. When people follow you or like, rate or comment on
  your posts and recipes, it shows up here."
- The count refreshes every 60 seconds while the tab is visible, on window focus, and after visiting the
  page (0).
- No emojis.

## Privacy

The Privacy page gains a short paragraph: notifications show your username and photo to the person you
followed, liked, rated or commented on; saves are never notified; notifications are deleted after 90 days.
Update `legalLastUpdated` only if the user's own uncommitted `site.ts` edits allow it without staging their
changes (otherwise tell the user).

## Constraints

- Same stack and rules as the previous sub-projects: Flyway migration V22 (V21 is the latest; the user's
  dev backend applies migrations as soon as they land), DbTests with the `RecipeCuisineQueryDbTest`
  annotations, never run the backend suite unfiltered, stage explicit paths, no emojis, no first/last
  names in public JSON.
- The `notifications` table has row level security on with no policies (the backend owns it), like every
  other table.
- Writing a notification happens in the same transaction as the action but must never make the action
  fail; if that cannot be guaranteed in-transaction, write it after commit and log failures.

## Left to the builder

Table shape and indexes, how grouping counts distinct actors, how the read filter is written (it must use
the existing block pattern with `Blocks.viewerForQueries` semantics adjusted so admins are also filtered),
the polling hook, and the exact layout of the list rows within the app's existing styles.
