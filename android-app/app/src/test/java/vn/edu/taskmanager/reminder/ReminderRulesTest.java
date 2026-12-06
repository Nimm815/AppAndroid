package vn.edu.taskmanager.reminder;

import static org.junit.Assert.*;

import java.util.Arrays;
import java.util.Calendar;
import org.junit.Test;
import vn.edu.taskmanager.data.Reminder;

/** TC16: quy tắc lặp đọc/ghi hai chiều và ngày nhắc sớm qua nửa đêm. */
public class ReminderRulesTest {
    @Test public void repeatRulesRoundTrip() {
        assertEquals("ONCE", ReminderRules.toApiRule(Reminder.REPEAT_ONCE, null));
        assertEquals("DAILY", ReminderRules.toApiRule(Reminder.REPEAT_DAILY, null));
        String rule = ReminderRules.toApiRule(Reminder.REPEAT_WEEKDAYS,
                Arrays.asList(Calendar.SUNDAY, Calendar.MONDAY, Calendar.WEDNESDAY));
        assertEquals("WEEKDAYS:1,3,7", rule);

        Reminder back = new Reminder();
        ReminderRules.applyApiRule(rule, back);
        assertEquals(Reminder.REPEAT_WEEKDAYS, back.repeatType);
        assertTrue(back.daysOfWeek.containsAll(Arrays.asList(Calendar.MONDAY, Calendar.WEDNESDAY, Calendar.SUNDAY)));
        assertEquals(3, back.daysOfWeek.size());

        ReminderRules.applyApiRule(null, back);
        assertEquals(Reminder.REPEAT_ONCE, back.repeatType);
        ReminderRules.applyApiRule("DAILY", back);
        assertEquals(Reminder.REPEAT_DAILY, back.repeatType);
    }

    @Test public void allSevenDaysIsDaily() {
        assertEquals("DAILY", ReminderRules.toApiRule(Reminder.REPEAT_WEEKDAYS, Arrays.asList(1, 2, 3, 4, 5, 6, 7)));
    }

    @Test public void fifteenMinutesEarlyAcrossMidnightUsesPreviousDay() {
        assertArrayEquals(new String[]{"2026-12-06", "23:50"}, ReminderRules.eventReminderMoment("2026-12-07", "00:05", 15));
        assertArrayEquals(new String[]{"2026-12-31", "23:45"}, ReminderRules.eventReminderMoment("2027-01-01", "00:00", 15));
        assertArrayEquals(new String[]{"2026-12-07", "08:45"}, ReminderRules.eventReminderMoment("2026-12-07", "09:00", 15));
    }

    private static Reminder custom(String title, String time, String repeat) {
        Reminder r = new Reminder(); r.title = title; r.time = time; r.repeatType = repeat; return r;
    }

    @Test public void duplicateConfigurationIgnoresEnabledStateAndCase() {
        Reminder old = custom("Uong nuoc", "14:14", Reminder.REPEAT_DAILY);
        old.isEnabled = false;
        assertTrue(ReminderRules.sameConfiguration(old, " uong NUOC ", "", "14:14", Reminder.REPEAT_DAILY, "", null));
        assertFalse(ReminderRules.sameConfiguration(old, "Uong nuoc", "", "14:15", Reminder.REPEAT_DAILY, "", null));
        assertFalse(ReminderRules.sameConfiguration(old, "Doc sach", "", "14:14", Reminder.REPEAT_DAILY, "", null));
        assertFalse(ReminderRules.sameConfiguration(old, "Uong nuoc", "", "14:14", Reminder.REPEAT_ONCE, "", null));
    }

    @Test public void duplicateComparesDateForOnceAndDaysForWeekdays() {
        Reminder once = custom("Hop", "08:00", Reminder.REPEAT_ONCE); once.date = "2026-12-07";
        assertTrue(ReminderRules.sameConfiguration(once, "Hop", "", "08:00", Reminder.REPEAT_ONCE, "2026-12-07", null));
        assertFalse(ReminderRules.sameConfiguration(once, "Hop", "", "08:00", Reminder.REPEAT_ONCE, "2026-12-08", null));
        Reminder week = custom("Gym", "18:00", Reminder.REPEAT_WEEKDAYS);
        week.daysOfWeek = Arrays.asList(Calendar.MONDAY, Calendar.FRIDAY);
        assertTrue(ReminderRules.sameConfiguration(week, "Gym", "", "18:00", Reminder.REPEAT_WEEKDAYS, "",
                Arrays.asList(Calendar.FRIDAY, Calendar.MONDAY)));
        assertFalse(ReminderRules.sameConfiguration(week, "Gym", "", "18:00", Reminder.REPEAT_WEEKDAYS, "",
                Arrays.asList(Calendar.MONDAY)));
    }

    @Test public void habitRemindersCompareTargetNotTitle() {
        Reminder habit = custom("Nhắc A", "07:00", Reminder.REPEAT_DAILY);
        habit.targetType = Reminder.TARGET_HABIT; habit.targetId = "h1";
        assertTrue(ReminderRules.sameConfiguration(habit, "Tên khác", "h1", "07:00", Reminder.REPEAT_DAILY, "", null));
        assertFalse(ReminderRules.sameConfiguration(habit, "Nhắc A", "h2", "07:00", Reminder.REPEAT_DAILY, "", null));
        assertFalse("nhắc tự do không trùng nhắc thói quen cùng tên",
                ReminderRules.sameConfiguration(habit, "Nhắc A", "", "07:00", Reminder.REPEAT_DAILY, "", null));
    }
}
