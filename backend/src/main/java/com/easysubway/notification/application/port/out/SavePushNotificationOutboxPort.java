package com.easysubway.notification.application.port.out;

import com.easysubway.notification.domain.PushNotification;
import com.easysubway.notification.domain.PushNotificationStatus;
import java.util.ArrayList;
import java.util.List;

public interface SavePushNotificationOutboxPort {

	PushNotification savePushNotification(PushNotification notification);

	default PushNotification savePendingPushNotificationIfAbsent(PushNotification notification) {
		return savePushNotification(notification);
	}

	default List<PushNotification> savePendingPushNotificationsIfAbsent(List<PushNotification> notifications) {
		if (notifications == null || notifications.isEmpty()) {
			return List.of();
		}
		List<PushNotification> saved = new ArrayList<>(notifications.size());
		for (PushNotification notification : notifications) {
			saved.add(savePendingPushNotificationIfAbsent(notification));
		}
		return saved;
	}

	default int resetFailedPushNotificationsToPending(List<PushNotification> failedNotifications) {
		if (failedNotifications == null || failedNotifications.isEmpty()) {
			return 0;
		}
		int updated = 0;
		for (PushNotification notification : failedNotifications) {
			if (notification != null && notification.status() == PushNotificationStatus.FAILED) {
				savePushNotification(notification.withStatus(PushNotificationStatus.PENDING));
				updated++;
			}
		}
		return updated;
	}

	boolean claimPendingPushNotification(PushNotification notification);
}
