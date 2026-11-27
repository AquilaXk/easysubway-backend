package com.easysubway.devseed;

import com.easysubway.admin.operations.application.port.out.AdminIncidentRepository;
import com.easysubway.admin.operations.domain.AdminIncident;
import com.easysubway.admin.operations.domain.AdminIncidentStatus;
import com.easysubway.admin.operations.domain.AdminIncidentTransition;
import com.easysubway.collection.application.port.out.LoadDataCollectionRunPort;
import com.easysubway.collection.application.port.out.SaveDataCollectionRunPort;
import com.easysubway.collection.domain.DataCollectionRun;
import com.easysubway.collection.domain.DataCollectionRunStep;
import com.easysubway.collection.domain.DataCollectionSource;
import com.easysubway.collection.domain.DataCollectionStatus;
import com.easysubway.collection.domain.DataCollectionStepStatus;
import com.easysubway.notification.application.port.out.SavePushNotificationOutboxPort;
import com.easysubway.notification.application.port.out.SummarizePushNotificationOutboxPort;
import com.easysubway.notification.domain.DevicePlatform;
import com.easysubway.notification.domain.PushNotification;
import com.easysubway.notification.domain.PushNotificationStatus;
import com.easysubway.notification.domain.PushNotificationType;
import com.easysubway.profile.domain.MobilityType;
import com.easysubway.route.application.port.out.SaveRouteFeedbackPort;
import com.easysubway.route.application.port.out.SaveRouteSearchPort;
import com.easysubway.route.application.port.out.SummarizeRouteFeedbackPort;
import com.easysubway.route.domain.ConstraintMode;
import com.easysubway.route.domain.EtaSource;
import com.easysubway.route.domain.RouteEtaOffsetBucket;
import com.easysubway.route.domain.RouteFeedback;
import com.easysubway.route.domain.RouteFeedbackRating;
import com.easysubway.route.domain.RouteSearchResult;
import com.easysubway.route.domain.RouteSearchStatus;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

@Component
@Order(2)
@Profile("!prod & !staging & !release & !prod-like")
@ConditionalOnProperty(name = "easysubway.dev-seed.enabled", havingValue = "true")
public class DevOpsPortalFixtureSeeder implements ApplicationRunner {

	private final Clock clock;
	private final AdminIncidentRepository incidentRepository;
	private final LoadDataCollectionRunPort loadDataCollectionRunPort;
	private final SaveDataCollectionRunPort saveDataCollectionRunPort;
	private final SummarizeRouteFeedbackPort summarizeRouteFeedbackPort;
	private final SaveRouteSearchPort saveRouteSearchPort;
	private final SaveRouteFeedbackPort saveRouteFeedbackPort;
	private final SummarizePushNotificationOutboxPort summarizePushNotificationOutboxPort;
	private final SavePushNotificationOutboxPort savePushNotificationOutboxPort;

	@Autowired
	public DevOpsPortalFixtureSeeder(
		AdminIncidentRepository incidentRepository,
		LoadDataCollectionRunPort loadDataCollectionRunPort,
		SaveDataCollectionRunPort saveDataCollectionRunPort,
		SummarizeRouteFeedbackPort summarizeRouteFeedbackPort,
		SaveRouteSearchPort saveRouteSearchPort,
		SaveRouteFeedbackPort saveRouteFeedbackPort,
		SummarizePushNotificationOutboxPort summarizePushNotificationOutboxPort,
		SavePushNotificationOutboxPort savePushNotificationOutboxPort
	) {
		this(
			Clock.systemUTC(),
			incidentRepository,
			loadDataCollectionRunPort,
			saveDataCollectionRunPort,
			summarizeRouteFeedbackPort,
			saveRouteSearchPort,
			saveRouteFeedbackPort,
			summarizePushNotificationOutboxPort,
			savePushNotificationOutboxPort
		);
	}

