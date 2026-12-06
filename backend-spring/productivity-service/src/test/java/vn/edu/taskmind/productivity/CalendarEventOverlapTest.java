package vn.edu.taskmind.productivity;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import vn.edu.taskmind.productivity.api.ApiException;
import vn.edu.taskmind.productivity.api.CalendarEventController;
import vn.edu.taskmind.productivity.api.CalendarLock;
import vn.edu.taskmind.productivity.api.CurrentUser;
import vn.edu.taskmind.productivity.domain.CalendarEvent;
import vn.edu.taskmind.productivity.repository.CalendarEventRepository;
import vn.edu.taskmind.productivity.repository.ReminderRepository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.*;

/** TC15: kiểm tra quy tắc trùng giờ ở API với sự kiện A 09:00–10:00 (dữ liệu giả lập, không cần MySQL). */
class CalendarEventOverlapTest {
    private static final LocalDateTime DAY = LocalDateTime.of(2026, 12, 7, 0, 0);
    private CalendarEventRepository events;
    private ReminderRepository reminders;
    private CalendarLock lock;
    private CalendarEventController controller;
    private CalendarEvent a, b;
    private final java.util.List<CalendarEvent> stored = new java.util.ArrayList<>();

    @BeforeEach void setUp() {
        events = mock(CalendarEventRepository.class);
        reminders = mock(ReminderRepository.class);
        lock = mock(CalendarLock.class);
        CurrentUser user = mock(CurrentUser.class);
        when(user.id()).thenReturn(1);
        controller = new CalendarEventController(events, reminders, user, lock);
        a = event(10, 1, "Họp nhóm", 9, 0, 10, 0);
        b = event(11, 1, "Học Android", 11, 0, 12, 0);
        stored.add(a); stored.add(b);
        when(events.findById(10)).thenReturn(Optional.of(a));
        when(events.findById(11)).thenReturn(Optional.of(b));
        when(events.saveAndFlush(any())).thenAnswer(call -> call.getArgument(0));
        // Mô phỏng truy vấn: lọc theo chủ lịch, bỏ ID đang sửa, [đầu, cuối) giao nhau.
        when(events.findFirstByUserIdAndStartTimeLessThanAndEndTimeGreaterThanOrderByStartTimeAsc(anyInt(), any(), any()))
                .thenAnswer(call -> find(call.getArgument(0), null, call.getArgument(1), call.getArgument(2)));
        when(events.findFirstByUserIdAndEventIdNotAndStartTimeLessThanAndEndTimeGreaterThanOrderByStartTimeAsc(anyInt(), anyInt(), any(), any()))
                .thenAnswer(call -> find(call.getArgument(0), call.getArgument(1), call.getArgument(2), call.getArgument(3)));
    }

    private Optional<CalendarEvent> find(int user, Integer exclude, LocalDateTime end, LocalDateTime start) {
        return stored.stream().filter(e -> e.getUserId() == user && !e.getEventId().equals(exclude)
                && e.getStartTime().isBefore(end) && e.getEndTime().isAfter(start)).findFirst();
    }

    private static CalendarEvent event(int id, int user, String title, int sh, int sm, int eh, int em) {
        CalendarEvent e = new CalendarEvent();
        e.setEventId(id); e.setUserId(user); e.setTitle(title);
        e.setStartTime(DAY.withHour(sh).withMinute(sm)); e.setEndTime(DAY.withHour(eh).withMinute(em));
        return e;
    }

    private static CalendarEventController.Input input(String title, int sh, int sm, int eh, int em) {
        return new CalendarEventController.Input(title, null, DAY.withHour(sh).withMinute(sm),
                DAY.withHour(eh).withMinute(em), null, false, null, null, null);
    }

    @Test void createOverlappingOrContainedIsRejectedWith409AndNothingSaved() {
        for (CalendarEventController.Input body : List.of(input("Trùng", 9, 30, 10, 30), input("Bao trong", 9, 15, 9, 45),
                input("Bao ngoài", 8, 0, 11, 0))) {
            ApiException error = assertThrows(ApiException.class, () -> controller.create(body));
            assertEquals(409, error.getStatusCode().value());
            assertEquals("EVENT_OVERLAP", error.getCode());
            assertEquals(10, error.getDetails().get("conflictEventId"));
            assertTrue(error.getReason().contains("Họp nhóm") && error.getReason().contains("09:00–10:00"));
        }
        verify(events, never()).saveAndFlush(any());
        verify(lock, times(3)).lockForCurrentTransaction(1);
    }

