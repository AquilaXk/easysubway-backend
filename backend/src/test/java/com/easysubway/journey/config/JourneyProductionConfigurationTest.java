package com.easysubway.journey.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.easysubway.journey.application.ActiveJourneySnapshotPort;
import com.easysubway.journey.application.JourneyApplicationDeadlineExecutor;
import com.easysubway.journey.application.JourneyApplicationService;
import com.easysubway.journey.application.JourneyProfileApplicationService;
import com.easysubway.journey.application.JourneyProfileDeadlineExecutor;
import com.easysubway.journey.application.JourneyProfileResourcePolicy;
import com.easysubway.journey.application.JourneyProfileSnapshotPort;
import com.easysubway.journey.application.JourneyRaptorPort;
import com.easysubway.journey.application.JourneyRealtimePort;
import com.easysubway.journey.application.JourneySessionIntegrityPort;
import com.easysubway.journey.application.JourneySessionService;
import com.easysubway.journey.application.JourneySessionStore;
import com.easysubway.journey.application.StationTimetableSearchService;
import com.easysubway.journey.activation.JourneyActivationService;
import com.easysubway.journey.adapter.in.web.JourneyActivationController;
import com.easysubway.journey.adapter.in.web.JourneyCandidateCanaryController;
import com.easysubway.journey.adapter.in.web.JourneyBenchmarkObservationController;
import com.easysubway.journey.adapter.in.web.JourneyReadinessController;
import com.easysubway.journey.bundle.ActiveRouteBundleSnapshot;
import com.easysubway.journey.bundle.RouteBundleAdmissionEvidence;
import com.easysubway.journey.bundle.RouteBundleActivationRegistry;
import com.easysubway.journey.bundle.RouteBundleActiveJourneySnapshotAdapter;
import com.easysubway.journey.bundle.RouteBundleIdentity;
import com.easysubway.journey.canary.JourneyCandidateCanaryService;
import com.easysubway.journey.readiness.JourneyReadinessProperties;
import com.easysubway.journey.readiness.JourneyReadinessService;
import com.easysubway.route.application.service.JourneyRaptorAdapter;
import com.easysubway.route.application.service.JourneyRealtimeAdapter;
import com.easysubway.route.application.service.RouteTimetableRaptorPlanner.ScanWorkspacePool;
import com.easysubway.route.application.service.JourneyTimetableRealtimeResolver;
import java.time.Clock;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.availability.ApplicationAvailability;
import org.springframework.boot.availability.AvailabilityChangeEvent;
import org.springframework.boot.availability.AvailabilityState;
import org.springframework.boot.availability.ReadinessState;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.WebMvcAutoConfiguration;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

@DisplayName("Journey 운영 composition")
class JourneyProductionConfigurationTest {
	@TempDir
	Path policyDirectory;

	private static final String CERTIFICATE_SHA256 = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA";
	private static final String SHA_A = "a".repeat(64);
	private static final String SHA_B = "b".repeat(64);
	private static final String SHA_C = "c".repeat(64);
	private static final String SHA_D = "d".repeat(64);
	private static final String DEPLOYMENT_REVISION = "e".repeat(40);
	private static final String READINESS_TOKEN = "readiness-token-with-at-least-32-characters";
	private static final String CONTROL_TOKEN = "control-token-with-at-least-32-characters";
	private static final String SESSION_PATH = "/api/v3/journeys/session";
	private static final String SEARCH_PATH = "/api/v3/journeys/search";
	private static final String CANDIDATE_READINESS_PATH = "/internal/v1/journey/readiness/candidate";
	private static final String ACTIVE_READINESS_PATH = "/internal/v1/journey/readiness/active";
	private static final String ACTIVATION_PATH = "/internal/v1/journey/activation";
	private static final String CANARY_PATH = "/internal/v1/journey/canary";
	private static final String BENCHMARK_OBSERVATION_PATH = "/internal/v1/journey/benchmark-observation";
	private static final Instant VERIFIED_AT = Instant.parse("2026-08-12T00:00:00Z");
	private static final Instant STAGED_AT = Instant.parse("2026-08-12T00:00:01Z");
	private static final Instant ACTIVATED_AT = Instant.parse("2026-08-12T00:00:02Z");
	private final WebApplicationContextRunner contextRunner = new WebApplicationContextRunner()
		.withConfiguration(AutoConfigurations.of(
			SecurityAutoConfiguration.class,
			WebMvcAutoConfiguration.class
		))
		.withUserConfiguration(
			JourneyProductionConfiguration.class,
			JourneyReadinessController.class,
			JourneyActivationController.class,
			JourneyCandidateCanaryController.class,
			JourneyBenchmarkObservationController.class,
			JourneyEndpointProbeController.class
		);

	@Test
	@DisplayName("운영 프로필은 required config와 exact one Journey 실행 graph를 조립한다")
	void productionProfileComposesOneJourneyExecutionGraph() {
		validProductionContext().run(context -> {
			assertThat(context).hasNotFailed();
			assertThat(context).hasSingleBean(JourneySessionService.class);
			assertThat(context).hasSingleBean(ActiveJourneySnapshotPort.class);
			assertThat(context.getBean(ActiveJourneySnapshotPort.class))
				.isInstanceOf(RouteBundleActiveJourneySnapshotAdapter.class);
			assertThat(context).hasSingleBean(JourneyRaptorPort.class);
			assertThat(context.getBean(JourneyRaptorPort.class)).isInstanceOf(JourneyRaptorAdapter.class);
			assertThat(context).hasSingleBean(JourneyRealtimePort.class);
			assertThat(context.getBean(JourneyRealtimePort.class)).isInstanceOf(JourneyRealtimeAdapter.class);
			assertThat(context).hasSingleBean(JourneyApplicationService.class);
			assertThat(context).hasSingleBean(JourneyProfileApplicationService.class);
			assertThat(context).hasSingleBean(JourneyProfileDeadlineExecutor.class);
			assertThat(context).hasSingleBean(JourneyProfileResourcePolicy.class);
			assertThat(context.getBean(JourneyProfileSnapshotPort.class))
				.isSameAs(context.getBean(ActiveJourneySnapshotPort.class));
			assertThat(context).hasSingleBean(StationTimetableSearchService.class);
			assertThat(context).hasSingleBean(ScanWorkspacePool.class);
			assertThat(context.getBeansOfType(ExecutorService.class)).hasSize(2)
				.containsKeys("journeyApplicationExecutor", "journeyMeasurementExecutor");
			assertThat(context).hasSingleBean(JourneyApplicationDeadlineExecutor.class);
			assertThat(context).hasSingleBean(JourneyReadinessProperties.class);
			assertThat(context).hasSingleBean(JourneyReadinessService.class);
			assertThat(context).hasSingleBean(JourneyReadinessController.class);
			assertThat(context).hasSingleBean(JourneyActivationService.class);
			assertThat(context).hasSingleBean(JourneyActivationController.class);
			assertThat(context).hasSingleBean(JourneyCandidateCanaryService.class);
			assertThat(context).hasSingleBean(JourneyCandidateCanaryController.class);
			assertThat(context).hasSingleBean(JourneyBenchmarkObservationController.class);
		});
	}

	@Test
	@DisplayName("optional deployment revision은 valid 값만 측정 identity로 보존한다")
	void optionalDeploymentRevisionCannotBlockProductionComposition() {
		validProductionContext()
			.withPropertyValues("easysubway.journey-v3.readiness.deployment-revision=" + DEPLOYMENT_REVISION)
			.run(context -> {
				assertThat(context).hasNotFailed();
				assertThat(context.getBean(JourneyReadinessProperties.class).deploymentRevision())
					.isEqualTo(DEPLOYMENT_REVISION);
				assertThat(context.getBean(ActiveJourneySnapshotPort.class))
					.isInstanceOf(RouteBundleActiveJourneySnapshotAdapter.class);
			});

		validProductionContext()
			.withPropertyValues("easysubway.journey-v3.readiness.deployment-revision=malformed")
			.run(context -> {
				assertThat(context).hasNotFailed();
				assertThat(context.getBean(JourneyReadinessProperties.class).deploymentRevision()).isNull();
				assertThat(context.getBean(ActiveJourneySnapshotPort.class))
					.isInstanceOf(RouteBundleActiveJourneySnapshotAdapter.class);
			});
	}

