package com.sep490.slms2026.migration;

import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.stereotype.Component;

import java.sql.Connection;

/**
 * Chạy bộ migration cũ {@link LegacySchemaSync} đúng một lần.
 *
 * <ul>
 *   <li>DB production đã có trước Flyway: được baseline ở V1, nên bước này bù các thay đổi
 *       mà DB còn thiếu so với V1 (nếu production chưa chạy bản code mới nhất).</li>
 *   <li>DB mới: V1 đã tạo đủ schema, bước này không làm thay đổi gì.</li>
 * </ul>
 *
 * <p>Chạy ngoài transaction: code cũ chạy ở chế độ autocommit và tự bắt lỗi từng bước.
 * Trong một transaction PostgreSQL, chỉ cần một lệnh lỗi là toàn bộ các lệnh sau bị huỷ.</p>
 */
@Component
public class V2__LegacySchemaSync extends BaseJavaMigration {

    @Override
    public boolean canExecuteInTransaction() {
        return false;
    }

    @Override
    public void migrate(Context context) throws Exception {
        Connection connection = context.getConnection();
        boolean previousAutoCommit = connection.getAutoCommit();
        connection.setAutoCommit(true);
        try {
            JdbcTemplate jdbcTemplate = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
            new LegacySchemaSync(jdbcTemplate).run();
        } finally {
            connection.setAutoCommit(previousAutoCommit);
        }
    }
}