	DevOpsPortalFixtureSeeder(
		Clock clock,
		AdminIncidentRepository incidentRepository,
		LoadDataCollectionRunPort loadDataCollectionRunPort,
		SaveDataCollectionRunPort saveDataCollectionRunPort,
		SummarizeRouteFeedbackPort summarizeRouteFeedbackPort,
		SaveRouteSearchPort saveRouteSearchPort,
		SaveRouteFeedbackPort saveRouteFeedbackPort,
		SummarizePushNotificationOutboxPort summarizePushNotificationOutboxPort,
		SavePushNotificationOutboxPort savePushNotificationOutboxPort
	) {
		this.clock = clock;
		this.incidentRepository = incidentRepository;
		this.loadDataCollectionRunPort = loadDataCollectionRunPort;
		this.saveDataCollectionRunPort = saveDataCollectionRunPort;
		this.summarizeRouteFeedbackPort = summarizeRouteFeedbackPort;
		this.saveRouteSearchPort = saveRouteSearchPort;
		this.saveRouteFeedbackPort = saveRouteFeedbackPort;
		this.summarizePushNotificationOutboxPort = summarizePushNotificationOutboxPort;
		this.savePushNotificationOutboxPort = savePushNotificationOutboxPort;
	}

	@Override
	public void run(ApplicationArguments args) {
		LocalDateTime now = LocalDateTime.now(clock.withZone(ZoneOffset.UTC)).truncatedTo(ChronoUnit.MINUTES);
		seedIncidents(now);
		seedCollectionRuns(now);
		seedRouteFeedbacks(now);
		seedPushNotifications(now);
	}

	private void seedIncidents(LocalDateTime now) {
		if (!incidentRepository.findRecent(1).isEmpty()) {
			return;
		}
		LocalDateTime openStart = now.minusHours(3);
		AdminIncident active = new AdminIncident(
			"DEV-INC-001",
			"MAJOR",
			AdminIncidentStatus.IN_PROGRESS,
			"HEALTH",
			"사당역 환승 통로 엘리베이터 점검 및 우회 안내",
			"devadmin",
			openStart,
			null,
			null,
			"station-sadang",
			"seoul-4"
		);
		incidentRepository.save(active);
		incidentRepository.saveTransition(new AdminIncidentTransition(
			"DEV-INC-001", null, AdminIncidentStatus.RECEIVED, openStart, "devadmin", "현장 제보 접수"));
		incidentRepository.saveTransition(new AdminIncidentTransition(
			"DEV-INC-001", AdminIncidentStatus.RECEIVED, AdminIncidentStatus.IN_PROGRESS,
			now.minusHours(2), "devadmin", "운영기관 점검반 배정"));

		LocalDateTime resolvedStart = now.minusDays(1).minusHours(4);
		LocalDateTime resolvedEnd = now.minusDays(1).minusHours(1);
		AdminIncident resolved = new AdminIncident(
			"DEV-INC-002",
			"MINOR",
			AdminIncidentStatus.RESOLVED,
			"BATCH",
			"공공 원천 시간표 동기화 지연 복구 완료",
			"devadmin",
			resolvedStart,
			resolvedEnd,
			"원천 재수집 및 검증 통과",
			null,
			null
		);
		incidentRepository.save(resolved);
		incidentRepository.saveTransition(new AdminIncidentTransition(
			"DEV-INC-002", null, AdminIncidentStatus.RECEIVED, resolvedStart, "devadmin", "배치 지연 감지"));
		incidentRepository.saveTransition(new AdminIncidentTransition(
			"DEV-INC-002", AdminIncidentStatus.RECEIVED, AdminIncidentStatus.RESOLVED,
			resolvedEnd, "devadmin", "재수집 완료"));
	}

	private void seedCollectionRuns(LocalDateTime now) {
		if (!loadDataCollectionRunPort.loadRecentRuns(1).isEmpty()) {
			return;
		}
		saveDataCollectionRunPort.saveRun(new DataCollectionRun(
			"DEV-RUN-001",
			DataCollectionSource.TRANSIT_MASTER,
			DataCollectionStatus.COMPLETED,
			"devadmin",
			now.minusDays(1).minusMinutes(40),
			now.minusDays(1).minusMinutes(36),
			642,
			null,
			false,
			"정상 완료",
			List.of(
				new DataCollectionRunStep("FETCH", DataCollectionStepStatus.COMPLETED, "kric", "dev-kric.json", "sha256:dev1", 642, null),
				new DataCollectionRunStep("NORMALIZE", DataCollectionStepStatus.COMPLETED, "master", "normalized", "sha256:dev2", 642, null),
				new DataCollectionRunStep("PUBLISH", DataCollectionStepStatus.COMPLETED, "sqlite", "datapack-dev", "sha256:dev3", 642, null)
			)
		));
		saveDataCollectionRunPort.saveRun(new DataCollectionRun(
			"DEV-RUN-002",
			DataCollectionSource.TRANSIT_MASTER,
			DataCollectionStatus.FAILED,
			"scheduler",
			now.minusHours(5),
			now.minusHours(5).plusMinutes(1),
			0,
			"공공 원천 API 일시 응답 지연(dev seed)",
			true,
			"원천 상태 확인 후 재시도 필요",
			List.of(
				new DataCollectionRunStep("FETCH", DataCollectionStepStatus.FAILED, "kric", null, null, 0, "HTTP 504 timeout")
			)
		));
	}

