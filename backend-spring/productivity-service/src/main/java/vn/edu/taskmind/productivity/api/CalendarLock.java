package vn.edu.taskmind.productivity.api;

import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Map;

/**
 * Tuần tự hóa thao tác "kiểm tra trùng giờ rồi ghi" theo từng chủ lịch.
 *
 * Dùng khóa tên của MySQL (GET_LOCK) trên chính kết nối của giao dịch hiện tại,
 * nên hai yêu cầu đồng thời của cùng một tài khoản — kể cả từ hai kết nối khác nhau —
 * phải chờ nhau. Khóa được nhả sau khi giao dịch commit hoặc rollback.
 */
@Component
@Profile("dev")
public class CalendarLock {
    static final int WAIT_SECONDS = 5;
    private final DataSource dataSource;

    public CalendarLock(DataSource dataSource) { this.dataSource = dataSource; }

    public void lockForCurrentTransaction(int userId) {
        if (!TransactionSynchronizationManager.isSynchronizationActive())
            throw new IllegalStateException("Khóa lịch phải được gọi bên trong giao dịch");
        Connection connection = DataSourceUtils.getConnection(dataSource);
        if (!DataSourceUtils.isConnectionTransactional(connection, dataSource))
            throw new IllegalStateException("Khóa lịch cần dùng kết nối của giao dịch hiện tại");
        String name = "taskmind.calendar." + userId;
        if (!acquire(connection, name))
            throw new ApiException(HttpStatus.CONFLICT, "CALENDAR_BUSY",
                    "Lịch đang được cập nhật từ yêu cầu khác. Hãy thử lại.", Map.of());
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCompletion(int status) { release(connection, name); }
        });
    }

    private static boolean acquire(Connection connection, String name) {
        try (PreparedStatement statement = connection.prepareStatement("SELECT GET_LOCK(?, ?)")) {
            statement.setString(1, name);
            statement.setInt(2, WAIT_SECONDS);
            try (ResultSet result = statement.executeQuery()) {
                return result.next() && result.getInt(1) == 1;
            }
        } catch (SQLException error) {
            throw new IllegalStateException("Không lấy được khóa lịch", error);
        }
    }

    private static void release(Connection connection, String name) {
        try (PreparedStatement statement = connection.prepareStatement("SELECT RELEASE_LOCK(?)")) {
            statement.setString(1, name);
            statement.executeQuery().close();
        } catch (SQLException ignored) {
            // MySQL tự nhả khóa tên khi kết nối đóng; không làm hỏng phản hồi đã commit.
        }
    }
}
