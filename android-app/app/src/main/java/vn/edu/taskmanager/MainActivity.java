package vn.edu.taskmanager;

import android.os.Bundle;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.EditText;
import android.text.Editable;
import android.text.TextWatcher;
import androidx.appcompat.app.AlertDialog;
import java.util.ArrayList;
import java.util.List;
import vn.edu.taskmanager.data.LocalStore;
import androidx.appcompat.app.AppCompatActivity;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import vn.edu.taskmanager.data.Task;
import vn.edu.taskmanager.data.TaskListWithTasks;
import vn.edu.taskmanager.auth.AccountSession;
import vn.edu.taskmanager.sync.WorkspaceSync;

public class MainActivity extends AppCompatActivity implements TaskAdapter.Listener {
    private static final long REMINDER_REFRESH_INTERVAL_MS = 5_000;

    private TaskViewModel model;
    private TaskAdapter adapter;
    private TaskAdapter overdueAdapter, unscheduledAdapter;
    private final TaskHeaderAdapter overdueHeader = new TaskHeaderAdapter();
    private final TaskHeaderAdapter unscheduledHeader = new TaskHeaderAdapter();
    private boolean allDates;
    private List<Task> allTasks = new ArrayList<>();
    private int filter = 0;
    private String query = "";
    private String listId = "";
    private int priorityFilter;
    private int dateFilter = TaskFilters.DATE_CURRENT_VIEW;
    private WorkspaceController workspace;
    private String accountStorageNamespace;
    private final android.content.SharedPreferences.OnSharedPreferenceChangeListener syncListener = (preferences, key) -> {
        if ("status".equals(key)) runOnUiThread(() -> {
            String status = preferences.getString("status", "");
            if (workspace != null) workspace.refreshSyncStatus();
            if (workspace != null && status.startsWith("Đã đồng bộ")) workspace.refresh();
            if (status.startsWith("Chưa lưu") || status.startsWith("Chưa đồng bộ") || status.contains("trùng giờ"))
                Toast.makeText(this, status, Toast.LENGTH_LONG).show();
        });
    };
    private final android.os.Handler dayHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private LocalStore observedLocalStore;
    private final android.content.SharedPreferences.OnSharedPreferenceChangeListener reminderListener = (preferences, key) -> {
        if (LocalStore.REMINDERS_KEY.equals(key) && workspace != null) workspace.refreshVisibleReminders();
    };
    private final Runnable reminderRefresh = new Runnable() {
        @Override public void run() {
            if (workspace != null && workspace.isShowingReminders()
                    && AccountSession.isLoggedIn(MainActivity.this) && WorkspaceSync.configured(MainActivity.this)) {
                WorkspaceSync.refreshReminders(MainActivity.this);
            }
            dayHandler.postDelayed(this, REMINDER_REFRESH_INTERVAL_MS);
        }
    };
    private final Runnable dayCheck = new Runnable() {
        @Override public void run() { if (workspace != null) workspace.checkDayChange(); dayHandler.postDelayed(this, 30000); }
    };
    @Override protected void onResume() {
        super.onResume();
        if (isFinishing()) return;
        String currentStorage = vn.edu.taskmanager.auth.Session.storage(this, "personal_tasks.db");
        if (accountStorageNamespace != null && !accountStorageNamespace.equals(currentStorage)) {
            // Đã đổi tài khoản: recreate() giữ lại ViewModel cũ (đang trỏ vào database của tài khoản trước),
            // nên phải xóa ViewModel trước để màn hình mới mở đúng database của tài khoản hiện tại.
            getViewModelStore().clear();
            recreate();
            return;
        }
        observedLocalStore = new LocalStore(this);
        observedLocalStore.registerChangeListener(reminderListener);
        dayHandler.postDelayed(reminderRefresh, REMINDER_REFRESH_INTERVAL_MS);
        // TC17: quay lại từ Cài đặt → đọc lại quyền; được cấp lại exact alarm thì đặt lại các lịch còn bật.
        boolean exactNow = vn.edu.taskmanager.reminder.ReminderScheduler.hasExactAlarmPermission(this);
        if (exactNow && !exactAlarmGranted) vn.edu.taskmanager.reminder.ReminderScheduler.rescheduleAll(this);
        exactAlarmGranted = exactNow;
        vn.edu.taskmanager.sync.WorkspaceSync.state(this).registerOnSharedPreferenceChangeListener(syncListener);
        if (vn.edu.taskmanager.sync.WorkspaceSync.configured(this)) vn.edu.taskmanager.sync.WorkspaceSync.enqueue(this);
        if (workspace != null) {
            workspace.refreshSyncStatus();
            workspace.checkDayChange();
            workspace.refresh();
            workspace.refreshHabitsFromServer();
        }
        dayHandler.removeCallbacks(dayCheck); dayHandler.postDelayed(dayCheck, 30000);
    }
    @Override protected void onPause() {
        vn.edu.taskmanager.sync.WorkspaceSync.state(this).unregisterOnSharedPreferenceChangeListener(syncListener);
        if (observedLocalStore != null) {
            observedLocalStore.unregisterChangeListener(reminderListener);
            observedLocalStore = null;
        }
        dayHandler.removeCallbacks(reminderRefresh);
        dayHandler.removeCallbacks(dayCheck);
        super.onPause();
    }

