package com.easysubway.notification.application.port.in;

import com.easysubway.notification.domain.PushNotificationDispatchResult;
import java.util.List;

public interface PushNotificationDispatchUseCase {

	PushNotificationDispatchResult dispatch(DispatchPushNotificationCommand command);

	default List<PushNotificationDispatchResult> dispatchBatch(List<DispatchPushNotificationCommand> commands) {
		if (commands == null || commands.isEmpty()) {
			return List.of();
		}
		return commands.stream().map(this::dispatch).toList();
	}
}
