package com.sep490.slms2026.service;

import com.sep490.slms2026.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Map;
import java.util.UUID;

/**
 * Điểm duy nhất đẩy realtime cho thông báo mới (trung tâm thông báo).
 *
 * <p>Gửi cùng payload {@code {"id": <notificationId>}} qua hai kênh:</p>
 * <ul>
 *   <li>WebSocket/STOMP: {@value #WS_DESTINATION} (client subscribe {@code /user/queue/notifications}).
 *       Đây là kênh chính, dùng chung kết nối {@code /ws} với sự kiện billing/maintenance.</li>
 *   <li>SSE {@code GET /api/v1/notifications/stream}: giữ để frontend hiện tại không bị ảnh hưởng.
 *       Sẽ bỏ khi frontend đã chuyển hết sang WebSocket.</li>
 * </ul>
 *
 * <p>Chỉ đẩy sau khi transaction lưu thông báo đã commit. Đẩy sớm hơn thì client có thể gọi API lấy
 * thông báo theo id trước khi dữ liệu có trong DB, hoặc nhận thông báo "ma" nếu transaction rollback.</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class NotificationPushService {

    public static final String WS_DESTINATION = "/queue/notifications";

    private final SseNotificationService sseNotificationService;
    private final SimpMessagingTemplate messagingTemplate;
    private final UserRepository userRepository;

    public void pushNewNotification(UUID userId, Long notificationId) {
        if (userId == null || notificationId == null) {
            return;
        }
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    send(userId, notificationId);
                }
            });
        } else {
            send(userId, notificationId);
        }
    }

    private void send(UUID userId, Long notificationId) {
        try {
            sseNotificationService.pushNotification(userId, notificationId);
        } catch (RuntimeException e) {
            log.warn("Không đẩy được thông báo {} qua SSE cho user {}: {}", notificationId, userId, e.getMessage());
        }
        try {
            userRepository.findById(userId)
                    .map(user -> user.getUsername())
                    .filter(username -> !username.isBlank())
                    .ifPresent(username -> messagingTemplate.convertAndSendToUser(
                            username, WS_DESTINATION, Map.of("id", notificationId)));
        } catch (RuntimeException e) {
            log.warn("Không đẩy được thông báo {} qua WebSocket cho user {}: {}", notificationId, userId, e.getMessage());
        }
    }
}
