package vn.edu.taskmanager.data;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** Dữ liệu bổ sung cho bản giao diện cục bộ. Công việc vẫn nằm trong Room. */
public class LocalStore {
    public static final String REMINDERS_KEY = "reminders";

    public static class Entry {
        public String id, type, title, body, date, time, created, remoteJournalId = "";
        public String label = "";
        public boolean bookmarked;
        public String sourceId = "", sourceType = "";
        public String icon = "🌱", color = "#5B6FDE", targetUnit = "lần", reminderTime = "";
        public int targetCount = 1, weekdays = 127, currentStreak, longestStreak, completedDays, scheduledDays;
        public double completionRate;
        public boolean scheduleConfigured, reminderEnabled;
        public int progress = -1;
        public java.util.Map<String, Integer> dailyProgress = new java.util.HashMap<>();
        public List<String> days = new ArrayList<>();
        public int progressOn(String date) {
            if (days.contains(date)) return 100;
            Integer value = dailyProgress.get(date); return value == null ? 0 : value;
        }
    }
    private final SharedPreferences preferences;
    private final Context application;
    public LocalStore(Context context) {
        application = context.getApplicationContext();
        preferences = context.getSharedPreferences(vn.edu.taskmanager.auth.Session.storage(context,"personal_workspace"), Context.MODE_PRIVATE);
    }
    public void registerChangeListener(SharedPreferences.OnSharedPreferenceChangeListener listener) {
        preferences.registerOnSharedPreferenceChangeListener(listener);
    }

