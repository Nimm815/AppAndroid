package vn.edu.taskmind.productivity;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import vn.edu.taskmind.productivity.api.CurrentUser;
import vn.edu.taskmind.productivity.api.ReminderController;
import vn.edu.taskmind.productivity.domain.CalendarEvent;
import vn.edu.taskmind.productivity.domain.Reminder;
import vn.edu.taskmind.productivity.repository.CalendarEventRepository;
import vn.edu.taskmind.productivity.repository.ReminderRepository;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** TC16 phía API: PUT không còn trả 500 và giữ đúng trạng thái bật/tắt. */
class ReminderControllerTest {
    private ReminderRepository reminders;
    private ReminderController controller;
    private Reminder stored;

    @BeforeEach void setUp() {
        reminders = mock(ReminderRepository.class);
        CalendarEventRepository events = mock(CalendarEventRepository.class);
        CurrentUser user = mock(CurrentUser.class);
        when(user.id()).thenReturn(1);
        CalendarEvent event = new CalendarEvent();
        event.setEventId(5); event.setUserId(1);
        when(events.findById(5)).thenReturn(Optional.of(event));
        stored = new Reminder();
        stored.setReminderId(7); stored.setUserId(1); stored.setEventId(5); stored.setTitle("Họp");
        stored.setRemindAt(LocalDateTime.of(2026, 12, 7, 8, 45)); stored.setIsEnabled(true);
        when(reminders.findById(7)).thenReturn(Optional.of(stored));
        when(reminders.saveAndFlush(any())).thenAnswer(call -> call.getArgument(0));
        controller = new ReminderController(reminders, events, "http://127.0.0.1:1", user);
    }

    private ReminderController.Input body(Boolean enabled, String repeat) {
        return new ReminderController.Input("Họp", null, 5, LocalDateTime.of(2026, 12, 7, 8, 45), repeat, enabled);
    }

    @Test void turningOffPersistsAndResponseIsSerializableWithoutLazyEvent() throws Exception {
        ReminderController.View view = controller.update(7, body(false, "DAILY"));
        assertFalse(stored.getIsEnabled());
        assertEquals("DAILY", stored.getRepeatRule());
        ObjectMapper json = new ObjectMapper().registerModule(new JavaTimeModule());
        @SuppressWarnings("unchecked") Map<String, Object> map = json.readValue(json.writeValueAsString(view), Map.class);
        assertEquals(false, map.get("isEnabled"));
        assertEquals(7, map.get("reminderId"));
        assertEquals(5, map.get("eventId"));
        assertFalse(map.containsKey("event"));
    }

    @Test void putWithoutEnabledKeepsPreviousState() {
        stored.setIsEnabled(false);
        controller.update(7, body(null, "ONCE"));
        assertFalse(stored.getIsEnabled());
    }

    @Test void postWithoutEnabledDefaultsToOn() {
        assertTrue(controller.create(body(null, "ONCE")).isEnabled());
    }

    @Test void otherAccountCannotUpdate() {
        stored.setUserId(2);
        assertEquals(404, assertThrows(org.springframework.web.server.ResponseStatusException.class,
                () -> controller.update(7, body(false, "ONCE"))).getStatusCode().value());
        verify(reminders, never()).saveAndFlush(any());
    }
}
