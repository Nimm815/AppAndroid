package vn.edu.taskmanager.sync;

import android.content.Context;
import android.content.SharedPreferences;
import androidx.annotation.NonNull;
import androidx.work.Worker;
import androidx.work.WorkerParameters;
import com.google.gson.Gson;
import java.util.*;
import java.util.concurrent.TimeUnit;
import okhttp3.OkHttpClient;
import retrofit2.*;
import retrofit2.http.*;
import retrofit2.converter.gson.GsonConverterFactory;
import vn.edu.taskmanager.cloud.CloudModels;
import vn.edu.taskmanager.data.*;

/** Đồng bộ dữ liệu hiện có với CRUD API của task-service và productivity-service. */
public final class WorkspaceSyncWorker extends Worker {
    interface TaskApi {
        @GET("api/lists") Call<List<CloudModels.TaskList>> lists();
        @POST("api/lists") Call<CloudModels.TaskList> createList(@Body Map<String,Object> body);
        @PUT("api/lists/{id}") Call<CloudModels.TaskList> updateList(@Path("id") int id,@Body Map<String,Object> body);
        @DELETE("api/lists/{id}") Call<Void> deleteList(@Path("id") int id);
        @GET("api/tasks") Call<List<CloudModels.Task>> tasks(@Query("status") String status,@Query("sort") String sort);
        @POST("api/tasks") Call<CloudModels.Task> createTask(@Body Map<String,Object> body);
        @PUT("api/tasks/{id}") Call<CloudModels.Task> updateTask(@Path("id") int id,@Body Map<String,Object> body);
        @DELETE("api/tasks/{id}") Call<Void> deleteTask(@Path("id") int id);
        @PATCH("api/tasks/{id}/completion") Call<CloudModels.Task> complete(@Path("id") int id,@Body Map<String,Object> body);
        @PATCH("api/tasks/{id}/progress") Call<CloudModels.Task> progress(@Path("id") int id,@Body Map<String,Object> body);
    }
    interface CalendarApi {
        @GET("api/calendar-events") Call<List<CalendarEvent>> events();
        @POST("api/calendar-events") Call<CalendarEvent> create(@Body Map<String,Object> body);
        @PUT("api/calendar-events/{id}") Call<CalendarEvent> update(@Path("id") int id,@Body Map<String,Object> body);
        @DELETE("api/calendar-events/{id}") Call<Void> delete(@Path("id") int id);
        @GET("api/reminders") Call<List<RemoteReminder>> reminders();
        @POST("api/reminders") Call<RemoteReminder> createReminder(@Body Map<String,Object> body);
        @PUT("api/reminders/{id}") Call<RemoteReminder> updateReminder(@Path("id") int id,@Body Map<String,Object> body);
        @DELETE("api/reminders/{id}") Call<Void> deleteReminder(@Path("id") int id);
    }
    static final class CalendarEvent {
        int eventId; String title,description,startTime,endTime; Boolean allDay;
    }
    static final class RemoteReminder {
        int reminderId; Integer taskId,eventId; String title,remindAt,repeatRule; Boolean isEnabled;
    }

    private final Gson gson = new Gson();
    public WorkspaceSyncWorker(@NonNull Context context,@NonNull WorkerParameters parameters){super(context,parameters);}

