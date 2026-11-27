package com.easysubway.devseed;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.easysubway.admin.operations.application.port.out.AdminIncidentRepository;
import com.easysubway.admin.operations.domain.AdminIncident;
import com.easysubway.admin.operations.domain.AdminIncidentStatus;
import com.easysubway.collection.application.port.out.LoadDataCollectionRunPort;
import com.easysubway.collection.application.port.out.SaveDataCollectionRunPort;
import com.easysubway.collection.domain.DataCollectionRun;
import com.easysubway.collection.domain.DataCollectionSource;
import com.easysubway.collection.domain.DataCollectionStatus;
import com.easysubway.notification.application.port.out.SavePushNotificationOutboxPort;
import com.easysubway.notification.application.port.out.SummarizePushNotificationOutboxPort;
import com.easysubway.notification.domain.PushNotificationDashboardSummary;
import com.easysubway.route.application.port.out.SaveRouteFeedbackPort;
import com.easysubway.route.application.port.out.SaveRouteSearchPort;
import com.easysubway.route.application.port.out.SummarizeRouteFeedbackPort;
import com.easysubway.route.domain.RouteFeedbackDashboardSummary;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class DevOpsPortalFixtureSeederTest {

	private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-11-27T05:00:00Z"), ZoneOffset.UTC);

	@Test
	void 비어_있을_때_인시던트_배치_피드백_알림_시드를_저장한다() {
		AdminIncidentRepository incidentRepository = mock(AdminIncidentRepository.class);
		LoadDataCollectionRunPort loadRuns = mock(LoadDataCollectionRunPort.class);
		SaveDataCollectionRunPort saveRuns = mock(SaveDataCollectionRunPort.class);
		SummarizeRouteFeedbackPort summarizeFeedback = mock(SummarizeRouteFeedbackPort.class);
		SaveRouteSearchPort saveSearch = mock(SaveRouteSearchPort.class);
		SaveRouteFeedbackPort saveFeedback = mock(SaveRouteFeedbackPort.class);
		SummarizePushNotificationOutboxPort summarizePush = mock(SummarizePushNotificationOutboxPort.class);
		SavePushNotificationOutboxPort savePush = mock(SavePushNotificationOutboxPort.class);

		when(incidentRepository.findRecent(1)).thenReturn(List.of());
		when(loadRuns.loadRecentRuns(1)).thenReturn(List.of());
		when(summarizeFeedback.summarizeRouteFeedbacks()).thenReturn(
			new RouteFeedbackDashboardSummary(0, 0, 0, 0, List.of()));
		when(summarizePush.summarizePushNotificationOutbox()).thenReturn(
			new PushNotificationDashboardSummary(0, 0, 0, 0));

		DevOpsPortalFixtureSeeder seeder = new DevOpsPortalFixtureSeeder(
			FIXED_CLOCK, incidentRepository, loadRuns, saveRuns,
			summarizeFeedback, saveSearch, saveFeedback, summarizePush, savePush);

		seeder.run(new DefaultApplicationArguments());

		verify(incidentRepository, times(2)).save(any());
		verify(incidentRepository, times(4)).saveTransition(any());
		verify(saveRuns, times(2)).saveRun(any());
		verify(saveSearch, times(2)).saveRouteSearch(any());
		verify(saveFeedback, times(3)).saveRouteFeedback(any());
		verify(savePush, times(3)).savePushNotification(any());
	}

	@Test
	void 이미_데이터가_있으면_중복_시드를_건너뛴다() {
		AdminIncidentRepository incidentRepository = mock(AdminIncidentRepository.class);
		LoadDataCollectionRunPort loadRuns = mock(LoadDataCollectionRunPort.class);
		SaveDataCollectionRunPort saveRuns = mock(SaveDataCollectionRunPort.class);
		SummarizeRouteFeedbackPort summarizeFeedback = mock(SummarizeRouteFeedbackPort.class);
		SaveRouteSearchPort saveSearch = mock(SaveRouteSearchPort.class);
		SaveRouteFeedbackPort saveFeedback = mock(SaveRouteFeedbackPort.class);
		SummarizePushNotificationOutboxPort summarizePush = mock(SummarizePushNotificationOutboxPort.class);
		SavePushNotificationOutboxPort savePush = mock(SavePushNotificationOutboxPort.class);

		LocalDateTime t = LocalDateTime.of(2026, 11, 27, 12, 0);
		when(incidentRepository.findRecent(1)).thenReturn(List.of(
			new AdminIncident("INC-1", "MAJOR", AdminIncidentStatus.RECEIVED, "HEALTH", "existing", "admin", t, null, null, null, null)));
		when(loadRuns.loadRecentRuns(1)).thenReturn(List.of(
			new DataCollectionRun("RUN-1", DataCollectionSource.TRANSIT_MASTER, DataCollectionStatus.COMPLETED, "admin", t, t.plusMinutes(1), 1, null, false, "ok")));
		when(summarizeFeedback.summarizeRouteFeedbacks()).thenReturn(
			new RouteFeedbackDashboardSummary(1, 1, 0, 0, List.of()));
		when(summarizePush.summarizePushNotificationOutbox()).thenReturn(
			new PushNotificationDashboardSummary(1, 0, 1, 0));

		DevOpsPortalFixtureSeeder seeder = new DevOpsPortalFixtureSeeder(
			FIXED_CLOCK, incidentRepository, loadRuns, saveRuns,
			summarizeFeedback, saveSearch, saveFeedback, summarizePush, savePush);

		seeder.run(new DefaultApplicationArguments());

		verify(incidentRepository, never()).save(any());
		verify(saveRuns, never()).saveRun(any());
		verify(saveSearch, never()).saveRouteSearch(any());
		verify(saveFeedback, never()).saveRouteFeedback(any());
		verify(savePush, never()).savePushNotification(any());
	}

	@Test
	void 운영_프로필과_기본_조건에서는_등록되지_않는다() {
		ApplicationContextRunner runner = new ApplicationContextRunner()
			.withBean(AdminIncidentRepository.class, () -> mock(AdminIncidentRepository.class))
			.withBean(LoadDataCollectionRunPort.class, () -> mock(LoadDataCollectionRunPort.class))
			.withBean(SaveDataCollectionRunPort.class, () -> mock(SaveDataCollectionRunPort.class))
			.withBean(SummarizeRouteFeedbackPort.class, () -> mock(SummarizeRouteFeedbackPort.class))
			.withBean(SaveRouteSearchPort.class, () -> mock(SaveRouteSearchPort.class))
			.withBean(SaveRouteFeedbackPort.class, () -> mock(SaveRouteFeedbackPort.class))
			.withBean(SummarizePushNotificationOutboxPort.class, () -> mock(SummarizePushNotificationOutboxPort.class))
			.withBean(SavePushNotificationOutboxPort.class, () -> mock(SavePushNotificationOutboxPort.class))
			.withUserConfiguration(DevOpsPortalFixtureSeeder.class);

		runner.run(ctx -> assertThat(ctx).doesNotHaveBean(DevOpsPortalFixtureSeeder.class));
		runner.withPropertyValues("easysubway.dev-seed.enabled=true")
			.withSystemProperties("spring.profiles.active=prod")
			.run(ctx -> assertThat(ctx).doesNotHaveBean(DevOpsPortalFixtureSeeder.class));
		runner.withPropertyValues("easysubway.dev-seed.enabled=true")
			.run(ctx -> assertThat(ctx).hasSingleBean(DevOpsPortalFixtureSeeder.class));
	}
}
