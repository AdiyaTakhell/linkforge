-- PostgreSQL sequence for users table
CREATE SEQUENCE IF NOT EXISTS users_seq START WITH 1 INCREMENT BY 1;

ALTER TABLE users
    ALTER COLUMN id DROP IDENTITY IF EXISTS;

ALTER TABLE users
    ALTER COLUMN id SET DEFAULT nextval('users_seq');

SELECT setval('users_seq', COALESCE((SELECT MAX(id) FROM users), 0) + 1, false);
