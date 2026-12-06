-- Notifications: the backend writes one row when someone follows you, comments on your post or recipe, likes
-- your post, recipe or comment, or rates your recipe (NotificationWriter). Likes and ratings are grouped: one
-- row per (recipient, type, target), bumped by each new actor, so the unique index below is partial and covers
-- only the grouped types. Exactly the target ids that apply are set; deleting the post, recipe, comment or
-- either account deletes the row. No trigger: only the backend writes here.

CREATE TABLE notifications (
    id           UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    recipient_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    type         VARCHAR(20) NOT NULL
                 CHECK (type IN ('FOLLOW', 'POST_COMMENT', 'RECIPE_COMMENT', 'POST_LIKE', 'RECIPE_LIKE',
                                 'RECIPE_RATING', 'COMMENT_LIKE')),
    actor_id     UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE, -- the latest actor
    actor_count  INTEGER NOT NULL DEFAULT 1 CHECK (actor_count >= 1),
    post_id      UUID REFERENCES posts(id) ON DELETE CASCADE,
    recipe_id    UUID REFERENCES recipes(id) ON DELETE CASCADE,
    comment_id   UUID REFERENCES recipe_comments(id) ON DELETE CASCADE,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    read_at      TIMESTAMPTZ
);
CREATE INDEX idx_notifications_recipient_created ON notifications (recipient_id, created_at DESC);
-- the grouping key: NotificationWriter's ON CONFLICT names these exact columns, expression and predicate
CREATE UNIQUE INDEX notifications_grouped_target
    ON notifications (recipient_id, type, (coalesce(post_id, recipe_id, comment_id)))
    WHERE type IN ('POST_LIKE', 'RECIPE_LIKE', 'RECIPE_RATING', 'COMMENT_LIKE');
-- retention: the daily job deletes rows older than 90 days
CREATE INDEX idx_notifications_created ON notifications (created_at);

ALTER TABLE notifications ENABLE ROW LEVEL SECURITY;
