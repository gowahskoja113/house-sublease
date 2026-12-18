package com.sep490.slms2026.service.impl.maintenance;

import com.sep490.slms2026.entity.MaintenanceRequest;
import com.sep490.slms2026.entity.Notification;
import com.sep490.slms2026.enums.Role;
import com.sep490.slms2026.enums.UserStatus;
import com.sep490.slms2026.repository.NotificationRepository;
import com.sep490.slms2026.repository.UserRepository;
import com.sep490.slms2026.service.UserPushTokenService;
import com.sep490.slms2026.util.VndFormat;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Gửi thông báo liên quan phiếu bảo trì: ghi khay chuông ({@link Notification}) + push mobile.
 * Tách từ {@code MaintenanceServiceImpl} để service chỉ giữ luồng nghiệp vụ.
 */
@Component
@RequiredArgsConstructor
public class MaintenanceNotifier {

    private final UserRepository userRepository;
    private final NotificationRepository notificationRepository;
    private final UserPushTokenService userPushTokenService;

    public void notifyTenantOnComplete(MaintenanceRequest req) {
        StringBuilder body = new StringBuilder();
        body.append("Yêu cầu #").append(req.getId());
        if (req.getTitle() != null && !req.getTitle().isBlank()) {
            body.append(" \"").append(req.getTitle()).append('"');
        }
        body.append(" đã hoàn tất.");
        if (req.getRepairDescription() != null) {
            body.append(" Mô tả: ").append(req.getRepairDescription()).append('.');
        }
        if (req.getChargeInvoiceId() == null && req.getInvoiceAmount() != null) {
            body.append(" Chi phí tham khảo: ").append(VndFormat.format(req.getInvoiceAmount()))
                    .append("đ (chủ nhà chi trả).");
        }
        body.append(" Nếu chưa hài lòng, tạo yêu cầu mới trong app.");
        notifyTenant(req, "Bảo trì đã hoàn tất — " + req.getTitle(), body.toString(), "MAINTENANCE_COMPLETED");
    }

    public void notifyTenant(MaintenanceRequest req, String title, String body, String type) {
        if (req.getTenant() == null || req.getTenant().getUser() == null) {
            return;
        }
        saveAndPush(req.getTenant().getUser().getId(), title, body, type,
                "MaintenanceDetail", "requestId", req.getId());
    }

    public void notifyPropertyManager(MaintenanceRequest req, String title, String body, String type) {
        UUID managerId = req.getProperty() != null ? req.getProperty().getOperationManagerId() : null;
        if (managerId != null) {
            saveAndPush(managerId, title, body, type,
                    "MaintenanceTicketDetail", "ticketId", req.getId());
            return;
        }
        // Chưa gán operationManager → fan-out mọi manager ACTIVE (khớp routing WS)
        userRepository.findByRoleAndStatus(Role.ROLE_MANAGER, UserStatus.ACTIVE)
                .forEach(manager -> saveAndPush(manager.getId(), title, body, type,
                        "MaintenanceTicketDetail", "ticketId", req.getId()));
    }

    /** Admin: ghi khay chuông (web) + push nếu có token. */
    public void notifyAdmins(MaintenanceRequest req, String title, String body, String type) {
        userRepository.findByRoleAndStatus(Role.ROLE_ADMIN, UserStatus.ACTIVE)
                .forEach(admin -> saveAndPush(admin.getId(), title, body, type,
                        "MaintenanceFaultReview", "requestId", req.getId()));
    }

    private void saveAndPush(UUID userId, String title, String body, String type,
                             String screen, String idKey, Long requestId) {
        String paramsJson = "{\"" + idKey + "\":" + requestId + "}";
        notificationRepository.save(Notification.builder()
                .userId(userId)
                .title(title)
                .content(body)
                .type(type)
                .screen(screen)
                .paramsJson(paramsJson)
                .read(false)
                .build());
        Map<String, Object> data = new HashMap<>();
        data.put("type", type);
        data.put("screen", screen);
        data.put(idKey, requestId);
        data.put("params", Map.of(idKey, requestId));
        userPushTokenService.sendToUser(userId, title, body, data);
    }
}
