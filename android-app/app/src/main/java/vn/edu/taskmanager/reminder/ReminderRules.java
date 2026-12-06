package vn.edu.taskmanager.reminder;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import vn.edu.taskmanager.data.Reminder;

/**
 * Chuyển đổi lời nhắc giữa app và API (TC16).
 *
 * Quy tắc lặp trên API: ONCE, DAILY, hoặc WEEKDAYS:1,3,7 (đề xuất của kế hoạch: T2=1 … CN=7).
 * Trong app, daysOfWeek dùng hằng số Calendar (CN=1, T2=2 … T7=7).
 */
public final class ReminderRules {
    private ReminderRules() { }

    public static String toApiRule(String repeatType, List<Integer> calendarDays) {
        if (Reminder.REPEAT_ONCE.equals(repeatType)) return "ONCE";
        if (Reminder.REPEAT_WEEKDAYS.equals(repeatType) && calendarDays != null
                && !calendarDays.isEmpty() && calendarDays.size() < 7) {
            List<Integer> iso = new ArrayList<>();
            for (int day : calendarDays) {
                int value = isoDay(day);
                if (value > 0 && !iso.contains(value)) iso.add(value);
            }
            Collections.sort(iso);
            StringBuilder rule = new StringBuilder("WEEKDAYS:");
            for (int i = 0; i < iso.size(); i++) {
                if (i > 0) rule.append(',');
                rule.append(iso.get(i));
            }
            return rule.toString();
        }
        return "DAILY";
    }

    /** Ghi repeatType và daysOfWeek của lời nhắc từ quy tắc API; giá trị lạ được hiểu là ONCE. */
    public static void applyApiRule(String rule, Reminder target) {
        String value = rule == null ? "" : rule.trim().toUpperCase(Locale.ROOT);
        target.daysOfWeek = new ArrayList<>();
        if ("DAILY".equals(value)) {
            target.repeatType = Reminder.REPEAT_DAILY;
        } else if (value.startsWith("WEEKDAYS:")) {
            for (String part : value.substring(9).split(",")) {
                try {
                    int calendar = calendarDay(Integer.parseInt(part.trim()));
                    if (calendar > 0 && !target.daysOfWeek.contains(calendar)) target.daysOfWeek.add(calendar);
                } catch (NumberFormatException ignored) { }
            }
            target.repeatType = target.daysOfWeek.isEmpty() ? Reminder.REPEAT_DAILY : Reminder.REPEAT_WEEKDAYS;
        } else {
            target.repeatType = Reminder.REPEAT_ONCE;
        }
    }

    /** Calendar.SUNDAY..SATURDAY → 1 (T2) .. 7 (CN). */
    static int isoDay(int calendarDay) {
        if (calendarDay == Calendar.SUNDAY) return 7;
        if (calendarDay >= Calendar.MONDAY && calendarDay <= Calendar.SATURDAY) return calendarDay - 1;
        return -1;
    }

    static int calendarDay(int isoDay) {
        if (isoDay == 7) return Calendar.SUNDAY;
        if (isoDay >= 1 && isoDay <= 6) return isoDay + 1;
        return -1;
    }

    /**
     * Ngày giờ nhắc của sự kiện. Nhắc sớm 15 phút cho sự kiện 00:00–00:14 rơi vào ngày hôm trước.
     * Trả về {ngày yyyy-MM-dd, giờ HH:mm}.
     */
    public static String[] eventReminderMoment(String eventDate, String startTime, int minutesBefore) {
        String[] parts = startTime.split(":");
        int total = Integer.parseInt(parts[0]) * 60 + Integer.parseInt(parts[1]) - minutesBefore;
        String date = eventDate;
        if (total < 0) {
            total += 24 * 60;
            date = previousDay(eventDate);
        }
        return new String[]{date, String.format(Locale.ROOT, "%02d:%02d", total / 60, total % 60)};
    }

    static String previousDay(String date) {
        String[] p = date.split("-");
        Calendar day = Calendar.getInstance();
        day.clear();
        day.set(Integer.parseInt(p[0]), Integer.parseInt(p[1]) - 1, Integer.parseInt(p[2]));
        day.add(Calendar.DAY_OF_MONTH, -1);
        return String.format(Locale.ROOT, "%04d-%02d-%02d", day.get(Calendar.YEAR),
                day.get(Calendar.MONTH) + 1, day.get(Calendar.DAY_OF_MONTH));
    }

    /**
     * UC11: hai lời nhắc trùng cấu hình khi cùng đối tượng (cùng thói quen, hoặc cùng tiêu đề nếu là nhắc tự do),
     * cùng giờ và cùng lịch lặp (cùng ngày nếu "Một lần", cùng tập thứ nếu "Chọn thứ").
     * Không xét trạng thái bật/tắt: lời nhắc đang tắt bật lại vẫn tạo ra bản trùng.
     */
    public static boolean sameConfiguration(Reminder existing, String title, String targetId, String time,
                                            String repeatType, String date, List<Integer> days) {
        if (existing == null || !safe(existing.time).equals(safe(time))
                || !safe(existing.repeatType).equals(safe(repeatType))) return false;
        boolean sameTarget = targetId != null && !targetId.isEmpty()
                ? targetId.equals(existing.targetId)
                : (existing.targetId == null || existing.targetId.isEmpty() || Reminder.TARGET_CUSTOM.equals(existing.targetType))
                        && safe(title).trim().equalsIgnoreCase(safe(existing.title).trim());
        if (!sameTarget) return false;
        if (Reminder.REPEAT_ONCE.equals(repeatType)) return safe(existing.date).equals(safe(date));
        if (Reminder.REPEAT_WEEKDAYS.equals(repeatType)) {
            List<Integer> a = new ArrayList<>(existing.daysOfWeek == null ? new ArrayList<>() : existing.daysOfWeek);
            List<Integer> b = new ArrayList<>(days == null ? new ArrayList<Integer>() : days);
            Collections.sort(a); Collections.sort(b);
            return a.equals(b);
        }
        return true;
    }

    private static String safe(String value) { return value == null ? "" : value; }
}
