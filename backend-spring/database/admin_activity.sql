-- Chạy một lần trong MySQL Workbench trên database taskmind_auth_db.
-- Bảng này lưu lịch sử các thao tác quản trị người dùng trong Auth service.
USE taskmind_auth_db;

CREATE TABLE IF NOT EXISTS admin_activity (
    ActivityID BIGINT NOT NULL AUTO_INCREMENT,
    TargetUserID INT NOT NULL,
    Action VARCHAR(40) NOT NULL,
    Details VARCHAR(500) NOT NULL,
    CreatedAt DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (ActivityID),
    INDEX idx_admin_activity_created (CreatedAt),
    INDEX idx_admin_activity_target (TargetUserID),
    INDEX idx_admin_activity_action (Action)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