	@Test
	@DisplayName("internal benchmark observation은 readiness Bearer로 exact POST만 허용한다")
	void benchmarkObservationIngressRequiresReadinessBearer() {
		validProductionContext().run(context -> {
			assertThat(context).hasNotFailed();
			var mockMvc = MockMvcBuilders.webAppContextSetup(context)
				.apply(springSecurity())
				.build();

			mockMvc.perform(post(BENCHMARK_OBSERVATION_PATH)
					.contentType(org.springframework.http.MediaType.APPLICATION_JSON)
					.content("{}"))
				.andExpect(status().isUnauthorized())
				.andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"))
				.andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"));
			mockMvc.perform(get(BENCHMARK_OBSERVATION_PATH)
					.header(HttpHeaders.AUTHORIZATION, "Bearer " + CONTROL_TOKEN))
				.andExpect(status().isForbidden())
				.andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"));
			mockMvc.perform(post(BENCHMARK_OBSERVATION_PATH)
					.header(HttpHeaders.AUTHORIZATION, "Bearer " + READINESS_TOKEN)
					.contentType(org.springframework.http.MediaType.APPLICATION_JSON)
					.content("{}"))
				.andExpect(status().isForbidden())
				.andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"));
		});
	}

	@Test
	@DisplayName("internal activation은 control Bearer로 내부 직접 POST만 허용하고 readiness 토큰 및 프록시 경유 요청은 거부한다")
	void activationIngressRequiresBearerAndDeniesOtherMethods() {
		validProductionContext().run(context -> {
			assertThat(context).hasNotFailed();
			var registry = context.getBean(RouteBundleActivationRegistry.class);
			var identity = identity();
			var evidence = new RouteBundleAdmissionEvidence(
				SHA_A, "final", "promotion", "receipt", "activation-request-228");
			when(registry.candidateSnapshot()).thenReturn(new RouteBundleActivationRegistry.CandidateSnapshot(
				1, identity, evidence, VERIFIED_AT, STAGED_AT));
			var active = mock(ActiveRouteBundleSnapshot.class);
			when(active.generation()).thenReturn(1L);
			when(active.identity()).thenReturn(identity);
			when(active.admissionEvidence()).thenReturn(evidence);
			when(active.activatedAt()).thenReturn(ACTIVATED_AT);
			when(registry.activate(SHA_A, 0)).thenReturn(active);
			when(registry.activeSnapshot()).thenReturn(active);
			var mockMvc = MockMvcBuilders.webAppContextSetup(context)
				.apply(springSecurity())
				.build();

			mockMvc.perform(post(ACTIVATION_PATH)
					.contentType(org.springframework.http.MediaType.APPLICATION_JSON)
					.content(activationCommand()))
				.andExpect(status().isUnauthorized())
				.andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"))
				.andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
				.andExpect(content().string(""));
			mockMvc.perform(post(ACTIVATION_PATH)
					.header(HttpHeaders.AUTHORIZATION, "Bearer wrong-token")
					.contentType(org.springframework.http.MediaType.APPLICATION_JSON)
					.content(activationCommand()))
				.andExpect(status().isUnauthorized())
				.andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
				.andExpect(content().string(""));
			mockMvc.perform(post(ACTIVATION_PATH)
					.header(HttpHeaders.AUTHORIZATION, "Bearer " + READINESS_TOKEN)
					.contentType(org.springframework.http.MediaType.APPLICATION_JSON)
					.content(activationCommand()))
				.andExpect(status().isForbidden())
				.andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"));
			mockMvc.perform(post(ACTIVATION_PATH)
					.header(HttpHeaders.AUTHORIZATION, "Bearer " + CONTROL_TOKEN)
					.header("X-Forwarded-For", "198.51.100.10")
					.contentType(org.springframework.http.MediaType.APPLICATION_JSON)
					.content(activationCommand()))
				.andExpect(status().isForbidden())
				.andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"));
			mockMvc.perform(post(ACTIVATION_PATH)
					.header(HttpHeaders.AUTHORIZATION, "Bearer " + CONTROL_TOKEN)
					.with(request -> {
						request.setRemoteAddr("198.51.100.10");
						return request;
					})
					.contentType(org.springframework.http.MediaType.APPLICATION_JSON)
					.content(activationCommand()))
				.andExpect(status().isForbidden())
				.andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"));
			mockMvc.perform(get(ACTIVATION_PATH)
					.header(HttpHeaders.AUTHORIZATION, "Bearer " + CONTROL_TOKEN))
				.andExpect(status().isForbidden())
				.andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
				.andExpect(content().string(""));
			mockMvc.perform(post(ACTIVATION_PATH)
					.header(HttpHeaders.AUTHORIZATION, "Bearer " + CONTROL_TOKEN)
					.contentType(org.springframework.http.MediaType.APPLICATION_JSON)
					.content(activationCommand()))
				.andExpect(status().isOk())
				.andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
				.andExpect(jsonPath("$.artifactKind").value("journey-v3-active-readiness"))
				.andExpect(jsonPath("$.trafficGeneration").value(31));

			verify(registry).activate(SHA_A, 0);
		});
	}

	@Test
	@DisplayName("readiness active/candidate 경로의 인증·직접접근 경계와 canary/facilityAvailabilityPort 팩토리 분기를 검증한다")
	@SuppressWarnings("unchecked")
	void coversReadinessActiveAuthAndCanaryFacilityFallbackBranches() throws Exception {
		validProductionContext().run(context -> {
			assertThat(context).hasNotFailed();
			var mockMvc = MockMvcBuilders.webAppContextSetup(context)
				.apply(springSecurity())
				.build();

			mockMvc.perform(get(ACTIVE_READINESS_PATH))
				.andExpect(status().isUnauthorized())
				.andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"))
				.andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"));

			mockMvc.perform(get(CANDIDATE_READINESS_PATH)
					.header(HttpHeaders.AUTHORIZATION, "Bearer " + READINESS_TOKEN)
					.with(request -> {
						request.setRemoteAddr(null);
						return request;
					}))
				.andExpect(status().isForbidden());

			mockMvc.perform(get(CANDIDATE_READINESS_PATH)
					.header(HttpHeaders.AUTHORIZATION, "Bearer " + READINESS_TOKEN)
					.header("X-Real-IP", "198.51.100.1"))
				.andExpect(status().isForbidden());
		});

		var config = new JourneyProductionConfiguration();
		var registry = new RouteBundleActivationRegistry(Clock.fixed(VERIFIED_AT, ZoneOffset.UTC));
		var workspacePool = new ScanWorkspacePool(2);
		var statusStore = mock(com.easysubway.transit.application.port.out.FacilityOperationalStatusStore.class);
		var customPort = com.easysubway.journey.application.FacilityAvailabilityPort.unavailable();

		var nullRegistryProvider = mock(org.springframework.beans.factory.ObjectProvider.class);
		var nullStoreProvider = mock(org.springframework.beans.factory.ObjectProvider.class);
		var nullPortProvider = mock(org.springframework.beans.factory.ObjectProvider.class);
		var presentRegistryProvider = mock(org.springframework.beans.factory.ObjectProvider.class);
		when(presentRegistryProvider.getIfAvailable()).thenReturn(registry);
		var presentStoreProvider = mock(org.springframework.beans.factory.ObjectProvider.class);
		when(presentStoreProvider.getIfAvailable()).thenReturn(statusStore);
		var customPortProvider = mock(org.springframework.beans.factory.ObjectProvider.class);
		when(customPortProvider.getIfAvailable()).thenReturn(customPort);

		assertThat(config.facilityAvailabilityPort(nullRegistryProvider, presentStoreProvider).currentView().available())
			.isFalse();
		assertThat(config.facilityAvailabilityPort(presentRegistryProvider, nullStoreProvider).currentView().available())
			.isFalse();

		assertThat(config.journeyCandidateCanaryService(registry, workspacePool, nullStoreProvider, nullPortProvider, false))
			.isNotNull();
		assertThat(config.journeyCandidateCanaryService(registry, workspacePool, nullStoreProvider, customPortProvider, false))
			.isNotNull();
		assertThat(config.journeyCandidateCanaryService(registry, workspacePool, presentStoreProvider, customPortProvider, false))
			.isNotNull();
	}

