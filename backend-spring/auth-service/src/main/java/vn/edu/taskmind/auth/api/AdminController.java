package vn.edu.taskmind.auth.api;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.net.InetAddress;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Local development endpoints for the Admin Web; user data stays in the Auth database. */
@RestController
@RequestMapping("/api/admin")
@CrossOrigin(origins = {"http://localhost:5173", "http://127.0.0.1:5173"})
public class AdminController {
    private final JdbcTemplate database;

    public AdminController(JdbcTemplate database) {
        this.database = database;
        // Admin audit is owned by Auth service. Create only its table so the
        // admin endpoints do not depend on a manual, one-off SQL step.
        database.execute("CREATE TABLE IF NOT EXISTS admin_activity ("
                + "ActivityID BIGINT NOT NULL AUTO_INCREMENT,"
                + "TargetUserID INT NOT NULL,"
                + "Action VARCHAR(40) NOT NULL,"
                + "Details VARCHAR(500) NOT NULL,"
                + "CreatedAt DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,"
                + "PRIMARY KEY (ActivityID),"
                + "INDEX idx_admin_activity_created (CreatedAt),"
                + "INDEX idx_admin_activity_target (TargetUserID),"
                + "INDEX idx_admin_activity_action (Action)"
                + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci");
    }

    @PostMapping("/users")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public AdminUser create(@RequestBody CreateUser body, HttpServletRequest request) {
        requireLocal(request);
        validateName(body.fullName());
        String email = AuthController.normalizeAndValidateEmail(body.email());
        validateRole(body.role());
        String passwordHash = AuthController.hashAdminPassword(body.password());
        try {
            database.update("INSERT INTO users(FullName,Email,PasswordHash,Role) VALUES (?,?,?,?)",
                    body.fullName().trim(), email, passwordHash, body.role());
        } catch (DuplicateKeyException error) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Email đã được đăng ký");
        }
        Integer id = database.queryForObject("SELECT UserID FROM users WHERE Email=?", Integer.class, email);
        audit(id, "USER_CREATED", "Tạo tài khoản " + email);
        return find(id);
    }