	private void seedRouteFeedbacks(LocalDateTime now) {
		if (summarizeRouteFeedbackPort.summarizeRouteFeedbacks().totalCount() > 0) {
			return;
		}
		saveRouteSearchPort.saveRouteSearch(new RouteSearchResult(
			"dev-search-001",
			"station-sangnoksu",
			"상록수",
			"station-sadang",
			"사당",
			MobilityType.WHEELCHAIR,
			RouteSearchStatus.FOUND,
			"seoul-4",
			"4호선",
			24,
			List.of(),
			List.of(),
			List.of(),
			now.minusHours(6)
		));
		saveRouteSearchPort.saveRouteSearch(new RouteSearchResult(
			"dev-search-002",
			"station-sadang",
			"사당",
			"station-sangnoksu",
			"상록수",
			MobilityType.STROLLER,
			RouteSearchStatus.FOUND,
			"seoul-4",
			"4호선",
			24,
			List.of(),
			List.of(),
			List.of(),
			now.minusHours(3)
		));
		saveRouteFeedbackPort.saveRouteFeedback(new RouteFeedback(
			"dev-fb-001", "dev-search-001", "dev-user-1", RouteFeedbackRating.HELPFUL,
			"승강기 동선 안내가 정확했습니다.", "it-1", MobilityType.WHEELCHAIR,
			ConstraintMode.STRICT_STEP_FREE, EtaSource.REALTIME, RouteEtaOffsetBucket.ON_TIME,
			true, now.minusHours(5)
		));
		saveRouteFeedbackPort.saveRouteFeedback(new RouteFeedback(
			"dev-fb-002", "dev-search-002", "dev-user-2", RouteFeedbackRating.HELPFUL,
			"유모차 환승이 수월했습니다.", "it-2", MobilityType.STROLLER,
			ConstraintMode.PREFER_STEP_FREE, EtaSource.PLANNED, RouteEtaOffsetBucket.EARLY_1_TO_3_MINUTES,
			true, now.minusHours(2)
		));
		saveRouteFeedbackPort.saveRouteFeedback(new RouteFeedback(
			"dev-fb-003", "dev-search-001", "dev-user-3", RouteFeedbackRating.BLOCKED_BY_REAL_WORLD,
			"출구 승강기 임시 점검으로 우회했습니다.", "it-3", MobilityType.WHEELCHAIR,
			ConstraintMode.STRICT_STEP_FREE, EtaSource.REALTIME, RouteEtaOffsetBucket.LATE_1_TO_3_MINUTES,
			true, now.minusMinutes(45)
		));
	}

	private void seedPushNotifications(LocalDateTime now) {
		if (summarizePushNotificationOutboxPort.summarizePushNotificationOutbox().totalCount() > 0) {
			return;
		}
		savePushNotificationOutboxPort.savePushNotification(new PushNotification(
			"dev-push-001",
			"dev-user-1",
			DevicePlatform.ANDROID,
			"dev-token-android-001",
			PushNotificationType.FAVORITE_STATION_FACILITY,
			"사당역 승강기 점검 안내",
			"4호선 환승 통로 승강기 점검이 시작됐습니다.",
			PushNotificationStatus.SENT,
			now.minusHours(3)
		));
		savePushNotificationOutboxPort.savePushNotification(new PushNotification(
			"dev-push-002",
			"dev-user-2",
			DevicePlatform.IOS,
			"dev-token-ios-002",
			PushNotificationType.REPORT_STATUS,
			"제보 검토 완료",
			"접수하신 시설 제보가 반영됐습니다.",
			PushNotificationStatus.SENT,
			now.minusHours(2)
		));
		savePushNotificationOutboxPort.savePushNotification(new PushNotification(
			"dev-push-003",
			"dev-user-3",
			DevicePlatform.ANDROID,
			"dev-token-android-003",
			PushNotificationType.FAVORITE_ROUTE_FACILITY,
			"관심 경로 시설 상태 변경",
			"경로 내 환승 시설 점검 상태를 확인하세요.",
			PushNotificationStatus.PENDING,
			now.minusMinutes(20)
		));
	}
}