    @NonNull @Override public Result doWork() {
        Context context=getApplicationContext();
        SharedPreferences state=WorkspaceSync.state(context);
        if(!WorkspaceSync.configured(context)) {
            state.edit().putString("status","Chưa cấu hình địa chỉ API.").apply(); return Result.success();
        }
        if(!vn.edu.taskmanager.auth.AccountSession.isLoggedIn(context)) {
            state.edit().putString("status","Đăng nhập để đồng bộ công việc và lịch; dữ liệu cục bộ vẫn được giữ.").apply();
            return Result.success();
        }
        boolean remindersOnly = getInputData().getBoolean(WorkspaceSync.REMINDERS_ONLY, false);
        try {
            CalendarApi calendar=service(vn.edu.taskmanager.BuildConfig.HABIT_URL,context).create(CalendarApi.class);
            if (remindersOnly) {
                syncReminders(context, calendar);
                return Result.success();
            }

            TaskDatabase db=TaskDatabase.getInstance(context);
            LegacyTaskListImporter.importOnce(context,db);
            TaskApi tasks=service(vn.edu.taskmanager.BuildConfig.TASK_URL,context).create(TaskApi.class);
            syncTasks(context,db,tasks);
            // Thứ tự: tạo/sửa sự kiện (cha) → lời nhắc (con, cần ID sự kiện trên server) → xóa sự kiện đã bỏ.
            Set<String> localEvents=syncEvents(context,calendar);
            syncReminders(context,calendar);
            deleteRemovedEvents(context,calendar,localEvents);
            Map<String,String> conflicts=WorkspaceSync.eventConflicts(context);
            String status=conflicts.isEmpty()?"Đã đồng bộ công việc, danh sách, sự kiện và nhắc việc lên MySQL."
                    :"Đã đồng bộ các mục khác; "+conflicts.size()+" sự kiện trùng giờ hoặc không hợp lệ chưa lưu lên máy chủ: "
                    +String.join(" ",conflicts.values());
            state.edit().putString("status",status).apply();
            return Result.success();
        } catch(Exception error) {
            if(isStopped())return Result.failure();
            if (remindersOnly) return Result.retry();
            String message=error.getMessage()==null?error.getClass().getSimpleName():error.getMessage();
            state.edit().putString("status","Chưa đồng bộ MySQL: "+message+". Dữ liệu cục bộ vẫn được giữ; ứng dụng sẽ thử lại.").apply();
            return Result.retry();
        }
    }

    private Retrofit service(String base,Context context) {
        OkHttpClient client=new OkHttpClient.Builder().connectTimeout(10,TimeUnit.SECONDS)
                .readTimeout(30,TimeUnit.SECONDS).writeTimeout(30,TimeUnit.SECONDS)
                .addInterceptor(chain->{String token=vn.edu.taskmanager.auth.Session.token(context);
                    okhttp3.Request.Builder request=chain.request().newBuilder();
                    if(token!=null&&!token.isEmpty())request.header("Authorization","Bearer "+token);
                    return chain.proceed(request.build());}).build();
        return new Retrofit.Builder().baseUrl(base).client(client)
                .addConverterFactory(retrofit2.converter.gson.GsonConverterFactory.create()).build();
    }