    public void unregisterChangeListener(SharedPreferences.OnSharedPreferenceChangeListener listener) {
        preferences.unregisterOnSharedPreferenceChangeListener(listener);
    }
    public static String today() { return day(new Date()); }
    public static String day(Date date) {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(date);
    }
    public List<Entry> entries(String type) {
        List<Entry> result = new ArrayList<>();
        try {
            JSONArray array = new JSONArray(preferences.getString("entries", "[]"));
            for (int i = 0; i < array.length(); i++) {
                JSONObject value = array.getJSONObject(i);
                Entry entry = new Entry();
                entry.id = value.getString("id");
                entry.type = value.getString("type");
                entry.title = value.getString("title");
                entry.body = value.optString("body");
                entry.label = value.optString("label");
                entry.date = value.optString("date");
                entry.time = value.optString("time", "09:00");
                entry.created = value.optString("created", entry.date);
                entry.remoteJournalId = value.optString("remoteJournalId", "");
                entry.bookmarked = value.optBoolean("bookmarked");
                entry.sourceId = value.optString("sourceId");
                entry.sourceType = value.optString("sourceType");
                entry.icon = value.optString("icon", "🌱");
                entry.color = value.optString("color", "#5B6FDE");
                entry.targetUnit = value.optString("targetUnit", "lần");
                entry.targetCount = value.optInt("targetCount", 1);
                entry.weekdays = value.optInt("weekdays", 127);
                entry.currentStreak = value.optInt("currentStreak");
                entry.longestStreak = value.optInt("longestStreak");
                entry.completedDays = value.optInt("completedDays");
                entry.scheduledDays = value.optInt("scheduledDays");
                entry.completionRate = safeCompletionRate(value.optDouble("completionRate", 0.0));
                entry.scheduleConfigured = value.optBoolean("scheduleConfigured");
                entry.reminderEnabled = value.optBoolean("reminderEnabled");
                entry.reminderTime = value.optString("reminderTime");
                entry.progress = value.optInt("progress", -1);
                JSONObject progress = value.optJSONObject("dailyProgress");
                if (progress != null) for (java.util.Iterator<String> keys = progress.keys(); keys.hasNext();) {
                    String day = keys.next(); entry.dailyProgress.put(day, progress.optInt(day));
                }
                JSONArray days = value.optJSONArray("days");
                if (days != null) for (int j = 0; j < days.length(); j++) entry.days.add(days.getString(j));
                if (type == null || type.equals(entry.type)) result.add(entry);
            }
        } catch (JSONException error) {
            throw new IllegalStateException("Không đọc được dữ liệu cục bộ", error);
        }
        return result;
    }
    public Entry find(String id) {
        for (Entry entry : entries(null)) if (entry.id.equals(id)) return entry;
        return null;
    }
    public void save(Entry entry) {
        save(entry, true);
    }
    public void saveFromSync(Entry entry) {
        save(entry, false);
    }
    private void save(Entry entry, boolean notifySync) {
        synchronized (LocalStore.class) {
            List<Entry> all = entries(null);
            if (entry.id == null) {
                entry.id = UUID.randomUUID().toString();
                entry.created = today();
            }
            for (int i = all.size() - 1; i >= 0; i--) if (all.get(i).id.equals(entry.id)) all.remove(i);
            all.add(entry);
            write(all);
            if (notifySync && syncable(entry))
                vn.edu.taskmanager.sync.WorkspaceSync.changed(application);
        }
    }
    public void delete(String id) {
        delete(id, true);
    }
    public void deleteFromSync(String id) {
        delete(id, false);
    }
    private void delete(String id, boolean notifySync) {
        synchronized (LocalStore.class) {
            List<Entry> all = entries(null);
            Entry removed = null;
            for (Entry entry : all) if (entry.id.equals(id)) removed = entry;
            for (int i = all.size() - 1; i >= 0; i--) if (all.get(i).id.equals(id)) all.remove(i);
            write(all);
            if (notifySync && removed != null && syncable(removed))
                vn.edu.taskmanager.sync.WorkspaceSync.changed(application);
        }
    }
    private boolean syncable(Entry entry) {
        return ("habit".equals(entry.type) && !"server_api".equals(entry.sourceType))
                || "event".equals(entry.type);
    }
    public void checkHabit(Entry entry, String day, boolean checked) {
        synchronized (LocalStore.class) {
            if (entry.days.contains(day) == checked) return;
            entry.dailyProgress.put(day, checked ? 100 : 0);
            entry.days.remove(day);
            if (checked) entry.days.add(day);
            save(entry);

        }
    }
    public void setHabitProgress(Entry entry, String day, int progress) {
        if (progress < 0 || progress > 100) throw new IllegalArgumentException("Mức hoàn thành từ 0 đến 100");
        synchronized (LocalStore.class) {
            entry.dailyProgress.put(day, progress); entry.days.remove(day);
            if (progress == 100) entry.days.add(day);
            save(entry);
        }
    }
    public void recordActivity(String type, String sourceId, String title, String date, int progress) {
        synchronized (LocalStore.class) {
            Entry log = new Entry();
            log.type = "note"; log.sourceType = type; log.sourceId = sourceId;
            log.title = title; log.date = date; log.progress = progress;
            log.time = new SimpleDateFormat("HH:mm", Locale.ROOT).format(new Date());
            log.body = progress == 100 ? "Đã hoàn thành" : "Đã bỏ đánh dấu hoàn thành";
            log.label = "habit".equals(type) ? "Thói quen" : "Công việc";
            save(log);
        }
    }
    private void write(List<Entry> all) {
        JSONArray array = new JSONArray();
        try {
            for (Entry entry : all) {
                JSONObject value = new JSONObject();
                value.put("id", entry.id).put("type", entry.type).put("title", entry.title)
                        .put("body", entry.body).put("label", entry.label).put("date", entry.date).put("time", entry.time)
                        .put("created", entry.created).put("remoteJournalId", entry.remoteJournalId)
                        .put("bookmarked", entry.bookmarked)
                        .put("days", new JSONArray(entry.days)).put("sourceId", entry.sourceId)
                        .put("sourceType", entry.sourceType).put("progress", entry.progress)
                        .put("dailyProgress", new JSONObject(entry.dailyProgress))
                        .put("icon", entry.icon).put("color", entry.color).put("targetUnit", entry.targetUnit)
                        .put("targetCount", entry.targetCount).put("weekdays", entry.weekdays)
                        .put("currentStreak", entry.currentStreak).put("longestStreak", entry.longestStreak)
                        .put("completedDays", entry.completedDays).put("scheduledDays", entry.scheduledDays)
                        .put("completionRate", safeCompletionRate(entry.completionRate)).put("scheduleConfigured", entry.scheduleConfigured)
                        .put("reminderEnabled", entry.reminderEnabled).put("reminderTime", entry.reminderTime);
                array.put(value);
            }
        } catch (JSONException error) { throw new IllegalStateException(error); }
        preferences.edit().putString("entries", array.toString()).apply();
    }