	@Test
	@DisplayName("internal candidate canary는 control Bearer로 내부 직접 POST만 허용한다")
	void candidateCanaryIngressRequiresBearerAndDeniesOtherMethods() {
		validProductionContext().run(context -> {
			assertThat(context).hasNotFailed();
			var registry = context.getBean(RouteBundleActivationRegistry.class);
			var emptyRegistry = new RouteBundleActivationRegistry(Clock.fixed(VERIFIED_AT, ZoneOffset.UTC));
			when(registry.candidateExecutionSnapshot())
				.thenAnswer(ignored -> emptyRegistry.candidateExecutionSnapshot());
			var mockMvc = MockMvcBuilders.webAppContextSetup(context)
				.apply(springSecurity())
				.build();

			mockMvc.perform(post(CANARY_PATH)
					.contentType(org.springframework.http.MediaType.APPLICATION_JSON)
					.content(canaryCommand()))
				.andExpect(status().isUnauthorized())
				.andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"))
				.andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
				.andExpect(content().string(""));
			mockMvc.perform(post(CANARY_PATH)
					.header(HttpHeaders.AUTHORIZATION, "Bearer wrong-token")
					.contentType(org.springframework.http.MediaType.APPLICATION_JSON)
					.content(canaryCommand()))
				.andExpect(status().isUnauthorized())
				.andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
				.andExpect(content().string(""));
			mockMvc.perform(post(CANARY_PATH)
					.header(HttpHeaders.AUTHORIZATION, "Bearer " + READINESS_TOKEN)
					.contentType(org.springframework.http.MediaType.APPLICATION_JSON)
					.content(canaryCommand()))
				.andExpect(status().isForbidden())
				.andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"));
			mockMvc.perform(get(CANARY_PATH)
					.header(HttpHeaders.AUTHORIZATION, "Bearer " + CONTROL_TOKEN))
				.andExpect(status().isForbidden())
				.andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
				.andExpect(content().string(""));
			mockMvc.perform(post(CANARY_PATH)
					.header(HttpHeaders.AUTHORIZATION, "Bearer " + CONTROL_TOKEN)
					.contentType(org.springframework.http.MediaType.APPLICATION_JSON)
					.content(canaryCommand()))
				.andExpect(status().isServiceUnavailable())
				.andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
				.andExpect(jsonPath("$.artifactKind").value("journey-v3-candidate-canary-failure"))
				.andExpect(jsonPath("$.passed").value(false))
				.andExpect(jsonPath("$.reason").value("UNAVAILABLE"));

			verify(registry).candidateExecutionSnapshot();
		});
	}

	@Test
	@DisplayName("운영 프로필은 required execution dependency 누락·중복을 거부한다")
	void productionProfileRejectsMissingOrDuplicateExecutionDependencies() {
		validProductionProperties()
			.withUserConfiguration(MissingRegistryDependencyTestConfiguration.class)
			.run(context -> assertThat(context).hasFailed());

		validProductionProperties()
			.withUserConfiguration(MissingResolverDependencyTestConfiguration.class)
			.run(context -> assertThat(context).hasFailed());

		validProductionProperties()
			.withUserConfiguration(MissingAvailabilityDependencyTestConfiguration.class)
			.run(context -> assertThat(context).hasFailed());

		validProductionContext()
			.withUserConfiguration(DuplicateRaptorTestConfiguration.class)
			.run(context -> assertThat(context).hasFailed());
	}

	@Test
	@DisplayName("search disabled 운영 프로필도 유효 정책과 readiness registry를 요구하고 execution graph는 만들지 않는다")
	void searchDisabledProductionProfileComposesSessionOnly() {
		productionContext(
			"easysubway.journey.session.certificate-sha256=" + CERTIFICATE_SHA256,
			"easysubway.journey-v3.readiness.service-token=" + READINESS_TOKEN,
			"easysubway.journey-v3.readiness.control-token=" + CONTROL_TOKEN,
			"easysubway.journey-v3.readiness.instance-id=backend-a",
			"easysubway.journey-v3.readiness.release-tuple-sha256=" + SHA_A,
			"easysubway.journey-v3.readiness.backend-image-digest=sha256:" + SHA_B,
			"easysubway.journey-v3.readiness.backend-config-sha256=" + SHA_C,
			"easysubway.journey-v3.readiness.journey-contract-sha256=" + SHA_D,
			"easysubway.journey-v3.readiness.traffic-generation=31"
		).withUserConfiguration(DependencyTestConfiguration.class)
			.run(context -> {
				assertThat(context).hasNotFailed();
				assertThat(context).hasSingleBean(JourneySessionService.class);
				assertThat(context).doesNotHaveBean(ActiveJourneySnapshotPort.class);
				assertThat(context).doesNotHaveBean(JourneyApplicationService.class);
				assertThat(context).doesNotHaveBean(JourneyApplicationDeadlineExecutor.class);
				assertThat(context).doesNotHaveBean(ExecutorService.class);
				assertThat(context).doesNotHaveBean(StationTimetableSearchService.class);
				assertThat(context).doesNotHaveBean(ScanWorkspacePool.class);
				assertThat(context).doesNotHaveBean(JourneyCandidateCanaryService.class);
				assertThat(context).doesNotHaveBean(JourneyCandidateCanaryController.class);
			});
	}

	@Test
	@DisplayName("운영 Journey executors는 context 종료 때 shutdown된다")
	void productionExecutorsShutDownWithContext() {
		var executor = new AtomicReference<ExecutorService>();
		var measurementExecutor = new AtomicReference<ExecutorService>();
		validProductionContext().run(context -> {
			executor.set(context.getBean("journeyApplicationExecutor", ExecutorService.class));
			measurementExecutor.set(context.getBean("journeyMeasurementExecutor", ExecutorService.class));
			assertThat(executor.get()).isNotNull();
			assertThat(executor.get().isShutdown()).isFalse();
			assertThat(measurementExecutor.get()).isNotNull();
			assertThat(measurementExecutor.get()).isNotSameAs(executor.get());
			assertThat(measurementExecutor.get().isShutdown()).isFalse();
			Thread firstMeasurementThread = CompletableFuture.supplyAsync(Thread::currentThread, measurementExecutor.get()).join();
			assertThatCode(firstMeasurementThread::join).doesNotThrowAnyException();
			Thread secondMeasurementThread = CompletableFuture.supplyAsync(Thread::currentThread, measurementExecutor.get()).join();
			assertThat(secondMeasurementThread).isNotSameAs(firstMeasurementThread);
		});
		assertThat(executor.get().isShutdown()).isTrue();
		assertThat(measurementExecutor.get().isShutdown()).isTrue();
	}

