package vn.edu.taskmanager;

import android.app.DatePickerDialog;
import android.app.Dialog;
import android.app.TimePickerDialog;
import android.content.Context;
import android.os.Bundle;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.widget.SwitchCompat;
import androidx.fragment.app.DialogFragment;

import vn.edu.taskmanager.calendar.EventTimeRules;
import vn.edu.taskmanager.data.LocalStore;
import vn.edu.taskmanager.data.Reminder;
import vn.edu.taskmanager.reminder.ReminderRules;
import vn.edu.taskmanager.reminder.ReminderScheduler;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Hộp thoại tạo và sửa sự kiện lịch (UC10) kèm liên kết lời nhắc (UC11).
 */
public class EventEditorDialog extends DialogFragment {

    private EditText editTitle, editDescription;
    private SwitchCompat switchAllDay;
    private Button btnDate, btnStartTime, btnEndTime;
    private Spinner spinnerHabit, spinnerReminder;
    private LinearLayout timeContainer;

    private String selectedDate;
    private String startTime = "09:00";
    private String endTime = "09:30";
    private boolean isAllDay = false;
    private String eventId = null;

    private final List<String> habitIds = new ArrayList<>();
    private final List<String> habitNames = new ArrayList<>();

    public static EventEditorDialog create(String id, String defaultDate) {
        EventEditorDialog dialog = new EventEditorDialog();
        Bundle args = new Bundle();
        args.putString("id", id);
        args.putString("date", defaultDate);
        dialog.setArguments(args);
        return dialog;
    }