    private static void requireLocal(HttpServletRequest request) {
        try {
            if (!InetAddress.getByName(request.getRemoteAddr()).isLoopbackAddress()) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Admin API chỉ dành cho máy phát triển.");
            }
        } catch (ResponseStatusException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Không xác định được địa chỉ truy cập.");
        }
    }

    @GetMapping("/users")
    public UserPage users(@RequestParam(defaultValue = "") String search,
                          @RequestParam(defaultValue = "ALL") String status,
                          @RequestParam(defaultValue = "ALL") String role,
                          @RequestParam(defaultValue = "0") int page,
                          @RequestParam(defaultValue = "8") int size,
                          HttpServletRequest request) {
        requireLocal(request);
        int safePage = Math.max(0, page);
        int safeSize = Math.max(1, Math.min(size, 100));
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        List<Object> parameters = new ArrayList<>();
        if (search != null && !search.isBlank()) {
            where.append(" AND (FullName LIKE ? OR Email LIKE ?)");
            String pattern = "%" + search.trim() + "%";
            parameters.add(pattern);
            parameters.add(pattern);
        }
        switch (status.toUpperCase(Locale.ROOT)) {
            case "ACTIVE" -> where.append(" AND IsDeleted=0 AND IsLocked=0");
            case "LOCKED" -> where.append(" AND IsDeleted=0 AND IsLocked=1");
            case "DELETED" -> where.append(" AND IsDeleted=1");
            case "ALL" -> { }
            default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Bộ lọc trạng thái không hợp lệ.");
        }
        String normalizedRole = role.toUpperCase(Locale.ROOT);
        if (!normalizedRole.equals("ALL")) {
            where.append(" AND Role=?");
            parameters.add(normalizedRole);
        }
        Long total = database.queryForObject("SELECT COUNT(*) FROM users" + where, Long.class, parameters.toArray());
        parameters.add(safeSize);
        parameters.add(safePage * safeSize);
        List<AdminUser> result = database.query("SELECT UserID,FullName,Email,Role,IsLocked,IsDeleted,CreatedAt "
                        + "FROM users" + where + " ORDER BY CreatedAt DESC,UserID DESC LIMIT ? OFFSET ?",
                (row, index) -> new AdminUser(row.getLong("UserID"), row.getString("FullName"), row.getString("Email"),
                        row.getString("Role"), row.getBoolean("IsDeleted") ? "DELETED" : row.getBoolean("IsLocked") ? "LOCKED" : "ACTIVE",
                        row.getObject("CreatedAt", LocalDateTime.class), 0, null), parameters.toArray());
        return new UserPage(result, total == null ? 0 : total, safePage, safeSize);
    }

    @PatchMapping("/users/{id}")
    public AdminUser update(@PathVariable int id, @RequestBody UpdateUser body, HttpServletRequest request) {
        requireLocal(request);
        if (body.fullName() != null) validateName(body.fullName());
        if (body.role() != null) validateRole(body.role());
        String email = body.email() == null ? null : AuthController.normalizeAndValidateEmail(body.email());
        String passwordHash = body.password() == null || body.password().isBlank() ? null : AuthController.hashAdminPassword(body.password());
        try {
            AdminUser before = find(id);
            int changed = database.update("UPDATE users SET FullName=COALESCE(?,FullName),Email=COALESCE(?,Email),"
                            + "Role=COALESCE(?,Role),PasswordHash=COALESCE(?,PasswordHash),UpdatedAt=UTC_TIMESTAMP() "
                            + "WHERE UserID=? AND IsDeleted=0", body.fullName() == null ? null : body.fullName().trim(),
                    email, body.role(), passwordHash, id);
            if (changed == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy người dùng.");
            StringBuilder details = new StringBuilder("Cập nhật tài khoản");
            if (body.fullName() != null && !before.fullName().equals(body.fullName().trim())) details.append(" · đổi họ tên");
            if (email != null && !before.email().equals(email)) details.append(" · đổi email");
            if (body.role() != null && !before.role().equals(body.role())) details.append(" · đổi vai trò thành ").append(body.role());
            if (passwordHash != null) details.append(" · đặt mật khẩu mới");
            audit(id, "USER_UPDATED", details.toString());
        } catch (DuplicateKeyException error) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Email đã được đăng ký");
        }
        return find(id);
    }

    private static void validateName(String name) {
        if (name == null || name.isBlank() || name.trim().length() > 100)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Họ tên cần từ 1 đến 100 ký tự.");
    }

    private static void validateRole(String role) {
        if (role == null || !(role.equals("USER") || role.equals("ADMIN")))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Vai trò không hợp lệ.");
    }

    @PatchMapping("/users/{id}/lock")
    @Transactional
    public AdminUser lock(@PathVariable int id, @RequestBody LockUser body, HttpServletRequest request) {
        requireLocal(request);
        AdminUser target = find(id);
        database.update("UPDATE users SET IsLocked=?,UpdatedAt=UTC_TIMESTAMP() WHERE UserID=? AND IsDeleted=0",
                body.locked(), id);
        audit(id, body.locked() ? "USER_LOCKED" : "USER_UNLOCKED", (body.locked() ? "Khóa" : "Mở khóa") + " tài khoản " + target.email());
        return find(id);
    }

    @DeleteMapping("/users/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable int id, HttpServletRequest request) {
        requireLocal(request);
        AdminUser target = find(id);
        int changed = database.update("UPDATE users SET IsDeleted=1,UpdatedAt=UTC_TIMESTAMP() WHERE UserID=? AND IsDeleted=0", id);
        if (changed == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy người dùng.");
        audit(id, "USER_DELETED", "Xóa mềm tài khoản " + target.email());
    }

    @GetMapping("/activity")
    public ActivityPage activity(@RequestParam(defaultValue = "") String search,
                                 @RequestParam(defaultValue = "ALL") String action,
                                 @RequestParam(defaultValue = "0") int page,
                                 @RequestParam(defaultValue = "10") int size,
                                 HttpServletRequest request) {
        requireLocal(request);
        int safePage = Math.max(0, page), safeSize = Math.max(1, Math.min(size, 100));
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        List<Object> params = new ArrayList<>();
        if (search != null && !search.isBlank()) {
            where.append(" AND (a.Details LIKE ? OR u.FullName LIKE ? OR u.Email LIKE ?)");
            String pattern = "%" + search.trim() + "%";
            params.add(pattern); params.add(pattern); params.add(pattern);
        }
        if (action != null && !action.equalsIgnoreCase("ALL")) { where.append(" AND a.Action=?"); params.add(action); }
        Long total = database.queryForObject("SELECT COUNT(*) FROM admin_activity a LEFT JOIN users u ON u.UserID=a.TargetUserID" + where,
                Long.class, params.toArray());
        params.add(safeSize); params.add(safePage * safeSize);
        List<ActivityItem> items = database.query("SELECT a.ActivityID,a.TargetUserID,COALESCE(u.FullName,'Tài khoản đã xóa') TargetName,"
                        + "COALESCE(u.Email,'') TargetEmail,a.Action,a.Details,a.CreatedAt FROM admin_activity a "
                        + "LEFT JOIN users u ON u.UserID=a.TargetUserID" + where + " ORDER BY a.CreatedAt DESC,a.ActivityID DESC LIMIT ? OFFSET ?",
                (row, index) -> new ActivityItem(row.getLong("ActivityID"), row.getLong("TargetUserID"), row.getString("TargetName"),
                        row.getString("TargetEmail"), row.getString("Action"), row.getString("Details"),
                        row.getObject("CreatedAt", LocalDateTime.class)), params.toArray());
        return new ActivityPage(items, total == null ? 0 : total, safePage, safeSize);
    }

    private void audit(long userId, String action, String details) {
        try {
            database.update("INSERT INTO admin_activity(TargetUserID,Action,Details,CreatedAt) VALUES (?,?,?,?)",
                    userId, action, details, LocalDateTime.now(ZoneOffset.UTC));
        } catch (DataAccessException error) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Chưa có bảng admin_activity. Hãy chạy backend-spring/database/admin_activity.sql trong MySQL Workbench.");
        }
    }

    @GetMapping("/stats")
    public AuthStats stats(HttpServletRequest request) {
        requireLocal(request);
        LocalDateTime monthStart = LocalDate.now().withDayOfMonth(1).atStartOfDay();
        Counts counts = database.queryForObject("SELECT SUM(CASE WHEN IsDeleted=0 THEN 1 ELSE 0 END) AS totalUsers, "
                        + "COALESCE(SUM(CASE WHEN IsDeleted=0 AND CreatedAt>=? THEN 1 ELSE 0 END),0) AS newUsers, "
                        + "COALESCE(SUM(CASE WHEN IsDeleted=0 AND IsLocked=1 THEN 1 ELSE 0 END),0) AS lockedUsers, "
                        + "COALESCE(SUM(CASE WHEN IsDeleted=0 AND IsLocked=0 THEN 1 ELSE 0 END),0) AS enabledUsers "
                        + "FROM users",
                (row, index) -> new Counts(row.getLong("totalUsers"), row.getLong("newUsers"),
                        row.getLong("lockedUsers"), row.getLong("enabledUsers")), monthStart);
        return new AuthStats(counts.total(), counts.newUsers(), counts.locked(), counts.enabled(), counts.locked());
    }

    private AdminUser find(int id) {
        List<AdminUser> found = database.query("SELECT UserID,FullName,Email,Role,IsLocked,IsDeleted,CreatedAt FROM users WHERE UserID=? AND IsDeleted=0",
                (row, index) -> new AdminUser(row.getLong("UserID"), row.getString("FullName"), row.getString("Email"),
                        row.getString("Role"), row.getBoolean("IsDeleted") ? "DELETED" : row.getBoolean("IsLocked") ? "LOCKED" : "ACTIVE",
                        row.getObject("CreatedAt", LocalDateTime.class), 0, null), id);
        if (found.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy người dùng.");
        return found.get(0);
    }

    public record UserPage(List<AdminUser> content, long totalElements, int page, int size) { }
    public record AdminUser(long id, String fullName, String email, String role, String status,
                            LocalDateTime createdAt, long taskCount, LocalDateTime lastActivityAt) { }
    public record CreateUser(String fullName, String email, String password, String role) { }
    public record UpdateUser(String fullName, String email, String role, String password) { }
    public record LockUser(boolean locked) { }
    public record ActivityItem(long id, long targetUserId, String targetName, String targetEmail,
                               String action, String details, LocalDateTime createdAt) { }
    public record ActivityPage(List<ActivityItem> content, long totalElements, int page, int size) { }
    public record AuthStats(long totalUsers, long newUsersThisMonth, long lockedUsers,
                            long enabledUsers, long disabledUsers) { }
    private record Counts(long total, long newUsers, long locked, long enabled) { }
}
