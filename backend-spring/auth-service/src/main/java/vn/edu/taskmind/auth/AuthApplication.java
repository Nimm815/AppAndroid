package vn.edu.taskmind.auth;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class AuthApplication {
    public static void main(String[] args) {
        // Toàn hệ thống dùng giờ Việt Nam: MySQL lưu đúng giờ người dùng thấy trong app.
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Asia/Ho_Chi_Minh"));
        SpringApplication.run(AuthApplication.class, args);
    }
}
