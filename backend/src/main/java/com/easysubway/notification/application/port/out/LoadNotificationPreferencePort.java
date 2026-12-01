package com.easysubway.notification.application.port.out;

import com.easysubway.notification.domain.NotificationSettings;
import com.easysubway.notification.domain.RegisteredDevice;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public interface LoadNotificationPreferencePort {

	Optional<NotificationSettings> loadNotificationSettings(String userId);

	List<RegisteredDevice> loadDevices(String userId);

	default Map<String, NotificationSettings> loadNotificationSettingsByUserIds(Collection<String> userIds) {
		if (userIds == null || userIds.isEmpty()) {
			return Map.of();
		}
		Map<String, NotificationSettings> settingsByUserId = new LinkedHashMap<>();
		for (String userId : userIds) {
			if (userId != null && !settingsByUserId.containsKey(userId)) {
				loadNotificationSettings(userId).ifPresent(settings -> settingsByUserId.put(userId, settings));
			}
		}
		return settingsByUserId;
	}

	default Map<String, List<RegisteredDevice>> loadDevicesByUserIds(Collection<String> userIds) {
		if (userIds == null || userIds.isEmpty()) {
			return Map.of();
		}
		Map<String, List<RegisteredDevice>> devicesByUserId = new LinkedHashMap<>();
		for (String userId : userIds) {
			if (userId != null && !devicesByUserId.containsKey(userId)) {
				devicesByUserId.put(userId, loadDevices(userId));
			}
		}
		return devicesByUserId;
	}
}