    private void syncTasks(Context context,TaskDatabase db,TaskApi api)throws Exception {
        SharedPreferences state=WorkspaceSync.state(context);
        Map<String,Integer> listIds=readIds(state,"remote_lists");
        Map<String,Integer> taskIds=readIds(state,"remote_tasks");
        List<CloudModels.TaskList> remoteLists=execute(api.lists());
        Map<Integer,Integer> remoteListToLocal=new HashMap<>();
        for(CloudModels.TaskList remote:remoteLists) {
            String localId=findLocalListId(listIds,remote.id);
            TaskList local=localId==null?null:db.taskListDao().find(localId);
            if(local==null) local=findListByTitle(db,remote.name);
            if(local==null) {
                local=new TaskList(); local.id="server-list-"+remote.id; local.title=remote.name; local.createdAt=System.currentTimeMillis();
                db.taskListDao().insertFromSync(local);
            }
            listIds.put(local.id,remote.id);
        }
        List<TaskListWithTasks> localLists=db.taskListDao().allLists();
        Set<String> localListKeys=new HashSet<>();
        Set<Integer> matchedRemoteLists=new HashSet<>(listIds.values());
        for(TaskListWithTasks row:localLists) {
            TaskList local=row.list;localListKeys.add(local.id);
            Integer remoteId=listIds.get(local.id);Map<String,Object> body=new LinkedHashMap<>();
            body.put("name",local.title);body.put("color","#5B6FDE");
            if(remoteId==null)for(CloudModels.TaskList candidate:remoteLists)
                if(!matchedRemoteLists.contains(candidate.id)&&Objects.equals(candidate.name,local.title)){remoteId=candidate.id;break;}
            CloudModels.TaskList saved=remoteId==null?execute(api.createList(body)):execute(api.updateList(remoteId,body));
            listIds.put(local.id,saved.id);
            matchedRemoteLists.add(saved.id);
        }
        for(String old:new ArrayList<>(listIds.keySet())) if(!localListKeys.contains(old)) {
            executeVoid(api.deleteList(listIds.get(old)));listIds.remove(old);
        }

        List<CloudModels.Task> remoteTasks=execute(api.tasks("ALL","due"));
        Map<Integer,CloudModels.Task> byRemoteId=new HashMap<>();
        for(CloudModels.Task t:remoteTasks)byRemoteId.put(t.id,t);
        Set<Integer> knownTaskIds=new HashSet<>(taskIds.values());
        for(CloudModels.Task remote:remoteTasks) {
            if(knownTaskIds.contains(remote.id))continue;
            Task local=findMatchingTask(db,remote);
            if(local==null) {
                String title=remote.title==null?"":remote.title;
                local=new Task(title);local.scheduledDate=remoteTaskDate(remote);
                local.priority=localPriority(remote.priority);local.progress=remote.progress;local.completed=remote.progress>=100;
                local.note=remote.description==null?"":remote.description;
                long newId=db.taskDao().insertFromSync(local);if(newId<1)continue;local.id=newId;
                if(remote.listId!=null)for(CloudModels.TaskList list:remoteLists)if(list.id==remote.listId) {
                    String localList=findLocalListId(listIds,list.id);
                    if(localList!=null)db.taskListDao().addMember(new TaskListMember(localList,newId));
                }
            }
            taskIds.put(String.valueOf(local.id),remote.id);knownTaskIds.add(remote.id);
        }
        List<Task> localTasks=db.taskDao().allTasks();
        Set<String> localKeys=new HashSet<>();
        Set<Integer> matchedRemoteTasks=new HashSet<>(taskIds.values());
        for(Task local:localTasks) {
            String key=String.valueOf(local.id);localKeys.add(key);
            Map<String,Object> body=taskBody(local,db,listIds);
            Integer remoteId=taskIds.get(key);
            if(remoteId==null)for(CloudModels.Task candidate:remoteTasks)
                if(!matchedRemoteTasks.contains(candidate.id)&&Objects.equals(candidate.title,local.title)
                        &&Objects.equals(remoteTaskDate(candidate),local.scheduledDate==null?"":local.scheduledDate)){remoteId=candidate.id;break;}
            CloudModels.Task saved;
            if(remoteId!=null&&byRemoteId.containsKey(remoteId)) saved=execute(api.updateTask(remoteId,body));
            else saved=execute(api.createTask(body));
            taskIds.put(key,saved.id);
            matchedRemoteTasks.add(saved.id);
            if(local.progress!=saved.progress) execute(api.progress(saved.id,Collections.singletonMap("progress",local.progress)));
        }
        for(String key:new ArrayList<>(taskIds.keySet()))if(!localKeys.contains(key)) {
            executeVoid(api.deleteTask(taskIds.get(key)));taskIds.remove(key);
        }
        state.edit().putString("remote_lists",gson.toJson(listIds)).putString("remote_tasks",gson.toJson(taskIds)).apply();
    }

