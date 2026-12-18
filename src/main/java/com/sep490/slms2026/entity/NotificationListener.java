package com.sep490.slms2026.entity;

import com.sep490.slms2026.config.ApplicationContextProvider;
import com.sep490.slms2026.service.NotificationPushService;
import jakarta.persistence.PostPersist;

public class NotificationListener {

    /** Báo realtime cho người nhận; việc gửi thật diễn ra sau khi transaction commit. */
    @PostPersist
    public void afterPersist(Notification notification) {
        if (notification != null && !notification.isRead() && notification.getUserId() != null) {
            NotificationPushService pushService = ApplicationContextProvider.getBean(NotificationPushService.class);
            if (pushService != null) {
                pushService.pushNewNotification(notification.getUserId(), notification.getId());
            }
        }
    }
}
