ALTER TABLE short_links
    ADD COLUMN expires_at TIMESTAMPTZ;
CREATE INDEX idx_short_links_expires_at ON short_links (expires_at);
