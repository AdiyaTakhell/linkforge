CREATE TABLE short_links
(
    id           BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,

    short_code   VARCHAR(16) NOT NULL,
    original_url TEXT        NOT NULL,

    created_at   TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT uk_short_links_short_code
        UNIQUE (short_code),

    CONSTRAINT chk_short_links_code_not_empty
        CHECK (LENGTH(TRIM(short_code)) > 0),

    CONSTRAINT chk_short_links_url_not_empty
        CHECK (LENGTH(TRIM(original_url)) > 0)
);
