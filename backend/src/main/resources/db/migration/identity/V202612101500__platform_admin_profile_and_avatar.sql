ALTER TABLE identity.platform_admin
    ADD COLUMN full_name text,
    ADD COLUMN phone text;

-- Ảnh đại diện dùng chung cho tài khoản realm APP (user_account) và quản trị nền tảng realm MASTER (platform_admin).
ALTER TABLE identity.user_avatar
    DROP CONSTRAINT IF EXISTS user_avatar_user_id_fkey;
