-- Bảng khoá cho ShedLock: mỗi @Scheduled job chỉ chạy trên một instance tại một thời điểm.
-- Cấu trúc theo tài liệu ShedLock (JdbcTemplateLockProvider, PostgreSQL).
CREATE TABLE IF NOT EXISTS shedlock (
    name       VARCHAR(64)  NOT NULL,
    lock_until TIMESTAMP    NOT NULL,
    locked_at  TIMESTAMP    NOT NULL,
    locked_by  VARCHAR(255) NOT NULL,
    PRIMARY KEY (name)
);