    @NonNull
    @Override
    public Dialog onCreateDialog(Bundle state) {
        eventId = getArguments() != null ? getArguments().getString("id") : null;
        selectedDate = getArguments() != null ? getArguments().getString("date", LocalStore.today()) : LocalStore.today();
        if (selectedDate == null || selectedDate.isEmpty()) {
            selectedDate = LocalStore.today();
        }

        LocalStore store = new LocalStore(requireContext());
        LocalStore.Entry old = eventId != null ? store.find(eventId) : null;

        View view = getLayoutInflater().inflate(R.layout.dialog_event_editor, null);
        editTitle = view.findViewById(R.id.eventTitle);
        editDescription = view.findViewById(R.id.eventDescription);
        switchAllDay = view.findViewById(R.id.eventAllDay);
        btnDate = view.findViewById(R.id.eventDate);
        btnStartTime = view.findViewById(R.id.eventStartTime);
        btnEndTime = view.findViewById(R.id.eventEndTime);
        timeContainer = view.findViewById(R.id.eventTimeContainer);
        spinnerHabit = view.findViewById(R.id.eventHabitChoice);
        spinnerReminder = view.findViewById(R.id.eventReminderChoice);

        // Nạp danh sách thói quen
        habitIds.clear();
        habitNames.clear();
        habitIds.add("");
        habitNames.add("Không liên kết thói quen");
        for (LocalStore.Entry habit : store.entries("habit")) {
            habitIds.add(habit.id);
            habitNames.add(habit.title);
        }
        ArrayAdapter<String> habitAdapter = new ArrayAdapter<>(requireContext(),
                android.R.layout.simple_spinner_dropdown_item, habitNames);
        spinnerHabit.setAdapter(habitAdapter);

        // Thiết lập giờ mặc định theo quy tắc UC10:
        // Hôm nay: mốc nửa giờ tiếp theo (ví dụ 09:12 -> 09:30, kết thúc 10:00). Ngày khác: 09:00 - 09:30.
        if (old == null) {
            if (LocalStore.today().equals(selectedDate)) {
                Calendar now = Calendar.getInstance();
                int minute = now.get(Calendar.MINUTE);
                if (minute < 30) {
                    now.set(Calendar.MINUTE, 30);
                } else {
                    now.add(Calendar.HOUR_OF_DAY, 1);
                    now.set(Calendar.MINUTE, 0);
                }
                startTime = String.format(Locale.ROOT, "%02d:%02d", now.get(Calendar.HOUR_OF_DAY), now.get(Calendar.MINUTE));
                now.add(Calendar.MINUTE, 30);
                endTime = String.format(Locale.ROOT, "%02d:%02d", now.get(Calendar.HOUR_OF_DAY), now.get(Calendar.MINUTE));
            } else {
                startTime = "09:00";
                endTime = "09:30";
            }
        } else {
            editTitle.setText(old.title);
            editDescription.setText(old.body);
            selectedDate = old.date;
            startTime = old.time != null && !old.time.isEmpty() ? old.time : "09:00";
            // Lấy endTime từ label (format "end:HH:mm" hoặc mặc định sau 30p)
            if (old.label != null && old.label.startsWith("end:")) {
                // Bỏ hậu tố "+1" của sự kiện qua nửa đêm, chỉ giữ "HH:mm".
                endTime = old.label.substring(4, Math.min(old.label.length(), 9));
            } else {
                endTime = computeDefaultEnd(startTime);
            }
            isAllDay = "all_day".equals(old.label) || old.progress == 1; // progress == 1 lưu flag cả ngày
            int hIndex = habitIds.indexOf(old.sourceId);
            if (hIndex >= 0) spinnerHabit.setSelection(hIndex);
        }

        btnDate.setText(selectedDate);
        btnStartTime.setText(startTime);
        showEndTime(btnEndTime);
        switchAllDay.setChecked(isAllDay);
        timeContainer.setVisibility(isAllDay ? View.GONE : View.VISIBLE);

        setupReminderOptions();

        switchAllDay.setOnCheckedChangeListener((buttonView, isChecked) -> {
            isAllDay = isChecked;
            timeContainer.setVisibility(isChecked ? View.GONE : View.VISIBLE);
            setupReminderOptions();
        });

        btnDate.setOnClickListener(v -> {
            String[] parts = selectedDate.split("-");
            int y = Integer.parseInt(parts[0]);
            int m = Integer.parseInt(parts[1]) - 1;
            int d = Integer.parseInt(parts[2]);
            new DatePickerDialog(requireContext(), (view1, year, month, dayOfMonth) -> {
                selectedDate = String.format(Locale.ROOT, "%04d-%02d-%02d", year, month + 1, dayOfMonth);
                btnDate.setText(selectedDate);
            }, y, m, d).show();
        });

        btnStartTime.setOnClickListener(v -> {
            String[] parts = startTime.split(":");
            int h = Integer.parseInt(parts[0]);
            int m = Integer.parseInt(parts[1]);
            new TimePickerDialog(requireContext(), (view12, hourOfDay, minute) -> {
                boolean wasOvernight = EventTimeRules.isOvernight(startTime, endTime);
                startTime = String.format(Locale.ROOT, "%02d:%02d", hourOfDay, minute);
                btnStartTime.setText(startTime);
                // Sự kiện trong ngày: tự đẩy kết thúc sau 30 phút nếu kết thúc <= bắt đầu.
                // Sự kiện đã qua nửa đêm (ví dụ ngủ 23:30 → 06:00) thì giữ nguyên giờ kết thúc.
                if (!wasOvernight && endTime.compareTo(startTime) <= 0) {
                    endTime = computeDefaultEnd(startTime);
                }
                showEndTime(btnEndTime);
            }, h, m, true).show();
        });

        btnEndTime.setOnClickListener(v -> {
            String[] parts = endTime.split(":");
            int h = Integer.parseInt(parts[0]);
            int m = Integer.parseInt(parts[1]);
            new TimePickerDialog(requireContext(), (view13, hourOfDay, minute) -> {
                endTime = String.format(Locale.ROOT, "%02d:%02d", hourOfDay, minute);
                showEndTime(btnEndTime);
            }, h, m, true).show();
        });

        AlertDialog.Builder builder = new AlertDialog.Builder(requireContext())
                .setTitle(old == null ? "Thêm sự kiện lịch" : "Sửa sự kiện lịch")
                .setView(view)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.save, null);

        if (old != null) {
            builder.setNeutralButton(R.string.delete, (dialog1, which) -> confirmDelete(old));
        }

