-- Add role column to system_users
ALTER TABLE accounts.system_users
    ADD COLUMN role VARCHAR(50) NOT NULL DEFAULT 'USER';

-- Add a simple function to keep updated_at current
CREATE OR REPLACE FUNCTION accounts.set_updated_at()
RETURNS TRIGGER AS $$
BEGIN
    NEW.updated_at = CURRENT_TIMESTAMP;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_system_users_updated_at
    BEFORE UPDATE ON accounts.system_users
    FOR EACH ROW EXECUTE FUNCTION accounts.set_updated_at();