    private Map<String,Object> taskBody(Task local,TaskDatabase db,Map<String,Integer> lists) {
        Map<String,Object> body=new LinkedHashMap<>();
        body.put("title",local.title);body.put("description",local.note==null||local.note.isBlank()?null:local.note);
        body.put("notes",null);body.put("priority",switch(local.priority){case 1->"URGENT";case 3->"HIGH";case 4->"LOW";default->"MEDIUM";});
        String date=local.scheduledDate==null? "":local.scheduledDate;
        // Công việc của một ngày: bắt đầu 00:00 ngày đó, kết thúc 00:00 ngày hôm sau (giờ Việt Nam).
        if(!date.isBlank()){body.put("startDate",date+"T00:00:00");body.put("dueDate",addDays(date,1)+"T00:00:00");}
        for(TaskListWithTasks row:db.taskListDao().allLists())for(Task t:row.tasks)
            if(t.id==local.id){Integer listId=lists.get(row.list.id);if(listId!=null)body.put("listId",listId);}
        return body;
    }
    /** Ngày của công việc lấy theo StartDate (DueDate là 00:00 hôm sau); dữ liệu cũ thiếu StartDate thì dùng DueDate. */
    private String remoteTaskDate(CloudModels.Task remote){
        if(remote.startDate!=null&&remote.startDate.length()>=10)return remote.startDate.substring(0,10);
        return remote.dueDate!=null&&remote.dueDate.length()>=10?remote.dueDate.substring(0,10):"";
    }
    private Task findMatchingTask(TaskDatabase db,CloudModels.Task remote) {
        String date=remoteTaskDate(remote);
        for(Task local:db.taskDao().allTasks())
            if(Objects.equals(local.title,remote.title)&&Objects.equals(local.scheduledDate==null?"":local.scheduledDate,date))return local;
        return null;
    }
    private int localPriority(String value) {
        if("URGENT".equals(value))return 1;if("HIGH".equals(value))return 3;if("LOW".equals(value))return 4;return 2;
    }

    /**
     * TC15: tạo/sửa từng sự kiện. 409 trùng giờ hoặc 400 dữ liệu sai chỉ đánh dấu đúng bản ghi đó
     * (giữ bản cục bộ để sửa) rồi tiếp tục các sự kiện khác. Ánh xạ ID được lưu ngay sau mỗi thao tác.
     * Trả về id cục bộ của mọi sự kiện còn tồn tại để bước xóa biết sự kiện nào đã bị bỏ.
     */
    private Set<String> syncEvents(Context context,CalendarApi api)throws Exception {
        SharedPreferences state=WorkspaceSync.state(context);
        Map<String,Integer> ids=readIds(state,"remote_events");
        Map<String,String> sent=readStrings(state,"remote_event_sent");
        Map<String,String> conflicts=new LinkedHashMap<>();
        List<CalendarEvent> remote=execute(api.events());
        Map<Integer,CalendarEvent> byId=new HashMap<>();for(CalendarEvent e:remote)byId.put(e.eventId,e);
        LocalStore store=new LocalStore(context);List<LocalStore.Entry> entries=store.entries("event");
        Set<Integer> mapped=new HashSet<>(ids.values());
        for(CalendarEvent value:remote)if(!mapped.contains(value.eventId)) {
            LocalStore.Entry local=findMatchingEvent(entries,value,ids.keySet());
            if(local==null) {
                local=new LocalStore.Entry();local.id="server-event-"+value.eventId;local.type="event";
                local.title=value.title==null?"":value.title;local.body=value.description==null?"":value.description;
                setEntryDateTime(local,value.startTime);
                boolean allDay=Boolean.TRUE.equals(value.allDay);
                local.progress=allDay?1:0;
                local.label=allDay?"all_day":"end:"+timeOf(value.endTime)
                        +(endsNextDay(value)?vn.edu.taskmanager.calendar.EventTimeRules.NEXT_DAY:"");
                store.saveFromSync(local);entries.add(local);
                sent.put(local.id,gson.toJson(eventBody(local)));
            }
            ids.put(local.id,value.eventId);mapped.add(value.eventId);
            saveEventState(state,ids,sent);
        }
        Set<String> keys=new HashSet<>();
        for(LocalStore.Entry entry:entries) {
            if("server_api".equals(entry.sourceType))continue;
            keys.add(entry.id);Map<String,Object> body=eventBody(entry);String json=gson.toJson(body);
            Integer id=ids.get(entry.id);boolean exists=id!=null&&byId.containsKey(id);
            if(exists&&json.equals(sent.get(entry.id)))continue; // không gửi lại dữ liệu chưa đổi
            try {
                CalendarEvent saved=exists?execute(api.update(id,body)):execute(api.create(body));
                ids.put(entry.id,saved.eventId);sent.put(entry.id,json);
                saveEventState(state,ids,sent);
            } catch(SyncException error) {
                if(error.code==409&&"EVENT_OVERLAP".equals(error.apiCode)||error.code==400)
                    conflicts.put(entry.id,"“"+entry.title+"” "+entry.date+" "+vn.edu.taskmanager.calendar.EventTimeRules.range(entry)
                            +": "+error.apiMessage);
                else throw error;
            }
        }
        state.edit().putString("event_conflicts",gson.toJson(conflicts)).apply();
        return keys;
    }

