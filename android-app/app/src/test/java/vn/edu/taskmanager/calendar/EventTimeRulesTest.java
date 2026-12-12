package vn.edu.taskmanager.calendar;

import static org.junit.Assert.*;

import java.util.Arrays;
import java.util.List;
import org.junit.Test;
import vn.edu.taskmanager.data.LocalStore;

/** TC15 phía Android: cùng quy tắc [bắt đầu, kết thúc) với API. */
public class EventTimeRulesTest {
    private static LocalStore.Entry event(String id, String date, String start, String end) {
        LocalStore.Entry e = new LocalStore.Entry();
        e.id = id; e.type = "event"; e.title = id; e.date = date; e.time = start;
        e.label = end == null ? "" : "end:" + end; e.progress = 0;
        return e;
    }

    private final LocalStore.Entry a = event("A", "2026-12-07", "09:00", "10:00");
    private final List<LocalStore.Entry> day = Arrays.asList(a, event("B", "2026-12-07", "11:00", "12:00"));

    @Test public void overlappingContainedAndCoveringAreConflicts() {
        assertSame(a, EventTimeRules.findConflict(day, "2026-12-07", 9 * 60 + 30, 10 * 60 + 30, null));
        assertSame(a, EventTimeRules.findConflict(day, "2026-12-07", 9 * 60 + 15, 9 * 60 + 45, null));
        assertSame(a, EventTimeRules.findConflict(day, "2026-12-07", 8 * 60, 11 * 60, null));
    }

    @Test public void backToBackAndOtherDaysAreAllowed() {
        assertNull(EventTimeRules.findConflict(day, "2026-12-07", 10 * 60, 11 * 60, null));
        assertNull(EventTimeRules.findConflict(day, "2026-12-07", 8 * 60, 9 * 60, null));
        assertNull(EventTimeRules.findConflict(day, "2026-12-08", 9 * 60 + 30, 10 * 60 + 30, null));
    }

    @Test public void editingExcludesItselfButNotOthers() {
        assertNull(EventTimeRules.findConflict(day, "2026-12-07", 9 * 60, 10 * 60, "A"));
        assertSame(a, EventTimeRules.findConflict(day, "2026-12-07", 9 * 60 + 30, 10 * 60 + 30, "B"));
    }

    @Test public void legacyEventWithoutEndUsesThirtyMinutesCappedAtMidnight() {
        assertEquals(9 * 60 + 30, EventTimeRules.end(event("old", "2026-12-07", "09:00", null)));
        assertEquals(EventTimeRules.DAY_MINUTES, EventTimeRules.end(event("late", "2026-12-07", "23:45", null)));
        assertEquals(9 * 60 + 30, EventTimeRules.end(event("bad", "2026-12-07", "09:00", "08:00")));
    }

    @Test public void allDayEventOccupiesTheWholeDayOnly() {
        LocalStore.Entry allDay = event("all", "2026-12-07", "00:00", null);
        allDay.label = "all_day"; allDay.progress = 1;
        List<LocalStore.Entry> list = Arrays.asList(allDay);
        assertSame(allDay, EventTimeRules.findConflict(list, "2026-12-07", 9 * 60, 10 * 60, null));
        assertSame(allDay, EventTimeRules.findConflict(list, "2026-12-07", 23 * 60 + 30, EventTimeRules.DAY_MINUTES, null));
        assertNull("00:00 hôm sau vẫn được phép", EventTimeRules.findConflict(list, "2026-12-08", 0, 60, null));
        assertEquals("Cả ngày", EventTimeRules.range(allDay));
    }

    @Test public void newAllDayEventIsBlockedByTimedEventSameDay() {
        assertSame(a, EventTimeRules.findConflict(day, "2026-12-07", 0, EventTimeRules.DAY_MINUTES, null));
        assertNull(EventTimeRules.findConflict(day, "2026-12-08", 0, EventTimeRules.DAY_MINUTES, null));
    }

    @Test public void overnightEventEndsNextDay() {
        assertTrue(EventTimeRules.isOvernight("23:30", "06:00"));
        assertFalse(EventTimeRules.isOvernight("09:00", "10:00"));
        assertEquals("end:06:00+1", EventTimeRules.endLabel("23:30", "06:00"));
        assertEquals("end:10:00", EventTimeRules.endLabel("09:00", "10:00"));
        LocalStore.Entry sleep = event("sleep", "2026-12-07", "23:30", "06:00+1");
        assertEquals(EventTimeRules.DAY_MINUTES + 6 * 60, EventTimeRules.end(sleep));
        assertEquals("23:30–06:00 hôm sau", EventTimeRules.range(sleep));
    }

    @Test public void overnightEventConflictsWithNextMorningOnly() {
        LocalStore.Entry sleep = event("sleep", "2026-12-07", "23:30", "06:00+1");
        List<LocalStore.Entry> list = Arrays.asList(sleep);
        assertSame("05:00 hôm sau vẫn đang ngủ", sleep, EventTimeRules.findConflict(list, "2026-12-08", 5 * 60, 7 * 60, null));
        assertNull("06:00 hôm sau nối tiếp được", EventTimeRules.findConflict(list, "2026-12-08", 6 * 60, 7 * 60, null));
        assertNull(EventTimeRules.findConflict(list, "2026-12-07", 22 * 60, 23 * 60 + 30, null));
        // Sự kiện mới qua nửa đêm đè lên sự kiện sáng hôm sau.
        LocalStore.Entry morning = event("gym", "2026-12-08", "05:00", "06:00");
        assertSame(morning, EventTimeRules.findConflict(Arrays.asList(morning), "2026-12-07",
                23 * 60, EventTimeRules.DAY_MINUTES + 7 * 60, null));
    }

    @Test public void existingConflictIsReportedForCalendarLabel() {
        LocalStore.Entry c = event("C", "2026-12-07", "09:30", "10:30");
        assertSame(a, EventTimeRules.findConflict(Arrays.asList(a, c), c));
        assertEquals("09:00–10:00", EventTimeRules.range(a));
    }
}
