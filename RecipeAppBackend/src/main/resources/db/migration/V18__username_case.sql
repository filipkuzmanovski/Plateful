-- Usernames keep the capitals people type; uniqueness is case-insensitive.
-- Existing rows are lowercase already, so no data changes.
ALTER TABLE users DROP CONSTRAINT users_username_format;
ALTER TABLE users ADD CONSTRAINT users_username_format
    CHECK (username ~ '^[A-Za-z0-9._]{3,20}$');
DROP INDEX users_username_key;
CREATE UNIQUE INDEX users_username_lower_key ON users (lower(username));

-- retired names are stored lower-cased by the backend; make sure old rows are too
UPDATE retired_usernames SET username = lower(username) WHERE username <> lower(username);