    /** Xóa trên server các sự kiện đã bị xóa cục bộ; xóa lời nhắc con trước rồi mới xóa cha. */
    private void deleteRemovedEvents(Context context,CalendarApi api,Set<String> localEvents)throws Exception {
        SharedPreferences state=WorkspaceSync.state(context);
        Map<String,Integer> ids=readIds(state,"remote_events");
        Map<String,String> sent=readStrings(state,"remote_event_sent");
        List<String> removed=new ArrayList<>();
        for(String key:ids.keySet())if(!localEvents.contains(key))removed.add(key);
        if(removed.isEmpty())return;
        List<RemoteReminder> reminders=execute(api.reminders());
        Map<String,Integer> reminderIds=readIds(state,"remote_reminders");
        Map<String,String> reminderSent=readStrings(state,"remote_reminder_sent");
        for(String key:removed) {
            int remoteEvent=ids.get(key);
            for(RemoteReminder child:reminders)if(child.eventId!=null&&child.eventId==remoteEvent) {
                deleteIgnoringMissing(api.deleteReminder(child.reminderId));
                String local=findLocalKey(reminderIds,child.reminderId);
                if(local!=null){reminderIds.remove(local);reminderSent.remove(local);}
                state.edit().putString("remote_reminders",gson.toJson(reminderIds))
                        .putString("remote_reminder_sent",gson.toJson(reminderSent)).apply();
            }
            deleteIgnoringMissing(api.delete(remoteEvent));
            ids.remove(key);sent.remove(key);
            saveEventState(state,ids,sent); // ghi nhận tiến độ từng bản ghi nếu bị ngắt giữa chừng
        }
    }

