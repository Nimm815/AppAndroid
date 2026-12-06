package vn.edu.taskmind.productivity.api;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import vn.edu.taskmind.productivity.domain.CalendarEvent;
import vn.edu.taskmind.productivity.domain.Reminder;
import vn.edu.taskmind.productivity.repository.ReminderRepository;
import vn.edu.taskmind.productivity.repository.CalendarEventRepository;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

@RestController
@Profile("dev")
@RequestMapping("/api/calendar-events")
@Transactional
public class CalendarEventController {
    private static final DateTimeFormatter HOUR = DateTimeFormatter.ofPattern("HH:mm");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    private final CalendarEventRepository events;
    private final ReminderRepository reminders;
    private final CurrentUser user;
    private final CalendarLock lock;

    public CalendarEventController(CalendarEventRepository events, ReminderRepository reminders,
                                   CurrentUser user, CalendarLock lock) {
        this.events = events;
        this.reminders = reminders;
        this.user = user;
        this.lock = lock;
    }

    public record Input(@NotBlank @Size(max=200) String title, String description,
                        @NotNull LocalDateTime startTime, @NotNull LocalDateTime endTime,
                        @Size(max=255) String location, Boolean allDay, @Size(max=20) String color,
                        Boolean createReminder, LocalDateTime remindAt) { }

    @GetMapping
    public List<CalendarEvent> all() {
        return events.findByUserId(user.id()).stream()
                .sorted(java.util.Comparator.comparing(CalendarEvent::getStartTime)).toList();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public CalendarEvent create(@Valid @RequestBody Input body) { return save(null, body); }

    @PutMapping("/{id}")
    public CalendarEvent update(@PathVariable int id, @Valid @RequestBody Input body) { return save(id, body); }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable int id) {
        CalendarEvent event = owned(id);
        if (reminders.findByUserId(user.id()).stream().anyMatch(reminder -> Objects.equals(id, reminder.getEventId())))
            throw new ApiException(HttpStatus.CONFLICT, "EVENT_HAS_REMINDERS",
                    "Sự kiện còn nhắc việc. Hãy xóa nhắc việc trước.", Map.of("eventId", id));
        events.delete(event);
    }

    /**
     * Quy tắc TC15: hai sự kiện có giờ của cùng tài khoản xung đột khi
     * bắt đầu A &lt; kết thúc B và bắt đầu B &lt; kết thúc A (khoảng [đầu, cuối), nên nối tiếp vẫn hợp lệ).
     * Khi sửa: kiểm tra quyền sở hữu trước, bỏ qua chính sự kiện đang sửa, chỉ ghi khi hợp lệ.
     * Sự kiện cả ngày (quy tắc nhóm đã chốt): chiếm từ 00:00 ngày bắt đầu đến 00:00 hôm sau, nên chặn mọi
     * sự kiện trong ngày đó nhưng cho phép sự kiện bắt đầu 00:00 hôm sau.
     */
    private CalendarEvent save(Integer id, Input body) {
        boolean allDay = Boolean.TRUE.equals(body.allDay());
        LocalDateTime start = allDay ? body.startTime().toLocalDate().atStartOfDay() : body.startTime();
        LocalDateTime end = allDay ? start.plusDays(1) : body.endTime();
        if (!allDay && !end.isAfter(start))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Thời điểm kết thúc phải sau thời điểm bắt đầu");
        int owner = user.id();
        CalendarEvent event = id == null ? new CalendarEvent() : owned(id);
        lock.lockForCurrentTransaction(owner);
        Optional<CalendarEvent> conflict = id == null
                ? events.findFirstByUserIdAndStartTimeLessThanAndEndTimeGreaterThanOrderByStartTimeAsc(owner, end, start)
                : events.findFirstByUserIdAndEventIdNotAndStartTimeLessThanAndEndTimeGreaterThanOrderByStartTimeAsc(owner, id, end, start);
        if (conflict.isPresent()) throw overlap(conflict.get());
        if (id == null) event.setUserId(owner);
        if (id == null && Boolean.TRUE.equals(body.createReminder()) && body.remindAt() == null)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Thiếu thời điểm nhắc");
        event.setTitle(body.title().trim());
        event.setDescription(body.description());
        event.setStartTime(start);
        event.setEndTime(end);
        event.setLocation(body.location());
        event.setAllDay(allDay);
        event.setColor(body.color());
        CalendarEvent saved = events.saveAndFlush(event);
        if (id == null && Boolean.TRUE.equals(body.createReminder())) {
            Reminder reminder = new Reminder();
            reminder.setUserId(owner);
            reminder.setEventId(saved.getEventId());
            reminder.setTitle(saved.getTitle());
            reminder.setRemindAt(body.remindAt());
            reminder.setIsEnabled(true);
            reminders.saveAndFlush(reminder);
        }
        return saved;
    }

    static ApiException overlap(CalendarEvent other) {
        String range = Boolean.TRUE.equals(other.getAllDay())
                ? "cả ngày " + other.getStartTime().format(DAY)
                : other.getStartTime().format(HOUR) + "–" + other.getEndTime().format(HOUR) + " ngày " + other.getStartTime().format(DAY);
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("conflictEventId", other.getEventId());
        details.put("conflictTitle", other.getTitle());
        details.put("conflictStartTime", other.getStartTime().toString());
        details.put("conflictEndTime", other.getEndTime().toString());
        return new ApiException(HttpStatus.CONFLICT, "EVENT_OVERLAP",
                "Sự kiện bị trùng giờ với “" + other.getTitle() + "” (" + range + ").", details);
    }

    private CalendarEvent owned(int id) {
        return events.findById(id).filter(event -> Objects.equals(event.getUserId(), user.id()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy sự kiện"));
    }
}
