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
