package vn.edu.taskmanager.receiver;

import android.app.AlarmManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import vn.edu.taskmanager.reminder.ReminderScheduler;

/**
 * Khôi phục các lịch nhắc đang bật (UC11) khi:
 * - thiết bị khởi động lại (BOOT_COMPLETED);
 * - người dùng cấp lại quyền "Báo thức và lời nhắc" (Android 12+, TC17).
 */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        if (Intent.ACTION_BOOT_COMPLETED.equals(action)
                || AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED.equals(action)) {
            ReminderScheduler.rescheduleAll(context);
        }
    }
}
