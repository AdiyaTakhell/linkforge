ALTER TABLE short_links
    ADD COLUMN click_count BIGINT NOT NULL DEFAULT 0;

CREATE OR REPLACE VIEW short_urls AS
    SELECT * FROM short_links;
