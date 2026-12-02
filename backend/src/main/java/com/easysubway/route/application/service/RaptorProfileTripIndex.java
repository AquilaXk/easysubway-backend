package com.easysubway.route.application.service;

import com.easysubway.journey.application.JourneyProfileResourcePolicy;
import com.easysubway.route.application.port.out.LoadRouteTimetablePort.TransitStopTime;
import com.easysubway.route.application.service.RouteTimetableRaptorPlanner.ActiveServiceDay;
import com.easysubway.route.application.service.RouteTimetableRaptorPlanner.CompiledTimetable;
import com.easysubway.route.application.service.RouteTimetableRaptorPlanner.ProfilePlanningLimit;
import com.easysubway.route.application.service.RouteTimetableRaptorPlanner.ProfilePlanningLimitException;
import com.easysubway.route.application.service.RouteTimetableRaptorPlanner.RealtimeOverlay;
import com.easysubway.route.application.service.RouteTimetableRaptorPlanner.ScheduledTrip;
import static com.easysubway.route.application.service.RouteTimetableRaptorPlanner.SERVICE_ZONE;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

final class RaptorProfileTripIndex {

	private RaptorProfileTripIndex() {}

	static final class ProfileLimitTracker {
		private final JourneyProfileResourcePolicy.ProfilePlanningLimits limits;
		private final JourneyProfilePruningObservationAccumulator observations;
		private long work;
		int breakpoints;

		ProfileLimitTracker(JourneyProfileResourcePolicy.ProfilePlanningLimits limits,
			JourneyProfilePruningObservationAccumulator observations) {
			this.limits = Objects.requireNonNull(limits, "limits");
			this.observations = observations;
		}

		void reserveBreakpoints(int additional) {
			breakpoints = Math.addExact(breakpoints, additional);
			if (observations != null) observations.reserveProfileBreakpoints(additional);
			if (breakpoints > limits.maxProfileBreakpoints()) {
				throw new ProfilePlanningLimitException(ProfilePlanningLimit.MAX_PROFILE_BREAKPOINTS,
					breakpoints, limits.maxProfileBreakpoints());
			}
		}

		void consumeWork() {
			work = Math.addExact(work, 1L);
			if (observations != null) observations.consumeWork();
			if (work > limits.maxEstimatedWork()) {
				throw new ProfilePlanningLimitException(ProfilePlanningLimit.MAX_ESTIMATED_WORK,
					work, limits.maxEstimatedWork());
			}
		}

		int maxLabelsPerState() {
			return limits.maxLabelsPerState();
		}

		int maxDestinationProfileLabels() {
			return limits.maxDestinationProfileLabels();
		}

		void count(String ruleId) {
			if (observations != null) observations.increment(ruleId);
		}

		void observeStateLabels(int labels) {
			if (observations != null) observations.observeStateLabels(labels);
		}

		void observeDestinationLabels(int labels) {
			if (observations != null) observations.observeDestinationLabels(labels);
		}
	}

	/** 원본 운행일·실시간 관측을 보존하고 준비시각 기준 좌표로만 탐색한다. */
	record ProfileDatedTripOccurrences(List<ProfileServiceDateBlock> blocks) {
		ProfileDatedTripView forReadinessAnchor(LocalDate anchorDate, ProfileLimitTracker limits, int patternCount) {
			return new ProfileDatedTripView(blocks, anchorDate, limits, patternCount);
		}
	}

	/** 한 원본 운행일의 활성 운행. 패턴 안에서는 정류장마다 출발·도착이 줄지 않는다(비추월 묶음). */
	record ProfileServiceDateBlock(
		LocalDate nativeServiceDate,
		ActiveServiceDay activeServiceDay,
		RealtimeOverlay realtimeOverlay
	) {
	}

	record ProfileDatedTrip(
		LocalDate nativeServiceDate,
		ScheduledTrip scheduledTrip,
		RealtimeOverlay realtimeOverlay,
		int readinessOffsetSeconds
	) {
		int arrivalSeconds(int stopIndex) {
			return Math.addExact(readinessOffsetSeconds,
				realtimeOverlay.arrivalSeconds(scheduledTrip, stopIndex));
		}

		int departureSeconds(int stopIndex) {
			return Math.addExact(readinessOffsetSeconds,
				realtimeOverlay.departureSeconds(scheduledTrip, stopIndex));
		}

		boolean allowsPickup(int stopIndex) {
			return scheduledTrip.allowsPickup(stopIndex);
		}

		boolean allowsDropOff(int stopIndex) {
			return scheduledTrip.allowsDropOff(stopIndex);
		}

		boolean cancelled() {
			return realtimeOverlay.cancelled(scheduledTrip);
		}

		List<TransitStopTime> stopTimes() {
			return scheduledTrip.stopTimes();
		}
	}

