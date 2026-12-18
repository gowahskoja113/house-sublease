package com.sep490.slms2026.service.impl.maintenance;

import com.sep490.slms2026.service.MaintenanceService;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Các job định kỳ của module bảo trì (tách khỏi {@code MaintenanceServiceImpl}). */
@Component
@RequiredArgsConstructor
public class MaintenanceCron {

    private final MaintenanceService maintenanceService;

    /** 9h sáng: xử lý các phiếu tự sửa quá hạn. */
    @Scheduled(cron = "0 0 9 * * *", zone = "Asia/Ho_Chi_Minh")
    @SchedulerLock(name = "maintenance-overdue-self-repairs", lockAtLeastFor = "PT1M")
    public void processOverdueSelfRepairsTask() {
        maintenanceService.processOverdueSelfRepairs();
    }

    /** Mỗi 10 phút: tự huỷ lịch hẹn khảo sát mà khách không có mặt. */
    @Scheduled(cron = "0 */10 * * * *", zone = "Asia/Ho_Chi_Minh")
    @SchedulerLock(name = "maintenance-cancel-no-show-visits", lockAtLeastFor = "PT1M", lockAtMostFor = "PT9M")
    public void autoCancelNoShowVisitsTask() {
        maintenanceService.autoCancelNoShowVisits();
    }
}