    /** Old local records may not have this field; never let NaN break JSON persistence. */
    public static double safeCompletionRate(double value) {
        if (Double.isNaN(value) || Double.isInfinite(value)) return 0.0;
        return Math.max(0.0, Math.min(100.0, value));
    }

    public List<Reminder> reminders() {
        List<Reminder> result = new ArrayList<>();
        try {
            JSONArray array = new JSONArray(preferences.getString(REMINDERS_KEY, "[]"));
            for (int i = 0; i < array.length(); i++) {
                result.add(Reminder.fromJson(array.getJSONObject(i)));
            }
        } catch (JSONException e) {
            // Trả về rỗng nếu lỗi định dạng
        }
        return result;
    }

    public Reminder findReminder(String id) {
        if (id == null) return null;
        for (Reminder r : reminders()) {
            if (id.equals(r.id)) return r;
        }
        return null;
    }

    public Reminder findReminderByEvent(String eventId) {
        if (eventId == null || eventId.isEmpty()) return null;
        for (Reminder r : reminders()) {
            if (r.isFromEvent && eventId.equals(r.targetId)) return r;
        }
        return null;
    }

    public void saveReminder(Reminder reminder) {
        saveReminder(reminder, true);
    }
    public void saveReminderFromSync(Reminder reminder) {
        saveReminder(reminder, false);
    }
    private void saveReminder(Reminder reminder, boolean notifySync) {
        synchronized (LocalStore.class) {
            List<Reminder> all = reminders();
            if (reminder.id == null || reminder.id.isEmpty()) {
                reminder.id = UUID.randomUUID().toString();
            }
            for (int i = all.size() - 1; i >= 0; i--) {
                if (all.get(i).id.equals(reminder.id)) {
                    all.remove(i);
                }
            }
            all.add(reminder);
            writeReminders(all, notifySync);
        }
    }

    public void deleteReminder(String id) {
        deleteReminder(id, true);
    }
    public void deleteReminderFromSync(String id) {
        deleteReminder(id, false);
    }
    private void deleteReminder(String id, boolean notifySync) {
        if (id == null) return;
        synchronized (LocalStore.class) {
            List<Reminder> all = reminders();
            for (int i = all.size() - 1; i >= 0; i--) {
                if (all.get(i).id.equals(id)) {
                    all.remove(i);
                }
            }
            writeReminders(all, notifySync);
        }
    }

    public void deleteReminderByEvent(String eventId) {
        if (eventId == null || eventId.isEmpty()) return;
        synchronized (LocalStore.class) {
            List<Reminder> all = reminders();
            for (int i = all.size() - 1; i >= 0; i--) {
                if (all.get(i).isFromEvent && eventId.equals(all.get(i).targetId)) {
                    all.remove(i);
                }
            }
            writeReminders(all, true);
        }
    }

    public void writeReminders(List<Reminder> all) {
        writeReminders(all, true);
    }
    private void writeReminders(List<Reminder> all, boolean notifySync) {
        JSONArray array = new JSONArray();
        for (Reminder r : all) {
            array.put(r.toJson());
        }
        String value = array.toString();
        if (!value.equals(preferences.getString(REMINDERS_KEY, "[]"))) {
            preferences.edit().putString(REMINDERS_KEY, value).apply();
            if (notifySync) vn.edu.taskmanager.sync.WorkspaceSync.changed(application);
        }
    }
}