    @Test void updateIntoAnotherEventsRangeIsRejectedAndOriginalTimeKept() {
        ApiException error = assertThrows(ApiException.class, () -> controller.update(11, input("Học Android", 9, 30, 10, 30)));
        assertEquals(409, error.getStatusCode().value());
        verify(events, never()).saveAndFlush(any());
        assertEquals(DAY.withHour(11), b.getStartTime());
    }

    @Test void updateTitleKeepingOwnTimeIsAllowed() {
        CalendarEvent saved = controller.update(10, input("Họp nhóm (đổi tên)", 9, 0, 10, 0));
        assertEquals("Họp nhóm (đổi tên)", saved.getTitle());
    }

    @Test void backToBackEventsAreAllowed() {
        assertEquals(DAY.withHour(10), controller.create(input("Ngay sau", 10, 0, 11, 0)).getStartTime());
        assertEquals(DAY.withHour(8), controller.create(input("Ngay trước", 8, 0, 9, 0)).getStartTime());
    }

    @Test void endNotAfterStartIs400() {
        ResponseStatusException equal = assertThrows(ResponseStatusException.class, () -> controller.create(input("Sai", 10, 0, 10, 0)));
        ResponseStatusException before = assertThrows(ResponseStatusException.class, () -> controller.create(input("Sai", 10, 0, 9, 0)));
        assertEquals(400, equal.getStatusCode().value());
        assertEquals(400, before.getStatusCode().value());
    }

    @Test void anotherAccountMayUseTheSameTime() {
        CurrentUser other = mock(CurrentUser.class);
        when(other.id()).thenReturn(2);
        CalendarEventController second = new CalendarEventController(events, reminders, other, lock);
        assertEquals(2, second.create(input("Tài khoản B", 9, 0, 10, 0)).getUserId());
    }

    @Test void updatingSomeoneElsesEventIs404BeforeAnyOverlapCheck() {
        CurrentUser other = mock(CurrentUser.class);
        when(other.id()).thenReturn(2);
        CalendarEventController second = new CalendarEventController(events, reminders, other, lock);
        ResponseStatusException error = assertThrows(ResponseStatusException.class, () -> second.update(10, input("X", 9, 0, 10, 0)));
        assertEquals(404, error.getStatusCode().value());
        verify(lock, never()).lockForCurrentTransaction(anyInt());
    }

    private static CalendarEventController.Input allDay(String title, LocalDateTime day) {
        // Client có thể gửi giờ bất kỳ; server chuẩn hóa về 00:00 → 00:00 hôm sau.
        return new CalendarEventController.Input(title, null, day.withHour(8), day.withHour(9), null, true, null, null, null);
    }

    @Test void allDayEventIsRejectedWhenTheDayHasATimedEvent() {
        ApiException error = assertThrows(ApiException.class, () -> controller.create(allDay("Cả ngày", DAY)));
        assertEquals("EVENT_OVERLAP", error.getCode());
        verify(events, never()).saveAndFlush(any());
    }

    @Test void allDayEventIsStoredAsWholeDayAndBlocksThatDayOnly() {
        stored.clear();
        CalendarEvent whole = controller.create(allDay("Nghỉ phép", DAY));
        assertEquals(DAY, whole.getStartTime());
        assertEquals(DAY.plusDays(1), whole.getEndTime());
        whole.setEventId(20); stored.add(whole);

        ApiException error = assertThrows(ApiException.class, () -> controller.create(input("Họp", 23, 0, 23, 30)));
        assertTrue(error.getReason().contains("cả ngày"));
        CalendarEvent nextMorning = controller.create(new CalendarEventController.Input("Sáng hôm sau", null,
                DAY.plusDays(1), DAY.plusDays(1).withHour(1), null, false, null, null, null));
        assertEquals(DAY.plusDays(1), nextMorning.getStartTime());
        assertEquals(DAY.plusDays(1), controller.create(allDay("Cả ngày hôm sau", DAY.plusDays(1))).getStartTime());
    }

    @Test void deleteWithRemindersHasItsOwnConflictCode() {
        vn.edu.taskmind.productivity.domain.Reminder child = new vn.edu.taskmind.productivity.domain.Reminder();
        child.setUserId(1); child.setEventId(10);
        when(reminders.findByUserId(1)).thenReturn(List.of(child));
        ApiException error = assertThrows(ApiException.class, () -> controller.delete(10));
        assertEquals("EVENT_HAS_REMINDERS", error.getCode());
    }
}
