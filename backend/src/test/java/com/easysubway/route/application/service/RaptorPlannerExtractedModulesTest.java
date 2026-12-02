package com.easysubway.route.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.easysubway.journey.application.JourneyProfileResourcePolicy;
import com.easysubway.journey.application.JourneyRaptorPruningInventoryV1;
import com.easysubway.route.application.port.out.LoadRouteTimetablePort.PathwayEdge;
import com.easysubway.route.application.port.out.LoadRouteTimetablePort.RouteTimetable;
import com.easysubway.route.application.service.RaptorProfileForwardScan.OptionalIntValue;
import com.easysubway.route.application.service.RaptorProfileTripIndex.ProfileLimitTracker;
import com.easysubway.route.application.service.RouteTimetableRaptorPlanner.CompiledTimetable;
import com.easysubway.route.application.service.RouteTimetableRaptorPlanner.ProfilePlanningLimit;
import com.easysubway.route.application.service.RouteTimetableRaptorPlanner.ProfilePlanningLimitException;
import com.easysubway.route.application.service.RouteTimetableRaptorPlanner.RealtimeOverlay;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("RAPTOR 분할 모듈 경계·Fail-Closed 검증")
class RaptorPlannerExtractedModulesTest {

	@Test
	@DisplayName("stairAccess는 원천 STEP_FREE만 무단차 확정으로 보고 계단·미확정을 구분한다")
	void stairAccessClassifiesStepFreeStairsAndUnconfirmed() {
		PathwayEdge stepFree = new PathwayEdge(
			"e-free", "n1", "n2", 60, 40, true, false, 100,
			"AVAILABLE", "OFFICIAL_SOURCE", "VERIFIED", null, "STEP_FREE");
		PathwayEdge stairsFlag = new PathwayEdge(
			"e-flag", "n1", "n2", 60, 40, true, true, 100,
			"AVAILABLE", "OFFICIAL_SOURCE", "VERIFIED", null, "STEP_FREE");
		PathwayEdge stairOnly = new PathwayEdge(
			"e-stair", "n1", "n2", 60, 40, true, false, 100,
			"AVAILABLE", "OFFICIAL_SOURCE", "VERIFIED", null, "STAIR_ONLY");
		PathwayEdge unknown = new PathwayEdge(
			"e-unk", "n1", "n2", 60, 40, true, false, 100,
			"AVAILABLE", "OFFICIAL_SOURCE", "VERIFIED", null, "UNKNOWN");

		assertThat(RouteTimetableRaptorPlanner.stairAccess(stepFree))
			.isEqualTo(RouteTimetableRaptorPlanner.STAIR_ACCESS_STEP_FREE);
		assertThat(RouteTimetableRaptorPlanner.stairAccess(stairsFlag))
			.isEqualTo(RouteTimetableRaptorPlanner.STAIR_ACCESS_STAIRS);
		assertThat(RouteTimetableRaptorPlanner.stairAccess(stairOnly))
			.isEqualTo(RouteTimetableRaptorPlanner.STAIR_ACCESS_STAIRS);
		assertThat(RouteTimetableRaptorPlanner.stairAccess(unknown))
			.isEqualTo(RouteTimetableRaptorPlanner.STAIR_ACCESS_UNCONFIRMED);
	}

	@Test
	@DisplayName("RaptorLowerBoundCalculator는 범위 밖 역 색인에서 안전하게 무한 하한 배열을 반환한다")
	void lowerBoundCalculatorHandlesOutOfRangeStation() {
		CompiledTimetable compiled = new RouteTimetableRaptorPlanner().compile(RouteTimetable.empty());

		assertThat(RaptorLowerBoundCalculator.computeStationLowerBounds(compiled, -1)).isEmpty();
		assertThat(RaptorLowerBoundCalculator.computeProfileLowerBounds(compiled, 0, List.of(RealtimeOverlay.empty())))
			.isEmpty();
		assertThat(RaptorLowerBoundCalculator.computeProfileLowerBoundsFrom(compiled, -1, List.of()))
			.isEmpty();
	}

	@Test
	@DisplayName("ProfileLimitTracker와 JourneyProfilePruningObservationAccumulator는 상한 초과와 비활성 규칙을 Fail-Closed로 거부한다")
	void limitTrackerAndAccumulatorFailClosedOnBudgetAndInactiveRule() {
		var algorithm = JourneyRaptorPruningInventoryV1.FORWARD_RANGE_RAPTOR;
		var accumulator = new JourneyProfilePruningObservationAccumulator("req-split-test", algorithm);
		// 임의(휴리스틱) 단위 테스트 경계 예산: 작업량 2, 브레이크포인트 1로 즉시 초과 경로를 검증한다.
		var limits = new JourneyProfileResourcePolicy.ProfilePlanningLimits(2L, 4, 4, 1);
		var tracker = new ProfileLimitTracker(limits, accumulator);

		tracker.reserveBreakpoints(1);
		assertThatThrownBy(() -> tracker.reserveBreakpoints(1))
			.isInstanceOf(ProfilePlanningLimitException.class)
			.satisfies(ex -> {
				ProfilePlanningLimitException limitEx = (ProfilePlanningLimitException) ex;
				assertThat(limitEx.limit()).isEqualTo(ProfilePlanningLimit.MAX_PROFILE_BREAKPOINTS);
				assertThat(limitEx.observed()).isEqualTo(2L);
				assertThat(limitEx.max()).isEqualTo(1L);
			});

		tracker.consumeWork();
		tracker.consumeWork();
		assertThatThrownBy(tracker::consumeWork)
			.isInstanceOf(ProfilePlanningLimitException.class)
			.satisfies(ex -> assertThat(((ProfilePlanningLimitException) ex).limit())
				.isEqualTo(ProfilePlanningLimit.MAX_ESTIMATED_WORK));

		tracker.observeStateLabels(3);
		tracker.observeStateLabels(1);
		tracker.observeDestinationLabels(2);
		assertThat(accumulator.planningMetrics().peakStateLabels()).isEqualTo(3L);
		assertThat(accumulator.planningMetrics().peakDestinationLabels()).isEqualTo(2L);

		assertThatThrownBy(() -> accumulator.increment("UNKNOWN_RULE_V99"))
			.isInstanceOf(IllegalArgumentException.class)
			.hasMessageContaining("inactive pruning rule");
	}

	@Test
	@DisplayName("OptionalIntValue는 빈 값과 보유 값을 정확히 구분한다")
	void optionalIntValueDistinguishesEmptyAndPresent() {
		OptionalIntValue empty = OptionalIntValue.empty();
		OptionalIntValue present = OptionalIntValue.of(42);
		assertThat(empty.present()).isFalse();
		assertThat(empty.value()).isZero();
		assertThat(present.present()).isTrue();
		assertThat(present.value()).isEqualTo(42);
	}
}