    @Override
    protected void onNewIntent(android.content.Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent != null && intent.hasExtra("open_tab") && workspace != null) {
            workspace.selectTab(intent.getIntExtra("open_tab", 0));
        }
    }


    // =========================================================================
    // TC17 — Xin quyền thông báo khi người dùng chủ động bật nhắc việc
    // Dùng chung cho form lời nhắc, công tắc, banner, form sự kiện có nhắc và thói quen có nhắc.
    // =========================================================================
    private static final String NOTIFICATION_PERMISSION = "android.permission.POST_NOTIFICATIONS";
    private boolean exactAlarmGranted = true;
    private boolean exactPromptShown;
    private long permissionRequestedAt;
    private final androidx.activity.result.ActivityResultLauncher<String> notificationPermission =
            registerForActivityResult(new androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
                    this::onNotificationPermissionResult);

    /** Gọi khi người dùng vừa bật một lời nhắc. Cấu hình lời nhắc đã được lưu trước, độc lập với quyền. */
    public void requestReminderPermissions() {
        if (isFinishing()) return;
        if (vn.edu.taskmanager.reminder.ReminderScheduler.hasNotificationPermission(this)) {
            promptExactAlarmIfNeeded();
            return;
        }
        if (android.os.Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(NOTIFICATION_PERMISSION) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            if (shouldShowRequestPermissionRationale(NOTIFICATION_PERMISSION)) {
                // Người dùng đã từ chối một lần: giải thích rồi hỏi lại.
                new AlertDialog.Builder(this).setTitle("Cho phép thông báo nhắc việc?")
                        .setMessage("Lời nhắc của bạn đã được lưu. Ứng dụng cần quyền thông báo để báo đúng giờ.")
                        .setPositiveButton("Tiếp tục", (dialog, which) -> launchNotificationPermission())
                        .setNegativeButton("Để sau", (dialog, which) -> showPermissionDeniedHint())
                        .show();
            } else {
                // Lần đầu hỏi, hoặc hệ thống đã ngừng hiện hộp thoại (xử lý trong kết quả).
                launchNotificationPermission();
            }
            return;
        }
        // Android 12 trở xuống, hoặc đã có quyền nhưng thông báo của app/kênh đang bị tắt.
        showOpenNotificationSettings("Thông báo của TaskMind đang bị tắt nên lời nhắc sẽ không hiện ra. Mở Cài đặt để bật lại?");
    }

    private void launchNotificationPermission() {
        permissionRequestedAt = android.os.SystemClock.elapsedRealtime();
        notificationPermission.launch(NOTIFICATION_PERMISSION);
    }

    private void onNotificationPermissionResult(boolean granted) {
        if (workspace != null) workspace.refresh();
        if (granted) {
            Toast.makeText(this, "Đã bật thông báo nhắc việc.", Toast.LENGTH_SHORT).show();
            promptExactAlarmIfNeeded();
            return;
        }
        long elapsed = android.os.SystemClock.elapsedRealtime() - permissionRequestedAt;
        if (!shouldShowRequestPermissionRationale(NOTIFICATION_PERMISSION) && elapsed < 600) {
            // Kết quả trả về ngay mà không hiện hộp thoại: hệ thống đã ngừng hỏi (từ chối nhiều lần).
            showOpenNotificationSettings("Android không hiện lại hộp thoại xin quyền. Bật “Thông báo” cho TaskMind trong Cài đặt để nhận nhắc việc?");
        } else {
            showPermissionDeniedHint();
        }
    }

    private void showPermissionDeniedHint() {
        Toast.makeText(this, "Lời nhắc vẫn được lưu nhưng sẽ không hiện thông báo cho tới khi bạn cấp quyền.",
                Toast.LENGTH_LONG).show();
    }

    private void showOpenNotificationSettings(String message) {
        new AlertDialog.Builder(this).setTitle("Cần quyền thông báo").setMessage(message)
                .setPositiveButton("Mở Cài đặt", (dialog, which) -> openNotificationSettings())
                .setNegativeButton("Để sau", null).show();
    }

    private void openNotificationSettings() {
        android.content.Intent intent;
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            intent = new android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, getPackageName());
        } else {
            intent = new android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    android.net.Uri.fromParts("package", getPackageName(), null));
        }
        startActivity(intent);
    }

    /** Android 12+: thiếu quyền exact alarm thì vẫn nhắc (có thể trễ); đề nghị mở quyền một lần mỗi phiên. */
    private void promptExactAlarmIfNeeded() {
        if (exactPromptShown || vn.edu.taskmanager.reminder.ReminderScheduler.hasExactAlarmPermission(this)) return;
        exactPromptShown = true;
        new AlertDialog.Builder(this).setTitle("Nhắc việc có thể trễ")
                .setMessage("Thiết bị chưa cho phép báo thức chính xác nên lời nhắc có thể đến trễ vài phút. Mở quyền “Báo thức và lời nhắc”?")
                .setPositiveButton("Mở quyền", (dialog, which) -> openExactAlarmSettings())
                .setNegativeButton("Để sau", null).show();
    }

    public void openExactAlarmSettings() {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.S) return;
        startActivity(new android.content.Intent(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                android.net.Uri.fromParts("package", getPackageName(), null)));
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        exactAlarmGranted = vn.edu.taskmanager.reminder.ReminderScheduler.hasExactAlarmPermission(this);
        // TC18: một số máy/giả lập (LDPlayer, ROM chặn "tự khởi động") không giao BOOT_COMPLETED cho app,
        // nên lời nhắc đang bật mất chuông sau khi khởi động lại. Đặt lại khi mở app; lời nhắc đang tắt
        // hoặc nhắc một lần đã qua chỉ bị hủy, không đổi trạng thái công tắc.
        if (state == null) vn.edu.taskmanager.reminder.ReminderScheduler.rescheduleAll(this);
        accountStorageNamespace = vn.edu.taskmanager.auth.Session.storage(this, "personal_tasks.db");
        WorkspaceController.applyTheme(this);
        setContentView(R.layout.activity_main);
        model = new ViewModelProvider(this).get(TaskViewModel.class);
        RecyclerView list = findViewById(R.id.taskList);
        adapter = new TaskAdapter(this);
        overdueAdapter = new TaskAdapter(this); unscheduledAdapter = new TaskAdapter(this);
        list.setLayoutManager(new LinearLayoutManager(this));
        list.setAdapter(new androidx.recyclerview.widget.ConcatAdapter(adapter, overdueHeader, overdueAdapter,
                unscheduledHeader, unscheduledAdapter));
        // Công việc mới nằm đầu danh sách: cuộn lên để người dùng thấy ngay, không bị che phía trên.
        adapter.registerAdapterDataObserver(new RecyclerView.AdapterDataObserver() {
            @Override public void onItemRangeInserted(int positionStart, int itemCount) {
                if (positionStart == 0) list.scrollToPosition(0);
            }
        });
        if (state != null) {
            filter = state.getInt("filter", 0);
            query = state.getString("query", "");
            listId = state.getString("listId", "");
            allDates = state.getBoolean("allDates", false);
            priorityFilter = state.getInt("priorityFilter", 0);
            dateFilter = state.getInt("dateFilter", TaskFilters.DATE_CURRENT_VIEW);
        }
        workspace = new WorkspaceController(this, state);
        findViewById(R.id.openAiChat).setOnClickListener(view ->
                new AiChatDialog().show(getSupportFragmentManager(), "ai_chat"));
        if (getIntent() != null && getIntent().hasExtra("open_tab")) {
            workspace.selectTab(getIntent().getIntExtra("open_tab", 0));
        }
        model.taskLists.observe(this, lists -> renderTasks());
        model.getHistoryChanged().observe(this, ignored -> workspace.refresh());
        model.tasks.observe(this, tasks -> {
            allTasks = tasks;
            workspace.updateTasks(tasks);
            renderTasks();
        });
        EditText search = findViewById(R.id.searchTasks);
        search.setText(query);
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                query = s.toString();
                renderTasks();
                workspace.searchChanged();
            }
            public void afterTextChanged(Editable value) { }
        });
        findViewById(R.id.filterTasks).setOnClickListener(v -> {
            workspace.lists();
        });
        findViewById(R.id.showStats).setOnClickListener(v -> {
            int done = 0;
            for (Task task : allTasks) if (task.completed) done++;
            new AlertDialog.Builder(this).setTitle("Thống kê công việc")
                    .setMessage("Tổng cộng: " + allTasks.size() + "\nĐã hoàn thành: " + done
                            + "\nChưa hoàn thành: " + (allTasks.size() - done))
                    .setPositiveButton("Đóng", null).show();
        });
        model.getWriteError().observe(this, failed -> {
            if (Boolean.TRUE.equals(failed)) {
                Toast.makeText(this, R.string.save_error, Toast.LENGTH_LONG).show();
                model.clearError();
            }
        });
        findViewById(R.id.addTask).setOnClickListener(v -> workspace.add());
        findViewById(R.id.editCurrentList).setOnClickListener(v -> editTaskList(listId));

    }

    private void renderTasks() {
        if (workspace == null) return;
        List<Task> visible = new ArrayList<>();
        List<Task> overdue = new ArrayList<>(), unscheduled = new ArrayList<>();
        String date = workspace.selectedDate(), today = LocalStore.today();
        TaskListWithTasks collection = findTaskList(listId);
        int done = 0;
        List<Task> source = listId.isEmpty() ? allTasks : collection == null ? new ArrayList<>() : new ArrayList<>(collection.tasks);
        source = new ArrayList<>(source);
        java.util.Collections.sort(source, (a, b) -> a.completed != b.completed ? (a.completed ? 1 : -1) : Long.compare(b.id, a.id));
        for (Task task : source) {
            if (!TaskFilters.matches(task, query, filter, priorityFilter)) continue;
            if (dateFilter == TaskFilters.DATE_OVERDUE) {
                if (TaskFilters.isOverdue(task, today)) visible.add(task);
                continue;
            }
            if (dateFilter == TaskFilters.DATE_UNSCHEDULED) {
                if (TaskFilters.isUnscheduled(task)) visible.add(task);
                continue;
            }
            if (dateFilter != TaskFilters.DATE_ALL && !allDates && !TaskSchedule.onDate(task, date)) {
                if (date.equals(today)) {
                    if (TaskSchedule.overdue(task, today)) overdue.add(task);
                    else if (task.scheduledDate.isEmpty()) unscheduled.add(task);
                }
                continue;
            }
            visible.add(task);
            if (task.completed) done++;
        }
        adapter.submitList(visible);
        overdueAdapter.submitList(overdue); unscheduledAdapter.submitList(unscheduled);
        overdueHeader.show(overdue.isEmpty() ? "" : "Quá hạn · " + overdue.size());
        unscheduledHeader.show(unscheduled.isEmpty() ? "" : "Chưa lên lịch · " + unscheduled.size());
        TextView empty = findViewById(R.id.emptyMessage);
        empty.setText(allDates ? "Không có công việc phù hợp.\nChạm + để thêm."
                : "Không có công việc cho ngày " + displayDate(date) + ".\nChạm + để lên lịch.");
        empty.setVisibility(visible.isEmpty() && overdue.isEmpty() && unscheduled.isEmpty() ? View.VISIBLE : View.GONE);
        TextView summary = findViewById(R.id.taskSummary);
        summary.setVisibility(workspace.isHabitsOnly() ? View.GONE : View.VISIBLE);
        int total = visible.size() + overdue.size() + unscheduled.size();
        for (Task task : unscheduled) if (task.completed) done++;
        summary.setText(collection == null ? getString(R.string.task_summary, total, done)
                : getString(R.string.list_completion, collection.completedCount(), collection.tasks.size()));
        findViewById(R.id.editCurrentList).setVisibility(collection != null && !workspace.isHabitsOnly() ? View.VISIBLE : View.GONE);
        String label = filter == 1 ? "Chưa hoàn thành" : filter == 2 ? "Đã hoàn thành" : "Tất cả";
        if (dateFilter == TaskFilters.DATE_OVERDUE) label = "Công việc quá hạn";
        else if (dateFilter == TaskFilters.DATE_UNSCHEDULED) label = "Chưa lên lịch";
        else if (priorityFilter != 0) label += " · " + TaskPriority.label(priorityFilter);
        if (collection != null) label = collection.list.title;
        if (!workspace.isHabitsOnly()) {
            ((TextView) findViewById(R.id.listHeading)).setText(!allDates ? "Công việc ngày " + displayDate(date)
                    : collection != null ? collection.list.title : !listId.isEmpty() ? getString(R.string.task_lists)
                    : dateFilter == TaskFilters.DATE_ALL && filter == 0 && priorityFilter == 0
                    ? "Tất cả công việc" : label);
            ((TextView) findViewById(R.id.taskCount)).setText(String.valueOf(visible.size() + overdue.size() + unscheduled.size()));
        }
    }

    public static String displayDate(String date) {
        if (date.isEmpty()) return "Chưa lên lịch";
        String[] parts = date.split("-");
        return parts[2] + "/" + parts[1] + "/" + parts[0];
    }
    public void renderTaskDates() { renderTasks(); }
    public void showSelectedDay() {
        workspace.showDailyOverview();
        allDates = false; filter = 0; listId = ""; query = "";
        dateFilter = TaskFilters.DATE_CURRENT_VIEW;
        ((EditText) findViewById(R.id.searchTasks)).setText(""); renderTasks();
    }

    public boolean isDailyOverview() { return !allDates; }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putInt("filter", filter);
        state.putString("query", query);
        state.putString("listId", listId);
        state.putBoolean("allDates", allDates);
        state.putInt("priorityFilter", priorityFilter);
        state.putInt("dateFilter", dateFilter);
        workspace.saveState(state);
        super.onSaveInstanceState(state);
    }

    private void showEditor(long id, String title, String date, int priority) {
        if (getSupportFragmentManager().findFragmentByTag("task_editor") == null) {
            TaskEditorDialog dialog = TaskEditorDialog.newInstance(id, title, date, priority);
            dialog.requireArguments().putString("listId", listId);
            dialog.show(getSupportFragmentManager(), "task_editor");
        }
    }

    public void refreshWorkspace() { renderTasks(); workspace.refresh(); }
    void showAllHabits() { if (workspace != null) workspace.showAllHabits(); }
    void onHabitSaved(vn.edu.taskmanager.cloud.CloudModels.Habit habit) {
        if (workspace != null) workspace.onRemoteHabitSaved(habit);
    }
    void saveHabitToServer(Integer id, java.util.Map<String, Object> body,
            vn.edu.taskmanager.cloud.CloudRepository.Result<vn.edu.taskmanager.cloud.CloudModels.Habit> callback) {
        if (workspace != null) workspace.saveHabitToServer(id, body, callback);
        else callback.error("Màn hình quản lý thói quen chưa sẵn sàng");
    }

    @Override protected void onDestroy() {
        if (workspace != null) workspace.close();
        super.onDestroy();
    }
    public void entrySaved(LocalStore.Entry entry) {
        workspace.entrySaved(entry);
        if ("note".equals(entry.type)) workspace.syncJournalNote(entry);
    }
    public void syncJournalNote(LocalStore.Entry entry) { workspace.syncJournalNote(entry); }
    public void deleteJournalNote(LocalStore.Entry entry) { workspace.deleteJournalNote(entry); }
    public void syncCalendarEvent(LocalStore.Entry entry) {
        String time = entry.progress == 1 ? "" : entry.time;
        model.syncCalendarEvent(entry.id, entry.title, entry.date, time, entry.body);
    }
    public void deleteCalendarEvent(String eventId) { model.deleteCalendarEvent(eventId); }
    public void taskSaved(String date) {
        if (!listId.isEmpty()) { workspace.selectTab(0); return; }
        workspace.taskSaved(date);
    }
    public String currentTaskListId() { return listId; }
    public TaskListWithTasks findTaskList(String id) {
        List<TaskListWithTasks> lists = model.taskLists.getValue();
        if (lists != null) for (TaskListWithTasks item : lists) if (item.list.id.equals(id)) return item;
        return null;
    }
    public void openTaskList(String id) {
        workspace.showDailyOverview();
        useTaskFilter(0, "", id);
        workspace.selectTab(0);
    }
    public void editTaskList(String id) {
        if (getSupportFragmentManager().findFragmentByTag("list_editor") != null) return;
        TaskListWithTasks item = findTaskList(id);
        if (!id.isEmpty() && item == null) return;
        TaskListEditorDialog.create(item).show(getSupportFragmentManager(), "list_editor");
    }
    public void taskListDeleted(String id) {
        if (listId.equals(id)) { useTaskFilter(0, "", ""); workspace.refresh(); }
    }
    public void createTask() { showEditor(0, "", workspace.selectedDate(), 2); }
    public void selectWorkspaceTab(int tab) { workspace.selectTab(tab); }
    public void useTaskFilter(int status, String keyword, String collection) {
        allDates = true;
        filter = status; query = keyword; listId = collection;
        dateFilter = TaskFilters.DATE_ALL;
        ((EditText) findViewById(R.id.searchTasks)).setText(keyword);
        renderTasks();
    }
    public int getPriorityFilter() { return priorityFilter; }
    public void setPriorityFilter(int value) {
        priorityFilter = value;
        renderTasks();
    }
    public int getDateFilter() { return dateFilter; }
    public void setDateFilter(int value) {
        dateFilter = value;
        allDates = value != TaskFilters.DATE_CURRENT_VIEW;
        renderTasks();
    }
    public void setTaskStatusFilter(int value) {
        filter = value;
        listId = "";
        allDates = true;
        dateFilter = TaskFilters.DATE_ALL;
        renderTasks();
    }
    @Override public void onBackPressed() {
        if (!workspace.back()) super.onBackPressed();
    }

    @Override public void onEdit(Task task) { showEditor(task.id, task.title, task.scheduledDate, task.priority); }
    @Override public void onDelete(Task task) {
        DeleteTaskDialog.newInstance(task.id, task.title)
                .show(getSupportFragmentManager(), "delete_task");
    }
    @Override public void onCompleted(Task task, boolean completed) {
        model.setCompleted(task.id, completed);
    }
}