    /**
     * TC16: đồng bộ hai chiều lời nhắc gắn sự kiện (loại API đang hỗ trợ).
     * So sánh ba bên: bản cục bộ, bản trên server và bản đã thống nhất lần trước (remote_reminder_sent):
     * chỉ server đổi → tải về và đặt/hủy chuông; cục bộ đổi → PUT; server mất → máy khác đã xóa.
     * Lời nhắc tự do / thói quen chưa có API nên chỉ lưu trên thiết bị.
     */
    private void syncReminders(Context context,CalendarApi api)throws Exception {
        SharedPreferences state=WorkspaceSync.state(context);
        Map<String,Integer> eventIds=readIds(state,"remote_events");
        Map<String,Integer> ids=readIds(state,"remote_reminders");
        Map<String,String> sent=readStrings(state,"remote_reminder_sent");
        LocalStore store=new LocalStore(context);
        List<RemoteReminder> remote=execute(api.reminders());
        Map<Integer,RemoteReminder> byId=new HashMap<>();for(RemoteReminder r:remote)byId.put(r.reminderId,r);
        Map<Integer,String> eventLocalByRemote=new HashMap<>();
        for(Map.Entry<String,Integer> e:eventIds.entrySet())eventLocalByRemote.put(e.getValue(),e.getKey());

        // 1. Lời nhắc mới từ máy khác → tạo trên thiết bị này.
        Set<Integer> mapped=new HashSet<>(ids.values());
        for(RemoteReminder value:remote) {
            if(value.eventId==null||mapped.contains(value.reminderId))continue;
            String localEvent=eventLocalByRemote.get(value.eventId);
            if(localEvent==null)continue;
            Reminder local=store.findReminderByEvent(localEvent);
            if(local!=null&&ids.containsKey(local.id))continue;
            if(local==null) {
                local=new Reminder();
                applyRemote(local,value,localEvent,store.find(localEvent));
                vn.edu.taskmanager.reminder.ReminderScheduler.saveAndScheduleFromSync(context,local);
            }
            ids.put(local.id,value.reminderId);sent.put(local.id,canonical(value));mapped.add(value.reminderId);
            saveReminderState(state,ids,sent);
        }

        // 2. Lời nhắc sự kiện trên thiết bị → gửi lên hoặc nhận thay đổi.
        Set<String> localKeys=new HashSet<>();
        for(Reminder local:store.reminders()) {
            if(!local.isFromEvent&&!Reminder.TARGET_EVENT.equals(local.targetType))continue;
            localKeys.add(local.id);
            Integer remoteEvent=eventIds.get(local.targetId);
            if(remoteEvent==null)continue; // sự kiện cha chưa lên server (ví dụ đang trùng giờ)
            Map<String,Object> body=reminderBody(local,remoteEvent);String mine=canonical(body);
            Integer id=ids.get(local.id);RemoteReminder current=id==null?null:byId.get(id);
            if(id!=null&&current==null) {
                if(mine.equals(sent.get(local.id))) { // máy khác đã xóa, cục bộ không đổi → xóa theo
                    vn.edu.taskmanager.reminder.ReminderScheduler.cancel(context,local);
                    store.deleteReminderFromSync(local.id);
                    ids.remove(local.id);sent.remove(local.id);localKeys.remove(local.id);
                    saveReminderState(state,ids,sent);
                    continue;
                }
                id=null; // cục bộ đã sửa sau đó → tạo lại
            }
            if(current!=null) {
                String theirs=canonical(current);
                if(mine.equals(theirs)){sent.put(local.id,mine);saveReminderState(state,ids,sent);continue;}
                if(mine.equals(sent.get(local.id))) { // chỉ server đổi → nhận về máy này
                    applyRemote(local,current,local.targetId,store.find(local.targetId));
                    vn.edu.taskmanager.reminder.ReminderScheduler.saveAndScheduleFromSync(context,local);
                    sent.put(local.id,theirs);saveReminderState(state,ids,sent);
                    continue;
                }
            }
            RemoteReminder saved=id==null?execute(api.createReminder(body)):execute(api.updateReminder(id,body));
            ids.put(local.id,saved.reminderId);sent.put(local.id,canonical(saved));
            saveReminderState(state,ids,sent);
        }

        // 3. Lời nhắc đã xóa trên thiết bị → xóa trên server.
        for(String key:new ArrayList<>(ids.keySet()))if(!localKeys.contains(key)) {
            deleteIgnoringMissing(api.deleteReminder(ids.get(key)));
            ids.remove(key);sent.remove(key);
            saveReminderState(state,ids,sent);
        }
    }

