package com.sep490.slms2026.service;

import com.sep490.slms2026.entity.User;
import com.sep490.slms2026.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class NotificationPushServiceTest {

    private final UUID userId = UUID.randomUUID();
    private SseNotificationService sse;
    private SimpMessagingTemplate messaging;
    private NotificationPushService service;

    @BeforeEach
    void setUp() {
        sse = mock(SseNotificationService.class);
        messaging = mock(SimpMessagingTemplate.class);
        UserRepository userRepository = mock(UserRepository.class);
        User user = mock(User.class);
        when(user.getUsername()).thenReturn("tenant01");
        when(userRepository.findById(userId)).thenReturn(Optional.of(user));
        service = new NotificationPushService(sse, messaging, userRepository);
    }

    @AfterEach
    void clearSynchronization() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void outsideTransaction_sendsImmediatelyOnBothChannels() {
        service.pushNewNotification(userId, 42L);

        verify(sse).pushNotification(userId, 42L);
        verify(messaging).convertAndSendToUser("tenant01", "/queue/notifications", Map.of("id", 42L));
    }

    @Test
    void insideTransaction_waitsForCommit() {
        TransactionSynchronizationManager.initSynchronization();

        service.pushNewNotification(userId, 7L);
        verify(sse, never()).pushNotification(any(), anyLong());

        TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);

        verify(sse).pushNotification(userId, 7L);
        verify(messaging).convertAndSendToUser("tenant01", "/queue/notifications", Map.of("id", 7L));
    }

    @Test
    void rolledBackTransaction_sendsNothing() {
        TransactionSynchronizationManager.initSynchronization();

        service.pushNewNotification(userId, 7L);
        TransactionSynchronizationManager.getSynchronizations()
                .forEach(s -> s.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));

        verify(sse, never()).pushNotification(any(), anyLong());
        verify(messaging, never()).convertAndSendToUser(anyString(), anyString(), any());
    }

    @Test
    void sseFailureDoesNotBlockWebSocket() {
        doThrow(new IllegalStateException("emitter closed")).when(sse).pushNotification(userId, 9L);

        service.pushNewNotification(userId, 9L);

        verify(messaging).convertAndSendToUser("tenant01", "/queue/notifications", Map.of("id", 9L));
    }
}
