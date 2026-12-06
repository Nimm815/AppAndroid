package vn.edu.taskmanager.calendar;

import java.util.List;
import java.util.Locale;

import vn.edu.taskmanager.data.LocalStore;

/**
 * Quy tắc thời gian sự kiện dùng chung cho form, màn hình Lịch và đồng bộ (TC15).
 *
 * Mỗi sự kiện có giờ là khoảng [bắt đầu, kết thúc) trong một ngày, tính bằng phút từ 00:00.
 * Hai sự kiện xung đột khi bắt đầu A &lt; kết thúc B và bắt đầu B &lt; kết thúc A,
 * nên hai sự kiện nối tiếp (A kết thúc 10:00, B bắt đầu 10:00) vẫn hợp lệ.
 *
 * Sự kiện cả ngày (quy tắc nhóm đã chốt) chiếm [00:00, 24:00) của ngày đó, tức 00:00 → 00:00 hôm sau:
 * chặn mọi sự kiện trong ngày, nhưng sự kiện bắt đầu 00:00 hôm sau vẫn hợp lệ. API dùng cùng quy tắc.
 */
public final class EventTimeRules {
    public static final int DAY_MINUTES = 24 * 60;
    private static final int DEFAULT_START = 9 * 60;
    private static final int DEFAULT_LENGTH = 30;

    private EventTimeRules() { }

    public static boolean isAllDay(LocalStore.Entry event) {
        return "all_day".equals(event.label) || event.progress == 1;
    }

    /** "HH:mm" → số phút; giá trị hỏng trả về -1. */
    public static int minutes(String time) {
        if (time == null || time.length() < 5 || time.charAt(2) != ':') return -1;
        try {
            int hour = Integer.parseInt(time.substring(0, 2));
            int minute = Integer.parseInt(time.substring(3, 5));
            if (hour < 0 || hour > 23 || minute < 0 || minute > 59) return -1;
            return hour * 60 + minute;
        } catch (NumberFormatException error) {
            return -1;
        }
    }

    /** Số phút → "HH:mm"; 1440 được ghi là "24:00" để hiển thị mốc nửa đêm. */
    public static String text(int minutes) {
        return String.format(Locale.ROOT, "%02d:%02d", minutes / 60, minutes % 60);
    }

    public static int start(LocalStore.Entry event) {
        if (isAllDay(event)) return 0;
        int value = minutes(event.time);
        return value < 0 ? DEFAULT_START : value;
    }

    /**
     * Giờ kết thúc đã chuẩn hóa. Dữ liệu cũ không có "end:HH:mm" hoặc có giờ kết thúc
     * không sau giờ bắt đầu được hiểu là bắt đầu + 30 phút, tối đa đến 24:00 cùng ngày.
     */
    public static int end(LocalStore.Entry event) {
        if (isAllDay(event)) return DAY_MINUTES;
        int start = start(event);
        int value = event.label != null && event.label.startsWith("end:") ? minutes(event.label.substring(4)) : -1;
        if (value <= start) value = Math.min(start + DEFAULT_LENGTH, DAY_MINUTES);
        return value;
    }

    public static boolean overlaps(int startA, int endA, int startB, int endB) {
        return startA < endB && startB < endA;
    }

    /**
     * Tìm sự kiện có giờ trong cùng ngày giao với [start, end), bỏ qua sự kiện có id = excludeId.
     * Trả về sự kiện sớm nhất bị trùng, hoặc null.
     */
    public static LocalStore.Entry findConflict(List<LocalStore.Entry> events, String date,
                                                int start, int end, String excludeId) {
        LocalStore.Entry first = null;
        for (LocalStore.Entry other : events) {
            if (!"event".equals(other.type)) continue;
            if (other.id != null && other.id.equals(excludeId)) continue;
            if (date == null || !date.equals(other.date)) continue;
            if (!overlaps(start, end, start(other), end(other))) continue;
            if (first == null || start(other) < start(first)) first = other;
        }
        return first;
    }

    /** Sự kiện cũ (đã lưu) có đang trùng với sự kiện khác trong danh sách không. */
    public static LocalStore.Entry findConflict(List<LocalStore.Entry> events, LocalStore.Entry event) {
        return findConflict(events, event.date, start(event), end(event), event.id);
    }

    public static String range(LocalStore.Entry event) {
        return isAllDay(event) ? "Cả ngày" : text(start(event)) + "–" + text(end(event));
    }
}