    private Map<String,Object> reminderBody(Reminder r,int remoteEvent) {
        String date=r.date==null||r.date.isEmpty()?LocalStore.today():r.date;
        Map<String,Object> body=new LinkedHashMap<>();
        body.put("title",r.title==null||r.title.isBlank()?"Nhắc việc":r.title);
        body.put("eventId",remoteEvent);
        body.put("remindAt",date+"T"+safeTime(r.time)+":00");
        body.put("repeatRule",vn.edu.taskmanager.reminder.ReminderRules.toApiRule(r.repeatType,r.daysOfWeek));
        body.put("enabled",r.isEnabled);
        return body;
    }
    private String canonical(Map<String,Object> b) {
        return b.get("title")+"|"+b.get("eventId")+"|"+minute(String.valueOf(b.get("remindAt")))+"|"+b.get("repeatRule")+"|"+b.get("enabled");
    }
    private String canonical(RemoteReminder r) {
        return r.title+"|"+r.eventId+"|"+minute(r.remindAt)+"|"+(r.repeatRule==null?"ONCE":r.repeatRule)+"|"+!Boolean.FALSE.equals(r.isEnabled);
    }
    private String minute(String dateTime){return dateTime!=null&&dateTime.length()>=16?dateTime.substring(0,16):String.valueOf(dateTime);}
    private void applyRemote(Reminder local,RemoteReminder value,String localEvent,LocalStore.Entry event) {
        local.title=value.title==null?"":value.title;
        local.targetType=Reminder.TARGET_EVENT;local.targetId=localEvent;local.isFromEvent=true;
        local.targetName="Sự kiện: "+(event==null?local.title:event.title);
        if(value.remindAt!=null&&value.remindAt.length()>=16){local.date=value.remindAt.substring(0,10);local.time=value.remindAt.substring(11,16);}
        vn.edu.taskmanager.reminder.ReminderRules.applyApiRule(value.repeatRule,local);
        local.isEnabled=!Boolean.FALSE.equals(value.isEnabled);
        boolean onTime=event==null||vn.edu.taskmanager.calendar.EventTimeRules.isAllDay(event)
                ||(Objects.equals(event.date,local.date)&&Objects.equals(safeTime(event.time),local.time));
        local.eventReminderMinutes=onTime?0:15;
    }

    private Map<String,Object> eventBody(LocalStore.Entry e) {
        boolean allDay=vn.edu.taskmanager.calendar.EventTimeRules.isAllDay(e);
        String start,end;
        if(allDay){start=e.date+"T00:00:00";end=addDays(e.date,1)+"T00:00:00";}
        else {
            // Chuẩn hóa như form/màn hình Lịch: dữ liệu cũ thiếu giờ kết thúc = bắt đầu + 30 phút, tối đa 24:00.
            int from=vn.edu.taskmanager.calendar.EventTimeRules.start(e),to=vn.edu.taskmanager.calendar.EventTimeRules.end(e);
            start=e.date+"T"+vn.edu.taskmanager.calendar.EventTimeRules.text(from)+":00";
            // Kết thúc ≥ 24:00 (gồm sự kiện qua nửa đêm như 23:30 → 06:00) thuộc ngày hôm sau.
            int day=vn.edu.taskmanager.calendar.EventTimeRules.DAY_MINUTES;
            end=to>=day?addDays(e.date,1)+"T"+vn.edu.taskmanager.calendar.EventTimeRules.text(to-day)+":00"
                    :e.date+"T"+vn.edu.taskmanager.calendar.EventTimeRules.text(to)+":00";
        }
        Map<String,Object> body=new LinkedHashMap<>();body.put("title",e.title);body.put("description",e.body);
        body.put("startTime",start);body.put("endTime",end);body.put("allDay",allDay);return body;
    }
    /** Sự kiện server kết thúc ở ngày khác ngày bắt đầu (qua nửa đêm). */
    private boolean endsNextDay(CalendarEvent value){
        return value.startTime!=null&&value.endTime!=null&&value.startTime.length()>=10&&value.endTime.length()>=10
                &&!value.startTime.substring(0,10).equals(value.endTime.substring(0,10));
    }
    private String safeTime(String value){return value==null||value.length()<5?"09:00":value.substring(0,5);}
    private String timeOf(String value){return value!=null&&value.length()>=16?value.substring(11,16):"09:30";}
    private void setEntryDateTime(LocalStore.Entry entry,String value){
        if(value!=null&&value.length()>=16){entry.date=value.substring(0,10);entry.time=value.substring(11,16);}
        else {entry.date=LocalStore.today();entry.time="09:00";}
    }
    /** Ghép sự kiện server với bản cục bộ chưa ánh xạ có cùng tên, ngày và giờ bắt đầu; hai sự kiện cùng tên/ngày vẫn có thể là hai bản ghi. */
    private LocalStore.Entry findMatchingEvent(List<LocalStore.Entry> entries,CalendarEvent remote,Set<String> mappedLocal){
        String date=remote.startTime!=null&&remote.startTime.length()>=10?remote.startTime.substring(0,10):"";
        boolean allDay=Boolean.TRUE.equals(remote.allDay);
        for(LocalStore.Entry local:entries) {
            if(mappedLocal.contains(local.id))continue;
            if(!Objects.equals(local.title,remote.title)||!Objects.equals(local.date,date))continue;
            if(allDay?vn.edu.taskmanager.calendar.EventTimeRules.isAllDay(local)
                    :Objects.equals(safeTime(local.time),timeOf(remote.startTime)))return local;
        }
        return null;
    }
    private String addDays(String date,int days){try{java.time.LocalDate parsed=java.time.LocalDate.parse(date);return parsed.plusDays(days).toString();}catch(Exception e){return LocalStore.today();}}
    private void saveEventState(SharedPreferences state,Map<String,Integer> ids,Map<String,String> sent){
        state.edit().putString("remote_events",gson.toJson(ids)).putString("remote_event_sent",gson.toJson(sent)).apply();
    }
    private void saveReminderState(SharedPreferences state,Map<String,Integer> ids,Map<String,String> sent){
        state.edit().putString("remote_reminders",gson.toJson(ids)).putString("remote_reminder_sent",gson.toJson(sent)).apply();
    }
    private String findLocalKey(Map<String,Integer> ids,int remote){for(Map.Entry<String,Integer> e:ids.entrySet())if(e.getValue()==remote)return e.getKey();return null;}
    private void deleteIgnoringMissing(Call<Void> call)throws Exception{
        try{executeVoid(call);}catch(SyncException error){if(error.code!=404)throw error;}
    }
    private Map<String,String> readStrings(SharedPreferences p,String key){try{java.lang.reflect.Type type=new com.google.gson.reflect.TypeToken<Map<String,String>>(){}.getType();Map<String,String> v=gson.fromJson(p.getString(key,"{}"),type);return v==null?new LinkedHashMap<>():v;}catch(Exception e){return new LinkedHashMap<>();}}

