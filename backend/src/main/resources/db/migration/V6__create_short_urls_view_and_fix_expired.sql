CREATE OR REPLACE VIEW short_urls AS SELECT * FROM short_links;
UPDATE short_links SET expires_at = created_at + INTERVAL '2 minutes' WHERE expires_at IS NOT NULL AND expires_at <= created_at;
