package com.sep490.slms2026.service.impl.maintenance;

import com.sep490.slms2026.entity.MaintenanceRequest;
import com.sep490.slms2026.entity.Notification;
import com.sep490.slms2026.entity.Property;
import com.sep490.slms2026.entity.User;
import com.sep490.slms2026.enums.Role;
import com.sep490.slms2026.enums.UserStatus;
import com.sep490.slms2026.repository.NotificationRepository;
import com.sep490.slms2026.repository.UserRepository;
import com.sep490.slms2026.service.UserPushTokenService;
import com.sep490.slms2026.util.VndFormat;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class MaintenanceNotifierTest {

    @Mock UserRepository userRepository;
    @Mock NotificationRepository notificationRepository;
    @Mock UserPushTokenService userPushTokenService;
    @InjectMocks MaintenanceNotifier notifier;

    @Test
    void notifyPropertyManager_assignedManager_onlyThatManager() {
        UUID managerId = UUID.randomUUID();
        MaintenanceRequest req = MaintenanceRequest.builder()
                .id(7L)
                .property(Property.builder().operationManagerId(managerId).build())
                .build();

        notifier.notifyPropertyManager(req, "T", "B", "MAINTENANCE_X");

        ArgumentCaptor<Notification> saved = ArgumentCaptor.forClass(Notification.class);
        verify(notificationRepository).save(saved.capture());
        assertThat(saved.getValue().getUserId()).isEqualTo(managerId);
        assertThat(saved.getValue().getScreen()).isEqualTo("MaintenanceTicketDetail");
        assertThat(saved.getValue().getParamsJson()).isEqualTo("{\"ticketId\":7}");
        verify(userPushTokenService).sendToUser(eq(managerId), eq("T"), eq("B"), anyMap());
        verifyNoInteractions(userRepository);
    }

    @Test
    void notifyPropertyManager_noAssignedManager_fansOutToActiveManagers() {
        User m1 = new User();
        m1.setId(UUID.randomUUID());
        User m2 = new User();
        m2.setId(UUID.randomUUID());
        when(userRepository.findByRoleAndStatus(Role.ROLE_MANAGER, UserStatus.ACTIVE)).thenReturn(List.of(m1, m2));
        MaintenanceRequest req = MaintenanceRequest.builder().id(8L).build();

        notifier.notifyPropertyManager(req, "T", "B", "MAINTENANCE_X");

        verify(notificationRepository, times(2)).save(any(Notification.class));
        verify(userPushTokenService).sendToUser(eq(m1.getId()), any(), any(), anyMap());
        verify(userPushTokenService).sendToUser(eq(m2.getId()), any(), any(), anyMap());
    }

    @Test
    void notifyTenant_withoutTenant_doesNothing() {
        notifier.notifyTenant(MaintenanceRequest.builder().id(9L).build(), "T", "B", "X");

        verifyNoInteractions(notificationRepository, userPushTokenService);
    }

    @Test
    void vndFormat_usesDotGrouping() {
        assertThat(VndFormat.format(new BigDecimal("1234567.89"))).isEqualTo("1.234.567");
        assertThat(VndFormat.format(null)).isEqualTo("0");
    }
}
