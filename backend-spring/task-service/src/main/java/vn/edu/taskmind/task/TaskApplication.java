package vn.edu.taskmind.task;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class TaskApplication {
    public static void main(String[] args) {
        // Toàn hệ thống dùng giờ Việt Nam: MySQL lưu đúng giờ người dùng thấy trong app.
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Asia/Ho_Chi_Minh"));
        SpringApplication.run(TaskApplication.class, args);
    }
}
