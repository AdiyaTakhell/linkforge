-- Add role column to users table with default CLIENT
ALTER TABLE users
    ADD COLUMN role VARCHAR(32) NOT NULL DEFAULT 'CLIENT';

-- Restrict role to supported application roles ('ADMIN', 'CLIENT')
ALTER TABLE users
    ADD CONSTRAINT chk_users_role
        CHECK (role IN ('ADMIN', 'CLIENT'));

-- Create index on role column for filtering by user role
CREATE INDEX idx_users_role ON users (role);
