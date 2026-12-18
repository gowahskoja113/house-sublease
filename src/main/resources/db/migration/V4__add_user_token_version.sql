-- Thu hồi JWT: token mang claim "ver"; tăng token_version thì mọi token đã phát trước đó hết hiệu lực
-- (POST /api/v1/auth/logout-all). Token cũ không có "ver" được coi là version 0.
ALTER TABLE "User" ADD COLUMN IF NOT EXISTS token_version INTEGER NOT NULL DEFAULT 0;