	/**
	 * 한 패턴의 날짜별 열차 묶음. {@code blockStarts[i]}부터 다음 묶음 시작 전까지가 i번째 운행일이다.
	 * {@code ordered[i]}가 참이면 그 묶음은 시각 순서가 보장되어(실시간 변경 없음) 이분 탐색과 조기 종료를 쓸 수 있다.
	 */
	static final class ProfilePatternTrips {
		private final List<ProfileDatedTrip> trips;
		private final int[] blockStarts;
		private final boolean[] ordered;

		ProfilePatternTrips(List<ProfileDatedTrip> trips, int[] blockStarts, boolean[] ordered) {
			this.trips = trips;
			this.blockStarts = blockStarts;
			this.ordered = ordered;
		}

		List<ProfileDatedTrip> trips() {
			return trips;
		}

		int blockCount() {
			return blockStarts.length;
		}

		int blockStart(int block) {
			return blockStarts[block];
		}

		int blockEnd(int block) {
			return block + 1 < blockStarts.length ? blockStarts[block + 1] : trips.size();
		}

		boolean ordered(int block) {
			return ordered[block];
		}
	}

	static final class ProfileDatedTripView {
		private final List<ProfileServiceDateBlock> blocks;
		private final LocalDate anchorDate;
		private final ProfileLimitTracker limits;
		/** 패턴 번호로 바로 찾는 질의 단위 캐시(#462). 처음 보는 패턴만 펼친다. */
		private final ProfilePatternTrips[] byPattern;

		ProfileDatedTripView(
			List<ProfileServiceDateBlock> blocks, LocalDate anchorDate, ProfileLimitTracker limits, int patternCount
		) {
			this.blocks = blocks;
			this.anchorDate = anchorDate;
			this.limits = limits;
			this.byPattern = new ProfilePatternTrips[patternCount];
		}

		boolean isEmpty() {
			return blocks.isEmpty();
		}

		List<RealtimeOverlay> overlays() {
			return blocks.stream().map(ProfileServiceDateBlock::realtimeOverlay).toList();
		}

		/** 탐색이 처음 보는 패턴만 날짜별 열차로 펼친다. 펼친 열차마다 작업량 1이다. */
		ProfilePatternTrips tripsByPattern(int pattern) {
			ProfilePatternTrips cached = byPattern[pattern];
			if (cached != null) return cached;
			List<ProfileDatedTrip> trips = new ArrayList<>();
			int[] starts = new int[blocks.size()];
			boolean[] ordered = new boolean[blocks.size()];
			for (int index = 0; index < blocks.size(); index += 1) {
				ProfileServiceDateBlock block = blocks.get(index);
				starts[index] = trips.size();
				ordered[index] = !block.realtimeOverlay().affectsPattern(pattern);
				int offset = Math.toIntExact(Duration.between(anchorDate.atStartOfDay(SERVICE_ZONE),
					block.nativeServiceDate().atStartOfDay(SERVICE_ZONE)).toSeconds());
				for (ScheduledTrip trip : block.activeServiceDay().tripsByPattern(pattern)) {
					limits.consumeWork();
					trips.add(new ProfileDatedTrip(block.nativeServiceDate(), trip, block.realtimeOverlay(), offset));
				}
			}
			ProfilePatternTrips value = new ProfilePatternTrips(List.copyOf(trips), starts, ordered);
			byPattern[pattern] = value;
			return value;
		}

		List<ProfileDepartureEvent> departureEvents(CompiledTimetable timetable, String originStationId) {
			List<ProfileDepartureEvent> events = new ArrayList<>();
			int origin = timetable.stationIndex(originStationId);
			if (origin < 0) return List.of();
			for (int pattern : timetable.patternsByStop(origin)) {
				for (ProfileDatedTrip trip : tripsByPattern(pattern).trips()) {
					if (trip.cancelled()) continue;
					for (int stopIndex = 0; stopIndex < trip.stopTimes().size(); stopIndex += 1) {
						if (!originStationId.equals(trip.stopTimes().get(stopIndex).stationId())
							|| !trip.allowsPickup(stopIndex)) continue;
						events.add(new ProfileDepartureEvent(trip, stopIndex, trip.departureSeconds(stopIndex)));
					}
				}
			}
			events.sort(Comparator.comparingInt(ProfileDepartureEvent::effectiveDepartureSeconds).reversed()
				.thenComparing(event -> event.trip().nativeServiceDate())
				.thenComparingInt(event -> event.trip().scheduledTrip().index())
				.thenComparingInt(ProfileDepartureEvent::stopIndex));
			return List.copyOf(events);
		}
	}

	record ProfileDepartureEvent(
		ProfileDatedTrip trip,
		int stopIndex,
		int effectiveDepartureSeconds
	) {
	}
}
