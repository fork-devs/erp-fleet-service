-- =============================================================================
-- V8: Link Customer entities to IAM userId and support profile image URL
-- =============================================================================

ALTER TABLE customers
    ADD COLUMN IF NOT EXISTS user_id UUID,
    ADD COLUMN IF NOT EXISTS profile_image_url VARCHAR(500);

CREATE INDEX IF NOT EXISTS ix_customers_user_id ON customers (user_id);
