package com.easysubway.notification.application.service;

import com.easysubway.notification.application.port.in.DispatchPushNotificationCommand;
import com.easysubway.notification.application.port.in.PushNotificationDispatchUseCase;
import com.easysubway.notification.application.port.out.LoadNotificationPreferencePort;
import com.easysubway.notification.application.port.out.SavePushNotificationOutboxPort;
import com.easysubway.notification.domain.NotificationSettings;
import com.easysubway.notification.domain.PushNotification;
import com.easysubway.notification.domain.PushNotificationDispatchResult;
import com.easysubway.notification.domain.PushNotificationStatus;
import com.easysubway.notification.domain.PushNotificationType;
import com.easysubway.notification.domain.RegisteredDevice;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

@Service
public class PushNotificationDispatchService implements PushNotificationDispatchUseCase {

	private final LoadNotificationPreferencePort loadNotificationPreferencePort;
	private final SavePushNotificationOutboxPort savePushNotificationOutboxPort;
	private final Clock clock;

	@Autowired
	public PushNotificationDispatchService(
		LoadNotificationPreferencePort loadNotificationPreferencePort,
		SavePushNotificationOutboxPort savePushNotificationOutboxPort
	) {
		this(loadNotificationPreferencePort, savePushNotificationOutboxPort, Clock.systemUTC());
	}

	public PushNotificationDispatchService(
		LoadNotificationPreferencePort loadNotificationPreferencePort,
		SavePushNotificationOutboxPort savePushNotificationOutboxPort,
		Clock clock
	) {
		this.loadNotificationPreferencePort = loadNotificationPreferencePort;
		this.savePushNotificationOutboxPort = savePushNotificationOutboxPort;
		this.clock = clock;
	}

	@Override
	public PushNotificationDispatchResult dispatch(DispatchPushNotificationCommand command) {
		NotificationSettings settings = loadNotificationPreferencePort.loadNotificationSettings(command.userId())
			.orElseGet(() -> defaultSettings(command.userId()));
		if (!isEnabled(settings, command.type())) {
			return emptyResult(command);
		}

		List<PushNotification> pending = new ArrayList<>();
		LocalDateTime now = LocalDateTime.now(clock);
		for (var device : loadNotificationPreferencePort.loadDevices(command.userId())) {
			pending.add(new PushNotification(
				notificationId(command, device),
				command.userId(),
				device.platform(),
				device.deviceToken(),
				command.type(),
				command.title(),
				command.body(),
				PushNotificationStatus.PENDING,
				now
			));
		}
		List<PushNotification> savedNotifications = savePushNotificationOutboxPort.savePendingPushNotificationsIfAbsent(pending);

		return new PushNotificationDispatchResult(
			command.userId(),
			command.type(),
			savedNotifications.size(),
			savedNotifications
		);
	}

	@Override
	public List<PushNotificationDispatchResult> dispatchBatch(List<DispatchPushNotificationCommand> commands) {
		if (commands == null || commands.isEmpty()) {
			return List.of();
		}
		if (commands.size() == 1) {
			return List.of(dispatch(commands.getFirst()));
		}
		Set<String> userIds = new LinkedHashSet<>(commands.size());
		for (DispatchPushNotificationCommand command : commands) {
			userIds.add(command.userId());
		}
		Map<String, NotificationSettings> settingsByUserId =
			loadNotificationPreferencePort.loadNotificationSettingsByUserIds(userIds);
		boolean[] enabledFlags = new boolean[commands.size()];
		Set<String> enabledUserIds = new LinkedHashSet<>();
		for (int index = 0; index < commands.size(); index++) {
			DispatchPushNotificationCommand command = commands.get(index);
			NotificationSettings settings = settingsByUserId.get(command.userId());
			if (settings == null) {
				settings = defaultSettings(command.userId());
			}
			boolean enabled = isEnabled(settings, command.type());
			enabledFlags[index] = enabled;
			if (enabled) {
				enabledUserIds.add(command.userId());
			}
		}
		if (enabledUserIds.isEmpty()) {
			return commands.stream().map(this::emptyResult).toList();
		}
		Map<String, List<RegisteredDevice>> devicesByUserId =
			loadNotificationPreferencePort.loadDevicesByUserIds(enabledUserIds);
		List<PushNotification> pendingNotifications = new ArrayList<>();
		int[] countsPerCommand = new int[commands.size()];
		LocalDateTime now = LocalDateTime.now(clock);
		for (int index = 0; index < commands.size(); index++) {
			if (!enabledFlags[index]) {
				continue;
			}
			DispatchPushNotificationCommand command = commands.get(index);
			List<RegisteredDevice> devices = devicesByUserId.getOrDefault(command.userId(), List.of());
			countsPerCommand[index] = devices.size();
			for (RegisteredDevice device : devices) {
				pendingNotifications.add(new PushNotification(
					notificationId(command, device),
					command.userId(),
					device.platform(),
					device.deviceToken(),
					command.type(),
					command.title(),
					command.body(),
					PushNotificationStatus.PENDING,
					now
				));
			}
		}
		List<PushNotification> savedAll =
			savePushNotificationOutboxPort.savePendingPushNotificationsIfAbsent(pendingNotifications);
		List<PushNotificationDispatchResult> results = new ArrayList<>(commands.size());
		int offset = 0;
		for (int index = 0; index < commands.size(); index++) {
			DispatchPushNotificationCommand command = commands.get(index);
			int count = countsPerCommand[index];
			if (count == 0) {
				results.add(emptyResult(command));
				continue;
			}
			List<PushNotification> slice = List.copyOf(savedAll.subList(offset, offset + count));
			offset += count;
			results.add(new PushNotificationDispatchResult(command.userId(), command.type(), slice.size(), slice));
		}
		return results;
	}

	private String notificationId(DispatchPushNotificationCommand command, RegisteredDevice device) {
		if (command.idempotencyKey() == null) {
			return "push-" + UUID.randomUUID();
		}
		String key = "%s|%s|%s".formatted(command.idempotencyKey(), device.platform(), device.deviceToken());
		return "push-" + UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8));
	}

	private PushNotificationDispatchResult emptyResult(DispatchPushNotificationCommand command) {
		return new PushNotificationDispatchResult(command.userId(), command.type(), 0, List.of());
	}

	private NotificationSettings defaultSettings(String userId) {
		// 사용자가 설정을 열기 전에도 핵심 이동 안전 알림은 받을 수 있게 기존 기본값과 동일하게 맞춘다.
		return new NotificationSettings(
			userId,
			true,
			true,
			true,
			false,
			LocalDateTime.now(clock)
		);
	}

	private boolean isEnabled(NotificationSettings settings, PushNotificationType type) {
		return switch (type) {
			case FAVORITE_STATION_FACILITY -> settings.favoriteStationFacilityAlerts();
			case FAVORITE_ROUTE_FACILITY -> settings.favoriteRouteFacilityAlerts();
			case REPORT_STATUS -> settings.reportStatusAlerts();
			case DATA_QUALITY -> settings.dataQualityAlerts();
		};
	}
}
