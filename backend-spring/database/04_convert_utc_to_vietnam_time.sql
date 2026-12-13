-- =====================================================================
-- 04_convert_utc_to_vietnam_time.sql
-- Chuyển dữ liệu thời gian CŨ từ giờ UTC sang giờ Việt Nam (+7 tiếng).
--
-- Khi nào chạy:
--   Code trước đây lưu thời gian vào MySQL theo UTC. Từ bản này, backend lưu
--   theo giờ Việt Nam (Asia/Ho_Chi_Minh). Dữ liệu cũ cần cộng thêm 7 tiếng
--   để hiển thị đúng.
--
-- CHỈ CHẠY MỘT LẦN trên mỗi database. Chạy lần 2 sẽ bị lệch thêm 7 tiếng.
-- Nên sao lưu trước (Workbench: Server > Data Export).
-- Dừng backend trước khi chạy.
--
-- Công việc mỗi ngày: DueDate cũ là 23:59 cùng ngày, được đổi thành
-- 00:00 ngày hôm sau cho khớp quy tắc mới.
-- =====================================================================

-- Workbench mặc định chặn UPDATE không có WHERE theo khóa; tắt tạm trong phiên này.
SET SQL_SAFE_UPDATES = 0;

-- ---------- taskmind_task_db ----------
UPDATE taskmind_task_db.tasks SET
    StartDate   = StartDate   + INTERVAL 7 HOUR,
    DueDate     = DueDate     + INTERVAL 7 HOUR,
    CompletedAt = CompletedAt + INTERVAL 7 HOUR,
    CreatedAt   = CreatedAt   + INTERVAL 7 HOUR,
    UpdatedAt   = UpdatedAt   + INTERVAL 7 HOUR;

-- Công việc 1 ngày: 23:59 -> 00:00 ngày hôm sau.
UPDATE taskmind_task_db.tasks
SET DueDate = DATE(DueDate) + INTERVAL 1 DAY
WHERE TIME(DueDate) = '23:59:00'
  AND StartDate IS NOT NULL AND TIME(StartDate) = '00:00:00'
  AND DATE(StartDate) = DATE(DueDate);

UPDATE taskmind_task_db.tasklists SET
    CreatedAt = CreatedAt + INTERVAL 7 HOUR,
    UpdatedAt = UpdatedAt + INTERVAL 7 HOUR;

UPDATE taskmind_task_db.tasklistitems SET
    AddedAt = AddedAt + INTERVAL 7 HOUR;

-- ---------- taskmind_auth_db ----------
UPDATE taskmind_auth_db.users SET
    CreatedAt = CreatedAt + INTERVAL 7 HOUR,
    UpdatedAt = UpdatedAt + INTERVAL 7 HOUR;

UPDATE taskmind_auth_db.admin_activity SET
    CreatedAt = CreatedAt + INTERVAL 7 HOUR;

-- ---------- taskmind_productivity_db ----------
UPDATE taskmind_productivity_db.calendarevents SET
    StartTime = StartTime + INTERVAL 7 HOUR,
    EndTime   = EndTime   + INTERVAL 7 HOUR,
    CreatedAt = CreatedAt + INTERVAL 7 HOUR,
    UpdatedAt = UpdatedAt + INTERVAL 7 HOUR;

UPDATE taskmind_productivity_db.habitlogs SET
    CreatedAt = CreatedAt + INTERVAL 7 HOUR,
    UpdatedAt = UpdatedAt + INTERVAL 7 HOUR;

UPDATE taskmind_productivity_db.habits SET
    CreatedAt = CreatedAt + INTERVAL 7 HOUR,
    UpdatedAt = UpdatedAt + INTERVAL 7 HOUR;

UPDATE taskmind_productivity_db.journalentries SET
    EntryDate = EntryDate + INTERVAL 7 HOUR,
    CreatedAt = CreatedAt + INTERVAL 7 HOUR,
    UpdatedAt = UpdatedAt + INTERVAL 7 HOUR;

UPDATE taskmind_productivity_db.notifications SET
    CreatedAt = CreatedAt + INTERVAL 7 HOUR,
    ReadAt    = ReadAt    + INTERVAL 7 HOUR;

UPDATE taskmind_productivity_db.reminders SET
    RemindAt  = RemindAt  + INTERVAL 7 HOUR,
    CreatedAt = CreatedAt + INTERVAL 7 HOUR,
    UpdatedAt = UpdatedAt + INTERVAL 7 HOUR;

-- ---------- taskmind_ai_db ----------
UPDATE taskmind_ai_db.aichats SET
    CreatedAt = CreatedAt + INTERVAL 7 HOUR,
    UpdatedAt = UpdatedAt + INTERVAL 7 HOUR;

UPDATE taskmind_ai_db.aichatmessages SET
    CreatedAt = CreatedAt + INTERVAL 7 HOUR;

SET SQL_SAFE_UPDATES = 1;
