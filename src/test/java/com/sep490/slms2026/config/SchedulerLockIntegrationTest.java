package com.sep490.slms2026.config;

import com.sep490.slms2026.service.TenantOnboardingService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * Kiểm tra ShedLock chặn job chạy trùng giữa các instance. Cần PostgreSQL (DB_URL), giống contextLoads.
 */
@SpringBootTest
class SchedulerLockIntegrationTest {

    private static final String LOCK = "contract-promote-drafts";

    @Autowired
    private ContractLifecycleCron cron;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @MockitoBean
    private TenantOnboardingService tenantOnboardingService;

    /**
     * Nhả khoá bằng cách cho hết hạn, không xoá dòng: ShedLock nhớ dòng khoá đã tồn tại và chỉ
     * UPDATE nó, giống trên production. Giờ lưu theo UTC vì cấu hình usingDbTime().
     */
    @AfterEach
    void releaseLock() {
        jdbcTemplate.update("UPDATE shedlock SET lock_until = timezone('utc', now()) - interval '1 minute' WHERE name = ?", LOCK);
    }

    @Test
    void cronBeanIsProxiedSoLockAdviceApplies() {
        assertThat(AopUtils.isAopProxy(cron)).isTrue();
    }

    @Test
    void skipsJobWhileAnotherInstanceHoldsTheLock() {
        jdbcTemplate.update("""
                INSERT INTO shedlock (name, lock_until, locked_at, locked_by)
                VALUES (?, timezone('utc', now()) + interval '10 minutes', timezone('utc', now()), 'other-instance')
                ON CONFLICT (name) DO UPDATE
                SET lock_until = EXCLUDED.lock_until, locked_by = EXCLUDED.locked_by
                """, LOCK);

        cron.promoteDraftsDueForOnboard();

        verify(tenantOnboardingService, never()).promoteDraftsDueForOnboard();
    }

    @Test
    void runsJobAndRecordsLockWhenFree() {
        cron.promoteDraftsDueForOnboard();

        verify(tenantOnboardingService, times(1)).promoteDraftsDueForOnboard();
        String lockedBy = jdbcTemplate.queryForObject(
                "SELECT locked_by FROM shedlock WHERE name = ?", String.class, LOCK);
        assertThat(lockedBy).isNotBlank().isNotEqualTo("other-instance");

        // lockAtLeastFor = PT1M: gọi lại ngay (giả lập instance thứ hai) thì bị bỏ qua
        cron.promoteDraftsDueForOnboard();
        verify(tenantOnboardingService, times(1)).promoteDraftsDueForOnboard();
    }
}
