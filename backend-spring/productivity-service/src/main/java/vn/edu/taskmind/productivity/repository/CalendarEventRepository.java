package vn.edu.taskmind.productivity.repository;

import vn.edu.taskmind.productivity.domain.*;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;
import java.time.LocalDateTime;

public interface CalendarEventRepository extends JpaRepository<CalendarEvent, Integer> {
    List<CalendarEvent> findByUserId(Integer userId);

    boolean existsByUserIdAndStartTimeLessThanAndEndTimeGreaterThan(
            Integer userId, LocalDateTime endTime, LocalDateTime startTime);

    boolean existsByUserIdAndEventIdNotAndStartTimeLessThanAndEndTimeGreaterThan(
            Integer userId, Integer eventId, LocalDateTime endTime, LocalDateTime startTime);
}