        AlertDialog dialog = builder.create();
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String title = editTitle.getText().toString().trim();
            if (title.isEmpty()) {
                editTitle.setError("Vui lòng nhập tiêu đề sự kiện (1-80 ký tự)");
                return;
            }
            if (title.length() > 80) {
                editTitle.setError("Tiêu đề không quá 80 ký tự");
                return;
            }

            if (!isAllDay) {
                // Kết thúc sớm hơn bắt đầu = kéo sang hôm sau (hợp lệ); chỉ chặn khi trùng đúng giờ bắt đầu.
                if (endTime.equals(startTime)) {
                    new AlertDialog.Builder(requireContext())
                            .setTitle("Thời gian không hợp lệ")
                            .setMessage("Thời gian kết thúc phải khác thời gian bắt đầu.")
                            .setPositiveButton("Đồng ý", null)
                            .show();
                    return;
                }
            }
            // TC15: chặn trước khi ghi LocalStore, tạo công việc liên kết hoặc đặt chuông.
            // Sự kiện cả ngày chiếm 00:00 → 00:00 hôm sau.
            int start = isAllDay ? 0 : EventTimeRules.minutes(startTime);
            boolean overnight = !isAllDay && EventTimeRules.isOvernight(startTime, endTime);
            int end = isAllDay ? EventTimeRules.DAY_MINUTES
                    : EventTimeRules.minutes(endTime) + (overnight ? EventTimeRules.DAY_MINUTES : 0);
            LocalStore.Entry conflict = EventTimeRules.findConflict(store.entries("event"), selectedDate, start, end, eventId);
            if (conflict != null) {
                String mine = isAllDay ? "Sự kiện cả ngày" : "Khoảng " + startTime + "–" + EventTimeRules.endText(end);
                new AlertDialog.Builder(requireContext())
                        .setTitle("Trùng giờ")
                        .setMessage(mine + " trùng với “" + conflict.title + "” (" + EventTimeRules.range(conflict)
                                + "). Hãy chọn giờ hoặc ngày khác; sự kiện chưa được lưu.")
                        .setPositiveButton("Đồng ý", null)
                        .show();
                return;
            }

            LocalStore.Entry entry = old != null ? old : new LocalStore.Entry();
            entry.type = "event";
            entry.title = title;
            entry.body = editDescription.getText().toString().trim();
            entry.date = selectedDate;
            entry.time = isAllDay ? "00:00" : startTime;
            entry.label = isAllDay ? "all_day" : EventTimeRules.endLabel(startTime, endTime);
            entry.progress = isAllDay ? 1 : 0;

            int habitPos = spinnerHabit.getSelectedItemPosition();
            if (habitPos > 0) {
                entry.sourceId = habitIds.get(habitPos);
                entry.sourceType = "habit";
            } else {
                entry.sourceId = "";
                entry.sourceType = "";
            }

            store.save(entry);
            if (getActivity() instanceof MainActivity) {
                ((MainActivity) getActivity()).syncCalendarEvent(entry);
            }

            // Xử lý lời nhắc đi kèm (UC11)
            int reminderChoice = spinnerReminder.getSelectedItemPosition();
            handleReminderForEvent(requireContext(), entry, reminderChoice, isAllDay, startTime, selectedDate);

