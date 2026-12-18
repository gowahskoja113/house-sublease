package com.sep490.slms2026.config;

import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.provider.jdbctemplate.JdbcTemplateLockProvider;
import net.javacrumbs.shedlock.spring.annotation.EnableSchedulerLock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;

/**
 * Khoá phân tán cho các job {@code @Scheduled} (bảng {@code shedlock}, tạo ở Flyway V3).
 *
 * <p>Khi chạy từ 2 instance trở lên (scale ngang, hoặc lúc deploy container cũ và mới chạy
 * chồng nhau), mỗi job gắn {@code @SchedulerLock} chỉ chạy trên một instance. Không có khoá,
 * các job như phát hành hoá đơn tiền nhà có thể chạy hai lần.</p>
 *
 * <ul>
 *   <li>{@code usingDbTime()}: dùng giờ của PostgreSQL, không phụ thuộc đồng hồ từng máy.</li>
 *   <li>Advice ShedLock chạy ngoài {@code @Transactional} ({@code order} cao hơn), nên khoá chỉ
 *       được nhả sau khi transaction của job đã commit.</li>
 * </ul>
 */
@Configuration
@EnableSchedulerLock(defaultLockAtMostFor = "PT30M", order = Ordered.HIGHEST_PRECEDENCE + 100)
public class SchedulerLockConfig {

    @Bean
    public LockProvider lockProvider(DataSource dataSource) {
        return new JdbcTemplateLockProvider(JdbcTemplateLockProvider.Configuration.builder()
                .withJdbcTemplate(new JdbcTemplate(dataSource))
                .usingDbTime()
                .build());
    }
}