	@Test
	@DisplayName("운영 Journey measurement executor는 동시 측정을 fail-closed로 거부한다")
	void productionMeasurementExecutorRejectsConcurrentMeasurement() throws Exception {
		validProductionContext().run(context -> {
			ExecutorService measurementExecutor = context.getBean("journeyMeasurementExecutor", ExecutorService.class);
			var started = new CountDownLatch(1);
			var release = new CountDownLatch(1);
			measurementExecutor.execute(() -> {
				started.countDown();
				try { release.await(); }
				catch (InterruptedException exception) { Thread.currentThread().interrupt(); }
			});
			try {
				assertThat(started.await(5, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
				assertThatThrownBy(() -> measurementExecutor.execute(() -> { }))
					.isInstanceOf(RejectedExecutionException.class);
			} finally {
				release.countDown();
			}
		});
	}

	@Test
	@DisplayName("운영 Journey measurement executor는 delegate 거부 뒤 capacity를 반환한다")
	void productionMeasurementExecutorReleasesCapacityAfterDelegateRejection() {
		validProductionContext().run(context -> {
			ExecutorService measurementExecutor = context.getBean("journeyMeasurementExecutor", ExecutorService.class);
			assertThat(measurementExecutor.shutdownNow()).isEmpty();
			for (int attempt = 0; attempt < 2; attempt++) {
				assertThatThrownBy(() -> measurementExecutor.execute(() -> { }))
					.isInstanceOf(RejectedExecutionException.class)
					.hasMessageNotContaining("journey measurement is already running");
			}
		});
	}

	@Test
	@DisplayName("운영 Journey POST ingress만 controller에 전달한다")
	void journeyIngressPermitsOnlyPost() {
		validProductionContext().run(context -> {
			var mockMvc = MockMvcBuilders.webAppContextSetup(context)
				.apply(springSecurity())
				.build();

			mockMvc.perform(post(SESSION_PATH)).andExpect(status().isNoContent());
			mockMvc.perform(post(SEARCH_PATH)).andExpect(status().isNoContent());
			mockMvc.perform(get(SESSION_PATH)).andExpect(status().isForbidden());
			mockMvc.perform(get(SEARCH_PATH)).andExpect(status().isForbidden());
		});
	}

	@Test
	@DisplayName("internal candidate/active readiness는 exact Bearer와 closed no-store schema만 허용한다")
	void readinessIngressRequiresBearerAndSeparatesCandidateFromActive() {
		validProductionContext().run(context -> {
			assertThat(context).hasNotFailed();
			var registry = context.getBean(RouteBundleActivationRegistry.class);
			var identity = identity();
			var evidence = evidence();
			when(registry.candidateSnapshot()).thenReturn(new RouteBundleActivationRegistry.CandidateSnapshot(
				7, identity, evidence, VERIFIED_AT, STAGED_AT));
			var active = mock(ActiveRouteBundleSnapshot.class);
			when(active.generation()).thenReturn(7L);
			when(active.identity()).thenReturn(identity);
			when(active.admissionEvidence()).thenReturn(evidence);
			when(active.activatedAt()).thenReturn(ACTIVATED_AT);
			when(registry.activeSnapshot()).thenReturn(active);

			var mockMvc = MockMvcBuilders.webAppContextSetup(context)
				.apply(springSecurity())
				.build();

			mockMvc.perform(get(CANDIDATE_READINESS_PATH))
				.andExpect(status().isUnauthorized())
				.andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
				.andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"));
			mockMvc.perform(get(CANDIDATE_READINESS_PATH)
				.header(HttpHeaders.AUTHORIZATION, "Bearer wrong-token"))
				.andExpect(status().isUnauthorized())
				.andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"));
			mockMvc.perform(get(CANDIDATE_READINESS_PATH)
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + READINESS_TOKEN))
				.andExpect(status().isOk())
				.andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
				.andExpect(jsonPath("$.schemaVersion").value(1))
				.andExpect(jsonPath("$.artifactKind").value("journey-v3-candidate-readiness"))
				.andExpect(jsonPath("$.instanceId").value("backend-a"))
				.andExpect(jsonPath("$.releaseTupleSha256").value(SHA_A))
				.andExpect(jsonPath("$.backendImageDigest").value("sha256:" + SHA_B))
				.andExpect(jsonPath("$.backendConfigSha256").value(SHA_C))
				.andExpect(jsonPath("$.journeyContractSha256").value(SHA_D))
				.andExpect(jsonPath("$.routeBundleManifestSha256").value(SHA_A))
				.andExpect(jsonPath("$.generation").value(7))
				.andExpect(jsonPath("$.warmed").value(true))
				.andExpect(jsonPath("$.ready").value(true))
				.andExpect(jsonPath("$.trafficGeneration").doesNotExist())
				.andExpect(jsonPath("$.servingReady").doesNotExist())
				.andExpect(jsonPath("$.evidenceSha256").value(org.hamcrest.Matchers.matchesPattern("[0-9a-f]{64}")));
			mockMvc.perform(get(ACTIVE_READINESS_PATH)
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + READINESS_TOKEN))
				.andExpect(status().isOk())
				.andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
				.andExpect(jsonPath("$.artifactKind").value("journey-v3-active-readiness"))
				.andExpect(jsonPath("$.generation").value(7))
				.andExpect(jsonPath("$.trafficGeneration").value(31))
				.andExpect(jsonPath("$.servingReady").value(true))
				.andExpect(jsonPath("$.draining").value(false))
				.andExpect(jsonPath("$.ready").doesNotExist())
				.andExpect(jsonPath("$.evidenceSha256").value(org.hamcrest.Matchers.matchesPattern("[0-9a-f]{64}")));
			mockMvc.perform(post(CANDIDATE_READINESS_PATH)
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + READINESS_TOKEN))
				.andExpect(status().isForbidden())
				.andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"));
			mockMvc.perform(get(CANDIDATE_READINESS_PATH)
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + READINESS_TOKEN)
				.header("X-Forwarded-For", "198.51.100.10"))
				.andExpect(status().isForbidden())
				.andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"));
			mockMvc.perform(get(CANDIDATE_READINESS_PATH)
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + CONTROL_TOKEN))
				.andExpect(status().isForbidden())
				.andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"));
			mockMvc.perform(get(ACTIVE_READINESS_PATH)
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + CONTROL_TOKEN))
				.andExpect(status().isForbidden())
				.andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"));
			mockMvc.perform(get(ACTIVE_READINESS_PATH)
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + READINESS_TOKEN)
				.header("X-Forwarded-For", "198.51.100.10"))
				.andExpect(status().isOk())
				.andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"));

			verify(registry).candidateSnapshot();
			verify(registry, org.mockito.Mockito.times(2)).activeSnapshot();
		});
	}

	@Test
	@DisplayName("non-root servlet context에서도 readiness Bearer challenge를 유지한다")
	void readinessBearerChallengeUsesContextRelativePath() {
		validProductionContext().run(context -> {
			assertThat(context).hasNotFailed();
			var mockMvc = MockMvcBuilders.webAppContextSetup(context)
				.apply(springSecurity())
				.build();

			mockMvc.perform(get("/gateway" + CANDIDATE_READINESS_PATH).contextPath("/gateway"))
				.andExpect(status().isUnauthorized())
				.andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
				.andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"));
		});
	}

	@Test
	@DisplayName("candidate/active 부재는 authenticated sanitized 503이고 registry를 바꾸지 않는다")
	void readinessUnavailableIsSanitized() {
		validProductionContext().run(context -> {
			assertThat(context).hasNotFailed();
			var registry = context.getBean(RouteBundleActivationRegistry.class);
			var emptyRegistry = new RouteBundleActivationRegistry(Clock.fixed(VERIFIED_AT, ZoneOffset.UTC));
			when(registry.candidateSnapshot()).thenAnswer(ignored -> emptyRegistry.candidateSnapshot());
			when(registry.activeSnapshot()).thenAnswer(ignored -> emptyRegistry.activeSnapshot());
			var mockMvc = MockMvcBuilders.webAppContextSetup(context)
				.apply(springSecurity())
				.build();

			for (String path : new String[] {CANDIDATE_READINESS_PATH, ACTIVE_READINESS_PATH}) {
				mockMvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, "Bearer " + READINESS_TOKEN))
					.andExpect(status().isServiceUnavailable())
					.andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
					.andExpect(jsonPath("$.schemaVersion").value(1))
					.andExpect(jsonPath("$.artifactKind").value("journey-v3-readiness-failure"))
					.andExpect(jsonPath("$.ready").value(false))
					.andExpect(jsonPath("$.reason").value("UNAVAILABLE"))
					.andExpect(jsonPath("$.instanceId").doesNotExist())
					.andExpect(jsonPath("$.detail").doesNotExist());
			}
			verify(registry).candidateSnapshot();
			verify(registry).activeSnapshot();
		});
	}

	@Test
	@DisplayName("candidate와 active readiness는 Spring application availability 전환을 evidence에 결속한다")
	void readinessTracksApplicationAvailability() {
		validProductionContext().run(context -> {
			assertThat(context).hasNotFailed();
			var registry = context.getBean(RouteBundleActivationRegistry.class);
			var availability = new MutableApplicationAvailability();
			var readinessService = new JourneyReadinessService(
				registry,
				context.getBean(JourneyReadinessProperties.class),
				availability);
			var identity = identity();
			var evidence = evidence();
			when(registry.candidateSnapshot()).thenReturn(new RouteBundleActivationRegistry.CandidateSnapshot(
				7, identity, evidence, VERIFIED_AT, STAGED_AT));
			var active = mock(ActiveRouteBundleSnapshot.class);
			when(active.generation()).thenReturn(7L);
			when(active.identity()).thenReturn(identity);
			when(active.admissionEvidence()).thenReturn(evidence);
			when(active.activatedAt()).thenReturn(ACTIVATED_AT);

			availability.readinessState(ReadinessState.ACCEPTING_TRAFFIC);
			var acceptingCandidate = readinessService.candidate();
			var acceptingActive = readinessService.active(active);
			assertThat(acceptingCandidate.ready()).isTrue();
			assertThat(acceptingActive.servingReady()).isTrue();
			assertThat(acceptingActive.draining()).isFalse();

			availability.readinessState(ReadinessState.REFUSING_TRAFFIC);
			var refusingCandidate = readinessService.candidate();
			var refusingActive = readinessService.active(active);
			assertThat(refusingCandidate.ready()).isFalse();
			assertThat(refusingActive.servingReady()).isFalse();
			assertThat(refusingActive.draining()).isTrue();
			assertThat(refusingCandidate.evidenceSha256())
				.isNotEqualTo(acceptingCandidate.evidenceSha256());
			assertThat(refusingActive.evidenceSha256())
				.isNotEqualTo(acceptingActive.evidenceSha256());

			verify(registry, times(2)).candidateSnapshot();
		});
	}

	@Test
	@DisplayName("Active readiness rejects a non-current route bundle service timezone")
	void readinessRejectsNonCurrentActiveRouteBundleServiceTimezone() {
		validProductionContext().run(context -> {
			assertThat(context).hasNotFailed();
			var registry = context.getBean(RouteBundleActivationRegistry.class);
			var availability = new MutableApplicationAvailability();
			var readinessService = new JourneyReadinessService(
				registry,
				context.getBean(JourneyReadinessProperties.class),
				availability);
			var identity = mock(RouteBundleIdentity.class);
			when(identity.serviceTimezone()).thenReturn("UTC");
			var active = mock(ActiveRouteBundleSnapshot.class);
			when(active.identity()).thenReturn(identity);

			assertThatThrownBy(() -> readinessService.active(active))
				.isInstanceOf(IllegalStateException.class)
				.hasMessage("active route bundle service timezone is not current");
		});
	}

	@Test
	@DisplayName("Active readiness rejects a non-current service-day identity")
	void activeReadinessRejectsNonCurrentServiceDayIdentity() {
		assertThatThrownBy(() -> activeReadiness("UTC", "03:00"))
			.isInstanceOf(IllegalArgumentException.class)
			.hasMessage("active readiness service-day identity is not current");
		assertThatThrownBy(() -> activeReadiness("Asia/Seoul", "04:00"))
			.isInstanceOf(IllegalArgumentException.class)
			.hasMessage("active readiness service-day identity is not current");
	}

	@Test
	@DisplayName("readiness runtime identity 누락·형식 오류·non-positive traffic generation은 startup을 거부한다")
	void productionProfileRejectsInvalidReadinessIdentity() {
		productionContext(
			"easysubway.journey.session.certificate-sha256=" + CERTIFICATE_SHA256,
			"easysubway.journey-v3.search-web.enabled=true"
		).withUserConfiguration(DependencyTestConfiguration.class)
			.run(context -> assertThat(context).hasFailed());

		validProductionProperties()
			.withPropertyValues("easysubway.journey-v3.readiness.backend-image-digest=invalid")
			.withUserConfiguration(DependencyTestConfiguration.class)
			.run(context -> assertThat(context).hasFailed());

		validProductionProperties()
			.withPropertyValues("easysubway.journey-v3.readiness.traffic-generation=0")
			.withUserConfiguration(DependencyTestConfiguration.class)
			.run(context -> assertThat(context).hasFailed());

		validProductionProperties()
			.withPropertyValues("easysubway.journey-v3.readiness.control-token=" + READINESS_TOKEN)
			.withUserConfiguration(DependencyTestConfiguration.class)
			.run(context -> assertThat(context).hasFailed());
	}

	@Test
	@DisplayName("운영 프로필은 정책 파일 누락을 거부한다")
	void productionProfileRejectsMissingPolicyFile() {
		for (boolean searchEnabled : new boolean[] {true, false}) {
			validProductionContext()
				.withPropertyValues(
					"easysubway.journey-v3.search-web.enabled=" + searchEnabled,
					"easysubway.journey.profile.resource-policy-path=" + policyDirectory.resolve("absent.json"))
				.run(context -> assertThat(context).hasFailed());
		}
	}

	@Test
	@DisplayName("운영 프로필은 정책 SHA 누락을 거부한다")
	void productionProfileRejectsMissingPolicySha256() {
		for (boolean searchEnabled : new boolean[] {true, false}) {
			validProductionContext()
				.withPropertyValues(
					"easysubway.journey-v3.search-web.enabled=" + searchEnabled,
					"easysubway.journey.profile.resource-policy-sha256=")
				.run(context -> assertThat(context).hasFailed());
		}
	}

	@Test
	@DisplayName("운영 프로필은 certificate 누락과 잘못된 값을 거부한다")
	void productionProfileRejectsMissingOrInvalidCertificate() {
		validProductionContext()
			.withPropertyValues("easysubway.journey.session.certificate-sha256=")
			.run(context -> assertThat(context).hasFailed());

		validProductionContext()
			.withPropertyValues("easysubway.journey.session.certificate-sha256=invalid")
			.run(context -> assertThat(context).hasFailed());
	}

	@Test
	@DisplayName("개발 프로필은 Journey 운영 bean과 config를 요구하지 않는다")
	void developmentProfileDoesNotComposeProductionJourney() {
		contextRunner
			.withPropertyValues("spring.profiles.active=dev")
			.run(context -> {
				assertThat(context).hasNotFailed();
				assertThat(context).doesNotHaveBean(JourneyProfileResourcePolicy.class);
				assertThat(context).doesNotHaveBean(JourneySessionService.class);
			});
	}

	@Test
	@DisplayName("capacity evidence 프로필은 Journey 운영 bean과 config를 요구하지 않는다")
	void capacityEvidenceProfileDoesNotComposeProductionJourney() {
		contextRunner
			.withPropertyValues("spring.profiles.active=prod,capacity-evidence")
			.run(context -> {
				assertThat(context).hasNotFailed();
				assertThat(context).doesNotHaveBean(JourneyProfileResourcePolicy.class);
				assertThat(context).doesNotHaveBean(JourneySessionService.class);
			});
	}

	private WebApplicationContextRunner validProductionContext() {
		return validProductionProperties().withUserConfiguration(DependencyTestConfiguration.class);
	}

	private WebApplicationContextRunner validProductionProperties() {
		return productionContext(
			"easysubway.journey.session.certificate-sha256=" + CERTIFICATE_SHA256,
			"easysubway.journey-v3.search-web.enabled=true",
			"easysubway.journey-v3.readiness.service-token=" + READINESS_TOKEN,
			"easysubway.journey-v3.readiness.control-token=" + CONTROL_TOKEN,
			"easysubway.journey-v3.readiness.instance-id=backend-a",
			"easysubway.journey-v3.readiness.release-tuple-sha256=" + SHA_A,
			"easysubway.journey-v3.readiness.backend-image-digest=sha256:" + SHA_B,
			"easysubway.journey-v3.readiness.backend-config-sha256=" + SHA_C,
			"easysubway.journey-v3.readiness.journey-contract-sha256=" + SHA_D,
			"easysubway.journey-v3.readiness.traffic-generation=31"
		);
	}

	@Test
	void rejectsMissingOrMismatchedProfilePolicyWithoutDefaults() {
		for (boolean searchEnabled : new boolean[] {true, false}) {
			validProductionContext().withPropertyValues(
				"easysubway.journey-v3.search-web.enabled=" + searchEnabled,
				"easysubway.journey.profile.resource-policy-sha256=" + SHA_B)
				.run(context -> assertThat(context).hasFailed());
		}
		validProductionContext().withPropertyValues("easysubway.journey.profile.resource-policy-path=")
			.run(context -> assertThat(context).hasFailed());
		byte[] invalidPolicy = JourneyProfileResourcePolicyArtifactTest.validJson()
			.replace("\"maxEstimatedWork\":1000", "\"maxEstimatedWork\":0")
			.getBytes(StandardCharsets.UTF_8);
		Path invalidPolicyPath = policyDirectory.resolve("invalid-resource-policy.json");
		try {
			Files.write(invalidPolicyPath, invalidPolicy);
		} catch (Exception exception) {
			throw new AssertionError(exception);
		}
		validProductionContext()
			.withPropertyValues(
				"easysubway.journey.profile.resource-policy-path=" + invalidPolicyPath,
				"easysubway.journey.profile.resource-policy-sha256=" + JourneyProfileResourcePolicyTestFixture.sha256(invalidPolicy)
			)
			.run(context -> assertThat(context).hasFailed());
	}

	private static RouteBundleIdentity identity() {
		return new RouteBundleIdentity(
			1,
			"server-route-bundle",
			"bundle-31",
			31,
			SHA_B,
			SHA_C,
			SHA_D,
			"e".repeat(64),
			"f".repeat(64),
			"1".repeat(64),
			"2".repeat(64),
			"3".repeat(64),
			"Asia/Seoul",
			"2026-08-12T09:00:00.000+09:00",
			"2026-08-13T09:00:00.000+09:00",
			new RouteBundleIdentity.SchemaCompatibility(3, 3),
			"route-bundle-key",
			new RouteBundleIdentity.Signature("rsa-sha256-server-route-bundle-v1", "AQID"));
	}

	private static RouteBundleAdmissionEvidence evidence() {
		return new RouteBundleAdmissionEvidence(SHA_A, "final", "promotion", "receipt", "activation");
	}

	private static JourneyReadinessService.ActiveReadiness activeReadiness(
		String serviceTimezone,
		String serviceDayCutoff) {
		return new JourneyReadinessService.ActiveReadiness(
			1, "journey-v3-active-readiness", "backend-a", SHA_A, "sha256:" + SHA_A,
			SHA_A, SHA_A, SHA_A, "bundle-a", 1, 1, serviceTimezone, serviceDayCutoff,
			31, true, false, VERIFIED_AT, ACTIVATED_AT, SHA_A);
	}

	private static String activationCommand() {
		return """
			{"schemaVersion":1,"artifactKind":"journey-v3-activation-command","activationRequestIdentity":"activation-request-228","candidateManifestSha256":"%s","candidateGeneration":1,"expectedActiveGeneration":0,"trafficGeneration":31}
			""".formatted(SHA_A).strip();
	}

	private static String canaryCommand() {
		return """
			{"schemaVersion":1,"artifactKind":"journey-v3-candidate-canary-command","canaryRequestIdentity":"canary-request-236","candidateManifestSha256":"%s","candidateGeneration":1,"requestId":"01K1Y000000000000000000000","originStationId":"station-origin","destinationStationId":"station-destination","mobilityProfile":"STEP_FREE","constraintMode":"REQUIRE_STEP_FREE","maxTransfers":2,"alternativeCount":1}
			""".formatted(SHA_A).strip();
	}

	private WebApplicationContextRunner productionContext(String... propertyValues) {
		return contextRunner
			.withPropertyValues("spring.profiles.active=prod")
			.withPropertyValues(
				"easysubway.journey.profile.resource-policy-path=" + JourneyProfileResourcePolicyTestFixture.path(),
				"easysubway.journey.profile.resource-policy-sha256=" + JourneyProfileResourcePolicyTestFixture.sha256()
			)
			.withPropertyValues(propertyValues);
	}

	@TestConfiguration(proxyBeanMethods = false)
	static class DependencyTestConfiguration {

		@Bean
		JourneySessionIntegrityPort journeySessionIntegrityPort() {
			return mock(JourneySessionIntegrityPort.class);
		}

		@Bean
		JourneySessionStore journeySessionStore() {
			return mock(JourneySessionStore.class);
		}

		@Bean
		RouteBundleActivationRegistry routeBundleActivationRegistry() {
			return mock(RouteBundleActivationRegistry.class);
		}

		@Bean
		MutableApplicationAvailability applicationAvailability() {
			return new MutableApplicationAvailability();
		}

		@Bean
		JourneyTimetableRealtimeResolver journeyTimetableRealtimeResolver() {
			return mock(JourneyTimetableRealtimeResolver.class);
		}
	}

	@TestConfiguration(proxyBeanMethods = false)
	static class MissingRegistryDependencyTestConfiguration {

		@Bean
		JourneySessionIntegrityPort journeySessionIntegrityPort() {
			return mock(JourneySessionIntegrityPort.class);
		}

		@Bean
		JourneySessionStore journeySessionStore() {
			return mock(JourneySessionStore.class);
		}

		@Bean
		MutableApplicationAvailability applicationAvailability() {
			return new MutableApplicationAvailability();
		}

		@Bean
		JourneyTimetableRealtimeResolver journeyTimetableRealtimeResolver() {
			return mock(JourneyTimetableRealtimeResolver.class);
		}
	}

	@TestConfiguration(proxyBeanMethods = false)
	static class MissingResolverDependencyTestConfiguration {

		@Bean
		JourneySessionIntegrityPort journeySessionIntegrityPort() {
			return mock(JourneySessionIntegrityPort.class);
		}

		@Bean
		JourneySessionStore journeySessionStore() {
			return mock(JourneySessionStore.class);
		}

		@Bean
		MutableApplicationAvailability applicationAvailability() {
			return new MutableApplicationAvailability();
		}

		@Bean
		RouteBundleActivationRegistry routeBundleActivationRegistry() {
			return mock(RouteBundleActivationRegistry.class);
		}
	}

	@TestConfiguration(proxyBeanMethods = false)
	static class MissingAvailabilityDependencyTestConfiguration {

		@Bean
		JourneySessionIntegrityPort journeySessionIntegrityPort() {
			return mock(JourneySessionIntegrityPort.class);
		}

		@Bean
		JourneySessionStore journeySessionStore() {
			return mock(JourneySessionStore.class);
		}

		@Bean
		RouteBundleActivationRegistry routeBundleActivationRegistry() {
			return mock(RouteBundleActivationRegistry.class);
		}

		@Bean
		JourneyTimetableRealtimeResolver journeyTimetableRealtimeResolver() {
			return mock(JourneyTimetableRealtimeResolver.class);
		}
	}

	@TestConfiguration(proxyBeanMethods = false)
	static class DuplicateRaptorTestConfiguration {

		@Bean
		JourneyRaptorPort duplicateJourneyRaptorPort() {
			return mock(JourneyRaptorPort.class);
		}
	}

	static final class MutableApplicationAvailability implements ApplicationAvailability {

		private ReadinessState readinessState = ReadinessState.ACCEPTING_TRAFFIC;

		void readinessState(ReadinessState readinessState) {
			this.readinessState = readinessState;
		}

		@Override
		public <S extends AvailabilityState> S getState(Class<S> stateType) {
			return getState(stateType, null);
		}

		@Override
		public <S extends AvailabilityState> S getState(Class<S> stateType, S defaultState) {
			if (stateType == ReadinessState.class) {
				return stateType.cast(readinessState);
			}
			return defaultState;
		}

		@Override
		public <S extends AvailabilityState> AvailabilityChangeEvent<S> getLastChangeEvent(Class<S> stateType) {
			return null;
		}
	}

	@Test
	@DisplayName("FacilityOperationalStatusStore 빈이 있으면 실어댑터를 배선하고 canary는 후보 시설 상태와 active 독립성을 함께 검증한다")
	void wiresRealFacilityAvailabilityAdapterWhenOperationalStoreIsPresentAndKeepsCanaryIndependentOfActiveBundle() {
		validProductionContext()
			.withUserConfiguration(OperationalStatusStoreConfiguration.class)
			.withPropertyValues("easysubway.journey.facility-status.required=true")
			.run(context -> {
				assertThat(context).hasNotFailed();
				assertThat(context).hasSingleBean(JourneyRaptorPort.class);
				assertThat(context).hasSingleBean(com.easysubway.journey.application.FacilityAvailabilityPort.class);
				assertThat(context.getBean(com.easysubway.journey.application.FacilityAvailabilityPort.class))
					.isInstanceOf(com.easysubway.transit.adapter.out.bundle.ActiveRouteBundleFacilityAvailabilityAdapter.class);

				var registry = context.getBean(RouteBundleActivationRegistry.class);
				var emptyRegistry = new RouteBundleActivationRegistry(Clock.fixed(VERIFIED_AT, ZoneOffset.UTC));
				when(registry.activeSnapshot()).thenAnswer(ignored -> emptyRegistry.activeSnapshot());

				var runtime = canaryRuntimeView(java.util.Map.of());
				var stagedCandidate = com.easysubway.journey.bundle.LoadScenarioBundles.candidate("a", runtime, Instant.now());
				var stagedExecution = new RouteBundleActivationRegistry.CandidateExecutionSnapshot(
					1L, stagedCandidate.identity(), stagedCandidate.admissionEvidence(), runtime,
					stagedCandidate.verifiedAt(), Instant.now());
				var stagedSummary = new RouteBundleActivationRegistry.CandidateSnapshot(
					1L, stagedCandidate.identity(), stagedCandidate.admissionEvidence(),
					stagedCandidate.verifiedAt(), stagedExecution.stagedAt());
				when(registry.candidateExecutionSnapshot()).thenReturn(stagedExecution);
				when(registry.candidateSnapshot()).thenReturn(stagedSummary);

				var mockMvc = MockMvcBuilders.webAppContextSetup(context)
					.apply(springSecurity())
					.build();
				String manifest = com.easysubway.journey.bundle.LoadScenarioBundles.manifestSha256("a");

				// 시설 상태 심장박동이 없으면 required=true 카나리는 fail-closed(503)로 거부해야 한다.
				mockMvc.perform(post(CANARY_PATH)
						.header(HttpHeaders.AUTHORIZATION, "Bearer " + CONTROL_TOKEN)
						.contentType(org.springframework.http.MediaType.APPLICATION_JSON)
						.content(canaryCommand().formatted(manifest)))
					.andExpect(status().isServiceUnavailable())
					.andExpect(jsonPath("$.passed").value(false))
					.andExpect(jsonPath("$.reason").value("UNAVAILABLE"))
					.andExpect(jsonPath("$.failureReason").value("PLAN_ERROR"));

				var statusStore = context.getBean(
					com.easysubway.transit.application.port.out.FacilityOperationalStatusStore.class);
				Instant now = Instant.now();
				when(statusStore.lastSuccessfulCollectionAt(
					com.easysubway.transit.application.port.out.FacilityOperationalStatusStore.SEOUL_METRO_ELEVATOR_FEED))
					.thenReturn(java.util.Optional.of(now));
				when(statusStore.loadStatuses()).thenReturn(java.util.List.of());

				mockMvc.perform(post(CANARY_PATH)
						.header(HttpHeaders.AUTHORIZATION, "Bearer " + CONTROL_TOKEN)
						.contentType(org.springframework.http.MediaType.APPLICATION_JSON)
						.content(canaryCommand().formatted(manifest)))
					.andExpect(status().isOk())
					.andExpect(jsonPath("$.passed").value(true));
			});
	}

	@Test
	@DisplayName("후보 번들 카나리는 유일한 엘리베이터 고장 시 회피 경로가 없으면 fail-closed로 실패한다")
	void canaryFailsClosedWhenCandidateElevatorOutageBlocksSoleStepFreePath() {
		validProductionContext()
			.withUserConfiguration(OperationalStatusStoreConfiguration.class)
			.withPropertyValues("easysubway.journey.facility-status.required=true")
			.run(context -> {
				assertThat(context).hasNotFailed();
				var registry = context.getBean(RouteBundleActivationRegistry.class);
				var emptyRegistry = new RouteBundleActivationRegistry(Clock.fixed(VERIFIED_AT, ZoneOffset.UTC));
				when(registry.activeSnapshot()).thenAnswer(ignored -> emptyRegistry.activeSnapshot());

				var runtime = transferCanaryRuntimeView(
					java.util.Map.of("fac-transfer-elevator", java.util.Set.of("transfer-elevator-edge")));
				var stagedCandidate = com.easysubway.journey.bundle.LoadScenarioBundles.candidate("a", runtime, Instant.now());
				var stagedExecution = new RouteBundleActivationRegistry.CandidateExecutionSnapshot(
					1L, stagedCandidate.identity(), stagedCandidate.admissionEvidence(), runtime,
					stagedCandidate.verifiedAt(), Instant.now());
				var stagedSummary = new RouteBundleActivationRegistry.CandidateSnapshot(
					1L, stagedCandidate.identity(), stagedCandidate.admissionEvidence(),
					stagedCandidate.verifiedAt(), stagedExecution.stagedAt());
				when(registry.candidateExecutionSnapshot()).thenReturn(stagedExecution);
				when(registry.candidateSnapshot()).thenReturn(stagedSummary);

				var statusStore = context.getBean(
					com.easysubway.transit.application.port.out.FacilityOperationalStatusStore.class);
				Instant now = Instant.now();
				when(statusStore.lastSuccessfulCollectionAt(
					com.easysubway.transit.application.port.out.FacilityOperationalStatusStore.SEOUL_METRO_ELEVATOR_FEED))
					.thenReturn(java.util.Optional.of(now));
				when(statusStore.loadStatuses()).thenReturn(java.util.List.of());

				var mockMvc = MockMvcBuilders.webAppContextSetup(context)
					.apply(springSecurity())
					.build();
				String manifest = com.easysubway.journey.bundle.LoadScenarioBundles.manifestSha256("a");
				mockMvc.perform(post(CANARY_PATH)
						.header(HttpHeaders.AUTHORIZATION, "Bearer " + CONTROL_TOKEN)
						.contentType(org.springframework.http.MediaType.APPLICATION_JSON)
						.content(canaryCommand().formatted(manifest)))
					.andExpect(status().isOk())
					.andExpect(jsonPath("$.passed").value(true));

				when(statusStore.loadStatuses()).thenReturn(java.util.List.of(
					new com.easysubway.transit.domain.FacilityOperationalStatus(
						"fac-transfer-elevator",
						com.easysubway.transit.domain.FacilityOperationalState.OUT_OF_SERVICE,
						com.easysubway.transit.domain.FacilityStatusSource.SEOUL_METRO_FEED,
						"보수중",
						now,
						now)));

				mockMvc.perform(post(CANARY_PATH)
						.header(HttpHeaders.AUTHORIZATION, "Bearer " + CONTROL_TOKEN)
						.contentType(org.springframework.http.MediaType.APPLICATION_JSON)
						.content(canaryCommand().formatted(manifest)))
					.andExpect(status().isServiceUnavailable())
					.andExpect(jsonPath("$.passed").value(false))
					.andExpect(jsonPath("$.reason").value("UNAVAILABLE"))
					.andExpect(jsonPath("$.failureReason").value("NO_CANDIDATES"));
			});
	}

	@Test
	@DisplayName("운영 설정 파일은 facility-status.required=true를 기본으로 켜고 기본 설정은 false를 유지한다")
	void applicationProdYamlEnablesFacilityStatusRequiredWhileBaseYamlKeepsFalse() {
		var baseYaml = new org.springframework.beans.factory.config.YamlPropertiesFactoryBean();
		baseYaml.setResources(new org.springframework.core.io.ClassPathResource("application.yml"));
		var baseProps = baseYaml.getObject();
		assertThat(baseProps).isNotNull();
		assertThat(baseProps.getProperty("easysubway.journey.facility-status.required"))
			.isEqualTo("${EASYSUBWAY_JOURNEY_FACILITY_STATUS_REQUIRED:false}");

		var prodYaml = new org.springframework.beans.factory.config.YamlPropertiesFactoryBean();
		prodYaml.setResources(new org.springframework.core.io.ClassPathResource("application-prod.yml"));
		var prodProps = prodYaml.getObject();
		assertThat(prodProps).isNotNull();
		assertThat(prodProps.getProperty("easysubway.journey.facility-status.required"))
			.isEqualTo("${EASYSUBWAY_JOURNEY_FACILITY_STATUS_REQUIRED:true}");
		assertThat(baseProps.getProperty("management.server.port"))
			.isEqualTo("${EASYSUBWAY_MANAGEMENT_PORT:}");
		assertThat(prodProps.getProperty("management.server.port"))
			.isEqualTo("${EASYSUBWAY_MANAGEMENT_PORT}");
	}

	private static com.easysubway.route.application.service.RaptorRouteBundleRuntimeView canaryRuntimeView(
		java.util.Map<String, java.util.Set<String>> candidateFacilityEdgeIds
	) {
		var calendar = new com.easysubway.route.application.port.out.LoadRouteTimetablePort.ServiceCalendar(
			"daily", true, true, true, true, true, true, true,
			java.time.LocalDate.of(2020, 1, 1), java.time.LocalDate.of(2099, 12, 31), "Asia/Seoul");
		var route = new com.easysubway.route.application.port.out.LoadRouteTimetablePort.TransitRoute(
			"route-1", "line-1", "1", "Line 1", "station-destination", "Asia/Seoul");
		var trip = new com.easysubway.route.application.port.out.LoadRouteTimetablePort.TransitTrip(
			"trip-1", "route-1", "daily", "station-destination", "down", "SUBWAY", "LOCAL", "1001", 0);
		var stopTimes = java.util.List.of(
			new com.easysubway.route.application.port.out.LoadRouteTimetablePort.TransitStopTime(
				"trip-1", 1, "station-origin", "line-1", 10_800, 10_800, 0, 0),
			new com.easysubway.route.application.port.out.LoadRouteTimetablePort.TransitStopTime(
				"trip-1", 2, "station-destination", "line-1", 11_400, 11_400, 0, 0));
		var frequencies = java.util.List.of(
			new com.easysubway.route.application.port.out.LoadRouteTimetablePort.TransitFrequency(
				"trip-1", 10_800, 97_500, 300, true));
		var access = new com.easysubway.route.application.port.out.LoadRouteTimetablePort.RouteAccessData(
			java.util.List.of(
				new com.easysubway.route.application.port.out.LoadRouteTimetablePort.PathwayNode(
					"entrance-origin", "station-origin", null, "ENTRANCE"),
				new com.easysubway.route.application.port.out.LoadRouteTimetablePort.PathwayNode(
					"platform-origin", "station-origin", "line-1", "PLATFORM"),
				new com.easysubway.route.application.port.out.LoadRouteTimetablePort.PathwayNode(
					"platform-destination", "station-destination", "line-1", "PLATFORM"),
				new com.easysubway.route.application.port.out.LoadRouteTimetablePort.PathwayNode(
					"exit-destination", "station-destination", null, "EXIT")),
			java.util.List.of(
				new com.easysubway.route.application.port.out.LoadRouteTimetablePort.PathwayEdge(
					"entry-origin", "entrance-origin", "platform-origin", 60, 50, false, false, 100,
					"AVAILABLE", "OFFICIAL_SOURCE", "VERIFIED").withStairAccessState("STEP_FREE"),
				new com.easysubway.route.application.port.out.LoadRouteTimetablePort.PathwayEdge(
					"exit-destination", "platform-destination", "exit-destination", 60, 50, false, false, 100,
					"AVAILABLE", "OFFICIAL_SOURCE", "VERIFIED").withStairAccessState("STEP_FREE")),
			java.util.List.of(),
			java.util.List.of(
				new com.easysubway.route.application.port.out.LoadRouteTimetablePort.RouteEdgeEvidence(
					"ev-entry", "station-origin", "line-1", "entry-origin", "ENTRY",
					"OFFICIAL_SOURCE", "VERIFIED", true, null),
				new com.easysubway.route.application.port.out.LoadRouteTimetablePort.RouteEdgeEvidence(
					"ev-exit", "station-destination", "line-1", "exit-destination", "EXIT",
					"OFFICIAL_SOURCE", "VERIFIED", true, null)));
		var timetable = new com.easysubway.route.application.port.out.LoadRouteTimetablePort.RouteTimetable(
			java.util.List.of(calendar), java.util.List.of(), java.util.List.of(route),
			java.util.List.of(trip), stopTimes, frequencies, java.util.List.of(), null, access);
		return com.easysubway.route.application.service.RaptorRouteBundleRuntimeView.compile(
			com.easysubway.journey.bundle.LoadScenarioBundles.manifestSha256("a"),
			1L,
			timetable,
			java.util.List.of(),
			java.util.Map.of(),
			java.util.Set.of(),
			candidateFacilityEdgeIds,
			java.util.Set.of("station-origin", "station-destination"),
			java.util.List.of(),
			java.util.List.of());
	}

	private static com.easysubway.route.application.service.RaptorRouteBundleRuntimeView transferCanaryRuntimeView(
		java.util.Map<String, java.util.Set<String>> candidateFacilityEdgeIds
	) {
		var calendar = new com.easysubway.route.application.port.out.LoadRouteTimetablePort.ServiceCalendar(
			"daily", true, true, true, true, true, true, true,
			java.time.LocalDate.of(2020, 1, 1), java.time.LocalDate.of(2099, 12, 31), "Asia/Seoul");
		var route1 = new com.easysubway.route.application.port.out.LoadRouteTimetablePort.TransitRoute(
			"route-1", "line-1", "1", "Line 1", "station-transfer", "Asia/Seoul");
		var route2 = new com.easysubway.route.application.port.out.LoadRouteTimetablePort.TransitRoute(
			"route-2", "line-2", "2", "Line 2", "station-destination", "Asia/Seoul");
		var trip1 = new com.easysubway.route.application.port.out.LoadRouteTimetablePort.TransitTrip(
			"trip-1", "route-1", "daily", "station-transfer", "down", "SUBWAY", "LOCAL", "1001", 0);
		var trip2 = new com.easysubway.route.application.port.out.LoadRouteTimetablePort.TransitTrip(
			"trip-2", "route-2", "daily", "station-destination", "down", "SUBWAY", "LOCAL", "2001", 0);
		var stopTimes = java.util.List.of(
			new com.easysubway.route.application.port.out.LoadRouteTimetablePort.TransitStopTime(
				"trip-1", 1, "station-origin", "line-1", 10_800, 10_800, 0, 0),
			new com.easysubway.route.application.port.out.LoadRouteTimetablePort.TransitStopTime(
				"trip-1", 2, "station-transfer", "line-1", 11_100, 11_100, 0, 0),
			new com.easysubway.route.application.port.out.LoadRouteTimetablePort.TransitStopTime(
				"trip-2", 1, "station-transfer", "line-2", 11_400, 11_400, 0, 0),
			new com.easysubway.route.application.port.out.LoadRouteTimetablePort.TransitStopTime(
				"trip-2", 2, "station-destination", "line-2", 11_700, 11_700, 0, 0));
		var frequencies = java.util.List.of(
			new com.easysubway.route.application.port.out.LoadRouteTimetablePort.TransitFrequency(
				"trip-1", 10_800, 97_500, 300, true),
			new com.easysubway.route.application.port.out.LoadRouteTimetablePort.TransitFrequency(
				"trip-2", 10_800, 97_500, 300, true));
		var access = new com.easysubway.route.application.port.out.LoadRouteTimetablePort.RouteAccessData(
			java.util.List.of(
				new com.easysubway.route.application.port.out.LoadRouteTimetablePort.PathwayNode(
					"platform-transfer-1", "station-transfer", "line-1", "PLATFORM"),
				new com.easysubway.route.application.port.out.LoadRouteTimetablePort.PathwayNode(
					"platform-transfer-2", "station-transfer", "line-2", "PLATFORM")),
			java.util.List.of(
				new com.easysubway.route.application.port.out.LoadRouteTimetablePort.PathwayEdge(
					"transfer-elevator-edge", "platform-transfer-1", "platform-transfer-2", 120, 80,
					false, false, 100, "AVAILABLE", "OFFICIAL_SOURCE", "VERIFIED").withStairAccessState("STEP_FREE")),
			java.util.List.of(
				new com.easysubway.route.application.port.out.LoadRouteTimetablePort.TransferRule(
					"rule-transfer", "station-transfer", "line-1", "station-transfer", "line-2",
					"IN_STATION", 120, "transfer-elevator-edge", "transfer-elevator-edge", "VERIFIED")),
			java.util.List.of(
				new com.easysubway.route.application.port.out.LoadRouteTimetablePort.RouteEdgeEvidence(
					"ev-transfer", "station-transfer", "line-2", "transfer-elevator-edge", "TRANSFER",
					"OFFICIAL_SOURCE", "VERIFIED", true, null)));
		var timetable = new com.easysubway.route.application.port.out.LoadRouteTimetablePort.RouteTimetable(
			java.util.List.of(calendar), java.util.List.of(), java.util.List.of(route1, route2),
			java.util.List.of(trip1, trip2), stopTimes, frequencies, java.util.List.of(), null, access);
		return com.easysubway.route.application.service.RaptorRouteBundleRuntimeView.compile(
			com.easysubway.journey.bundle.LoadScenarioBundles.manifestSha256("a"),
			1L,
			timetable,
			java.util.List.of(),
			java.util.Map.of(),
			java.util.Set.of(),
			candidateFacilityEdgeIds,
			java.util.Set.of("station-origin", "station-transfer", "station-destination"),
			java.util.List.of(),
			java.util.List.of());
	}

	@TestConfiguration(proxyBeanMethods = false)
	static class OperationalStatusStoreConfiguration {

		@Bean
		com.easysubway.transit.application.port.out.FacilityOperationalStatusStore facilityOperationalStatusStore() {
			return mock(com.easysubway.transit.application.port.out.FacilityOperationalStatusStore.class);
		}
	}

	@RestController
	static class JourneyEndpointProbeController {

		@PostMapping({SESSION_PATH, SEARCH_PATH})
		ResponseEntity<Void> accept() {
			return ResponseEntity.noContent().build();
		}
	}
}
