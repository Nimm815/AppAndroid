package vn.edu.taskmind.productivity.api;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

/**
 * Lỗi nghiệp vụ có mã ổn định để app phân biệt các trường hợp cùng mã HTTP,
 * ví dụ 409 trùng giờ (EVENT_OVERLAP) và 409 sự kiện còn nhắc việc (EVENT_HAS_REMINDERS).
 */
public class ApiException extends ResponseStatusException {
    private final String code;
    private final Map<String, Object> details;

    public ApiException(HttpStatus status, String code, String message, Map<String, Object> details) {
        super(status, message);
        this.code = code;
        this.details = details == null ? Map.of() : details;
    }

    public String getCode() { return code; }
    public Map<String, Object> getDetails() { return details; }
}