    private TaskList findListByTitle(TaskDatabase db,String title){for(TaskListWithTasks row:db.taskListDao().allLists())if(Objects.equals(row.list.title,title))return row.list;return null;}
    private String findLocalListId(Map<String,Integer> ids,int remote){for(Map.Entry<String,Integer> e:ids.entrySet())if(e.getValue()==remote)return e.getKey();return null;}
    private Map<String,Integer> readIds(SharedPreferences p,String key){try{java.lang.reflect.Type type=new com.google.gson.reflect.TypeToken<Map<String,Integer>>(){}.getType();Map<String,Integer> v=gson.fromJson(p.getString(key,"{}"),type);return v==null?new LinkedHashMap<>():v;}catch(Exception e){return new LinkedHashMap<>();}}
    private <T>T execute(Call<T> call)throws Exception{Response<T> r=call.execute();if(!r.isSuccessful())throw failure(r);return r.body();}
    private void executeVoid(Call<Void> call)throws Exception{Response<Void> r=call.execute();if(!r.isSuccessful())throw failure(r);}
    private SyncException failure(Response<?> response)throws java.io.IOException{
        String body=response.errorBody()==null?"":response.errorBody().string();
        String code=null,message=body;
        try{
            Map<?,?> json=gson.fromJson(body,Map.class);
            if(json!=null){
                if(json.get("code")!=null)code=String.valueOf(json.get("code"));
                if(json.get("message")!=null)message=String.valueOf(json.get("message"));
            }
        }catch(RuntimeException ignored){}
        return new SyncException(response.code(),code,message);
    }
    /** Lỗi HTTP có mã nghiệp vụ, ví dụ 409 EVENT_OVERLAP khác 409 EVENT_HAS_REMINDERS. */
    static final class SyncException extends Exception{
        final int code;final String apiCode,apiMessage;
        SyncException(int code,String apiCode,String apiMessage){super("HTTP "+code+" "+apiMessage);this.code=code;this.apiCode=apiCode;this.apiMessage=apiMessage;}
    }
}
