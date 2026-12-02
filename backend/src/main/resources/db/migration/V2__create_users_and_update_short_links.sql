CREATE TABLE users
(
    id            BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    email         VARCHAR(255) NOT NULL,
    password_hash VARCHAR(255) NOT NULL,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT uk_users_email
        UNIQUE (email),

    CONSTRAINT chk_users_email_not_empty
        CHECK (LENGTH(TRIM(email)) > 0),

    CONSTRAINT chk_users_password_hash_not_empty
        CHECK (LENGTH(TRIM(password_hash)) > 0)
);

-- Add user_id to short_links as foreign key referencing users(id)
ALTER TABLE short_links
    ADD COLUMN user_id BIGINT;

ALTER TABLE short_links
    ADD CONSTRAINT fk_short_links_user
        FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE SET NULL;

CREATE INDEX idx_short_links_user_id ON short_links (user_id);

-- PostgreSQL sequence to allocate numeric ID before Base62 encoding
CREATE SEQUENCE IF NOT EXISTS short_links_seq START WITH 1 INCREMENT BY 1;

ALTER TABLE short_links
    ALTER COLUMN id DROP IDENTITY IF EXISTS;

ALTER TABLE short_links
    ALTER COLUMN id SET DEFAULT nextval('short_links_seq');

SELECT setval('short_links_seq', COALESCE((SELECT MAX(id) FROM short_links), 0) + 1, false);
