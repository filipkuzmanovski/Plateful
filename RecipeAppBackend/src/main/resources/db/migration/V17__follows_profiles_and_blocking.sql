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
ALTER TABLE content_reports DROP CONSTRAINT content_reports_check;
ALTER TABLE content_reports ADD CONSTRAINT content_reports_check CHECK (
    num_nonnulls(recipe_id, comment_id, post_id, reported_user_id) = 1);
-- the state check came from an unnamed inline CHECK in V15; find it by definition
DO $$
DECLARE c TEXT;
BEGIN
    FOR c IN
        SELECT conname FROM pg_constraint
        WHERE conrelid = 'public.content_reports'::regclass
          AND contype = 'c'
          AND pg_get_constraintdef(oid) LIKE '%state%'
    LOOP
        EXECUTE format('ALTER TABLE content_reports DROP CONSTRAINT %I', c);
    END LOOP;
END $$;
ALTER TABLE content_reports ADD CONSTRAINT content_reports_state_check
    CHECK (state IN ('open', 'dismissed', 'actioned'));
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
