package vn.edu.taskmind.productivity.repository;

import vn.edu.taskmind.productivity.domain.*;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;
import java.time.LocalDateTime;

public interface CalendarEventRepository extends JpaRepository<CalendarEvent, Integer> {
    List<CalendarEvent> findByUserId(Integer userId);

    /**
     * Sự kiện của chủ lịch giao với khoảng [startTime, endTime) — dùng khi tạo mới.
     * Sự kiện cả ngày được lưu là 00:00 → 00:00 hôm sau nên cũng tham gia phép so sánh này.
     */
    Optional<CalendarEvent> findFirstByUserIdAndStartTimeLessThanAndEndTimeGreaterThanOrderByStartTimeAsc(
            Integer userId, LocalDateTime endTime, LocalDateTime startTime);

    /** Như trên nhưng bỏ qua chính sự kiện đang sửa. */
    Optional<CalendarEvent> findFirstByUserIdAndEventIdNotAndStartTimeLessThanAndEndTimeGreaterThanOrderByStartTimeAsc(
            Integer userId, Integer eventId, LocalDateTime endTime, LocalDateTime startTime);
}