            if (getActivity() instanceof MainActivity) {
                // TC17: người dùng vừa chủ động bật nhắc cho sự kiện.
                if (reminderChoice > 0) ((MainActivity) getActivity()).requestReminderPermissions();
                ((MainActivity) getActivity()).entrySaved(entry);
                ((MainActivity) getActivity()).refreshWorkspace();
            }
            dismiss();
        }));

        return dialog;
    }

    private void setupReminderOptions() {
        String[] options;
        if (isAllDay) {
            options = new String[]{"Không nhắc", "Đúng lúc (09:00)"};
        } else {
            options = new String[]{"Không nhắc", "Đúng lúc", "Trước 15 phút"};
        }
        ArrayAdapter<String> adapter = new ArrayAdapter<>(requireContext(),
                android.R.layout.simple_spinner_dropdown_item, options);
        spinnerReminder.setAdapter(adapter);

        if (eventId != null) {
            LocalStore store = new LocalStore(requireContext());
            Reminder r = store.findReminderByEvent(eventId);
            if (r != null && r.isEnabled) {
                if (isAllDay) {
                    spinnerReminder.setSelection(1);
                } else {
                    spinnerReminder.setSelection(r.eventReminderMinutes == 15 ? 2 : 1);
                }
            } else {
                spinnerReminder.setSelection(0);
            }
        }
    }

    /** Hiện giờ kết thúc; thêm "(hôm sau)" để người dùng thấy sự kiện kéo qua nửa đêm. */
    private void showEndTime(Button button) {
        button.setText(EventTimeRules.isOvernight(startTime, endTime) ? endTime + " (hôm sau)" : endTime);
    }

    private static String computeDefaultEnd(String start) {
        try {
            String[] parts = start.split(":");
            int h = Integer.parseInt(parts[0]);
            int m = Integer.parseInt(parts[1]) + 30;
            if (m >= 60) {
                h = (h + 1) % 24;
                m %= 60;
            }
            return String.format(Locale.ROOT, "%02d:%02d", h, m);
        } catch (Exception e) {
            return "10:00";
        }
    }

    private void handleReminderForEvent(Context context, LocalStore.Entry entry, int reminderChoice,
                                        boolean allDay, String startTimeStr, String dateStr) {
        LocalStore store = new LocalStore(context);
        if (reminderChoice == 0) {
            // "Không nhắc": Hủy và xóa lời nhắc cũ nếu có
            Reminder oldRem = store.findReminderByEvent(entry.id);
            if (oldRem != null) {
                ReminderScheduler.cancel(context, oldRem);
                store.deleteReminder(oldRem.id);
            }
            return;
        }

        Reminder reminder = store.findReminderByEvent(entry.id);
        if (reminder == null) {
            reminder = new Reminder();
        }
        reminder.title = entry.title;
        reminder.targetType = Reminder.TARGET_EVENT;
        reminder.targetId = entry.id;
        reminder.targetName = "Sự kiện: " + entry.title;
        reminder.isFromEvent = true;
        reminder.repeatType = Reminder.REPEAT_ONCE;
        reminder.date = dateStr;
        reminder.isEnabled = true;

        if (allDay) {
            reminder.time = "09:00";
            reminder.eventReminderMinutes = 0;
        } else if (reminderChoice == 2) { // Trước 15 phút
            reminder.eventReminderMinutes = 15;
            // Sự kiện 00:00–00:14 thì giờ nhắc rơi vào ngày hôm trước.
            String[] moment = ReminderRules.eventReminderMoment(dateStr, startTimeStr, 15);
            reminder.date = moment[0];
            reminder.time = moment[1];
        } else { // Đúng lúc
            reminder.eventReminderMinutes = 0;
            reminder.time = startTimeStr;
        }

        ReminderScheduler.schedule(context, reminder);
    }

    private void confirmDelete(LocalStore.Entry entry) {
        // Nút "Xóa" của form tự đóng form (fragment bị gỡ) trước khi người dùng bấm xác nhận,
        // nên lấy sẵn Activity ở đây thay vì gọi requireContext() trong callback (gây crash).
        android.app.Activity activity = requireActivity();
        android.content.Context appContext = activity.getApplicationContext();
        new AlertDialog.Builder(activity)
                .setTitle("Xóa sự kiện?")
                .setMessage("Bạn có muốn xóa sự kiện và lời nhắc liên quan không?")
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.delete, (d, w) -> {
                    LocalStore store = new LocalStore(appContext);
                    Reminder rem = store.findReminderByEvent(entry.id);
                    if (rem != null) {
                        ReminderScheduler.cancel(appContext, rem);
                        store.deleteReminder(rem.id);
                    }
                    store.delete(entry.id);
                    if (activity instanceof MainActivity && !activity.isFinishing()) {
                        ((MainActivity) activity).deleteCalendarEvent(entry.id);
                        ((MainActivity) activity).refreshWorkspace();
                    }
                })
                .show();
    }
}
