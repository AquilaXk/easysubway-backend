package com.easysubway.route.application.service;

import com.easysubway.journey.application.JourneyProfileRaptorPort;
import com.easysubway.journey.application.JourneyRaptorPort.ScanMetrics;
import com.easysubway.journey.application.JourneyRaptorPruningInventoryV1;
import com.easysubway.route.application.service.RaptorProfileTripIndex.ProfileDatedTrip;
import com.easysubway.route.application.service.RaptorProfileTripIndex.ProfileDatedTripView;
import com.easysubway.route.application.service.RaptorProfileTripIndex.ProfileLimitTracker;
import com.easysubway.route.application.service.RaptorProfileTripIndex.ProfilePatternTrips;
import com.easysubway.route.application.service.RouteTimetableRaptorPlanner.CompiledTimetable;
import com.easysubway.route.application.service.RouteTimetableRaptorPlanner.JourneyItinerary;
import com.easysubway.route.application.service.RouteTimetableRaptorPlanner.Label;
import com.easysubway.route.application.service.RouteTimetableRaptorPlanner.OutOfStationFootpath;
import com.easysubway.route.application.service.RouteTimetableRaptorPlanner.PrimitiveProfileLabelPool;
import com.easysubway.route.application.service.RouteTimetableRaptorPlanner.ProfilePlanningLimit;
import com.easysubway.route.application.service.RouteTimetableRaptorPlanner.ProfilePlanningLimitException;
import com.easysubway.route.application.service.RouteTimetableRaptorPlanner.RealtimeOverlay;
import com.easysubway.route.application.service.RouteTimetableRaptorPlanner.RideLeg;
import com.easysubway.route.application.service.RouteTimetableRaptorPlanner.ScanInput;
import com.easysubway.route.application.service.RouteTimetableRaptorPlanner.ScheduledTrip;
import static com.easysubway.route.application.service.RouteTimetableRaptorPlanner.PLATFORM_BOUNDARY;
import static com.easysubway.route.application.service.RouteTimetableRaptorPlanner.UNREACHABLE_BOARDINGS;
import static com.easysubway.route.application.service.RouteTimetableRaptorPlanner.UNREACHED;
import static com.easysubway.route.application.service.RouteTimetableRaptorPlanner.computeProfileLowerBounds;
import static com.easysubway.route.application.service.RouteTimetableRaptorPlanner.forwardRemainingBoardings;
import static com.easysubway.route.application.service.RouteTimetableRaptorPlanner.journeyTransferSeconds;
import static com.easysubway.route.application.service.RouteTimetableRaptorPlanner.throwIfCancelled;
import static com.easysubway.route.application.service.RouteTimetableRaptorPlanner.toJourneyItinerary;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

final class RaptorProfileForwardScan {

	private RaptorProfileForwardScan() {}

	/** long 값 최소 힙. 프로필 탐색은 상위 32비트에 우선순위, 하위 32비트에 라벨 번호를 넣는다. */
	private static final class LongMinHeap {
		private long[] heap;
		private int size;

		LongMinHeap(int initialCapacity) {
			heap = new long[Math.max(16, initialCapacity)];
		}

		boolean isEmpty() {
			return size == 0;
		}

		void add(long value) {
			if (size == heap.length) heap = Arrays.copyOf(heap, size << 1);
			int index = size++;
			while (index > 0) {
				int parent = (index - 1) >>> 1;
				if (heap[parent] <= value) break;
				heap[index] = heap[parent];
				index = parent;
			}
			heap[index] = value;
		}

		long poll() {
			if (size == 0) throw new IllegalStateException("Empty heap");
			long result = heap[0];
			long last = heap[--size];
			int index = 0;
			int half = size >>> 1;
			while (index < half) {
				int child = 2 * index + 1;
				if (child + 1 < size && heap[child + 1] < heap[child]) child += 1;
				if (last <= heap[child]) break;
				heap[index] = heap[child];
				index = child;
			}
			if (size > 0) heap[index] = last;
			return result;
		}
	}

	private static final class IntArrayList {
		private int[] data;
		private int size;

		IntArrayList(int cap) {
			data = new int[Math.max(2, cap)];
			size = 0;
		}

		int size() {
			return size;
		}

		int get(int index) {
			return data[index];
		}

		void set(int index, int value) {
			data[index] = value;
		}

		void add(int value) {
			if (size == data.length) {
				data = Arrays.copyOf(data, data.length * 2);
			}
			data[size++] = value;
		}

		void truncate(int newSize) {
			size = newSize;
		}

		boolean contains(int value) {
			for (int i = 0; i < size; i++) {
				if (data[i] == value) {
					return true;
				}
			}
			return false;
		}
	}

	/**
	 * Incremental, profile-only multi-label forward scan. A later breakpoint remains in the label
	 * state while earlier breakpoints add only newly reachable labels, so this is not a repeated
	 * point-query loop. The scalar ScanWorkspace remains the point/Route V2 implementation.
	 */
	static final class ProfileMultiLabelForwardScan {
		private final ScanInput input;
		private final CompiledTimetable timetable;
		private final ProfileDatedTripView trips;
		private final RealtimeOverlay accessOverlay;
		private final ProfileLimitTracker limits;
		private final PrimitiveProfileLabelPool pool = new PrimitiveProfileLabelPool(1024);
		private final PrimitiveLongObjectMap<IntArrayList> labelsByState = new PrimitiveLongObjectMap<>(16);
		/** 도착 + 하한이 작은 라벨부터 꺼낸다. 대안 창 상한이 빨리 좁혀져 같은 결과를 더 적은 확장으로 얻는다. */
		private final LongMinHeap pending = new LongMinHeap(256);
		/** 도착역까지 노선 최소 주행 시간 하한. 환승 시간을 빼므로 실제보다 크지 않다. */
		private final int[] lowerBounds;
		private final int destination;
		private final int windowSeconds;
		/** 지금까지 도착역에 닿은 가장 이른 도착. 처리 중인 시점보다 늦게 출발한 라벨도 그 시점에서 탈 수 있다. */
		private int bestDestinationArrival = UNREACHED;
		/** 이 시각보다 늦게 도착하는 여정은 어떤 남은 시점에서도 대안 창 밖이다. */
		private int arrivalBound = UNREACHED;
		/** 도착역까지 남은 최소 승차 수({@link #forwardRemainingBoardings}). */
		private final int[] remainingBoardings;
		/**
		 * 패턴·승차 위치마다 그 뒤 하차로 도착역까지 남는 최소 승차 수(그 노선으로 내린 상태 기준). 패턴 번호로 찾는
		 * 질의 단위 캐시이고 처음 보는 패턴만 채운다(#462).
		 */
		private final int[][] remainingAfterBoarding;
		private int expandedRoutes;
		private int expandedTrips;
		private int expandedTransfers;

		ProfileMultiLabelForwardScan(
			ScanInput input,
			CompiledTimetable timetable,
			ProfileDatedTripView trips,
			RealtimeOverlay accessOverlay,
			ProfileLimitTracker limits,
			int destination,
			int windowSeconds
		) {
			this.input = Objects.requireNonNull(input, "input");
			this.timetable = Objects.requireNonNull(timetable, "timetable");
			this.trips = Objects.requireNonNull(trips, "trips");
			this.accessOverlay = Objects.requireNonNull(accessOverlay, "accessOverlay");
			this.limits = Objects.requireNonNull(limits, "limits");
			this.destination = destination;
			this.lowerBounds = computeProfileLowerBounds(timetable, destination, trips.overlays());
			this.windowSeconds = windowSeconds;
			this.remainingBoardings = forwardRemainingBoardings(
				timetable, input, accessOverlay, destination, input.maxTransfers() + 1);
			this.remainingAfterBoarding = new int[timetable.routePatternCount()][];
		}

		/** 지금 승차 수에서 이 상태로 내린 뒤 도착역까지 가면 승차 예산을 넘는가. */
		private boolean overBudget(int boardings, int station, int incomingLine) {
			return incomingLine < 0 || (long) boardings
				+ remainingBoardings[station * timetable.lineCount() + incomingLine] > input.maxTransfers() + 1L;
		}

		private int remainingAfterBoarding(int pattern, int position) {
			int[] values = remainingAfterBoarding[pattern];
			if (values == null) {
				int[] stops = timetable.stopsByPattern(pattern);
				ScheduledTrip representative = timetable.patternRepresentative(pattern);
				int[] result = new int[stops.length];
				for (int board = 0; board < stops.length; board += 1) {
					int line = timetable.patternLine(pattern, board);
					int best = UNREACHABLE_BOARDINGS;
					for (int alight = board + 1; alight < stops.length && line >= 0; alight += 1) {
						if (!representative.allowsDropOff(alight)) continue;
						best = Math.min(best, remainingBoardings[stops[alight] * timetable.lineCount() + line]);
					}
					result[board] = best;
				}
				values = result;
				remainingAfterBoarding[pattern] = values;
			}
			return values[position];
		}

		boolean improveOrigin(int origin, int readyAtSeconds) {
			int label = pool.allocate(
				readyAtSeconds, readyAtSeconds, 0, origin, -1, (byte) 0,
				0, 0, 0, PrimitiveProfileLabelPool.NO_TRANSFER_SLACK,
				-1, -1, -1, -1, -1, null, null);
			return admit(label);
		}

		/** 하한을 더해도 대안 창 끝을 넘으면 도착역에서 창 안으로 들어올 수 없다. */
		private boolean outsideWindow(int arrivalSeconds, int station) {
			return arrivalBound != UNREACHED && (long) arrivalSeconds + lowerBounds[station] > arrivalBound;
		}

		void propagate() {
			while (!pending.isEmpty()) {
				throwIfCancelled(input);
				int label = (int) pending.poll();
				if (!isCurrent(label)) continue;
				int labelBoardings = pool.boardings[label];
				if (labelBoardings > input.maxTransfers()) continue;
				int labelStation = pool.station[label];
				// 도착역에서 더 타고 나가 다시 오는 여정은 앞부분 여정에 지배된다(도착·환승·보행·계단·여유 모두 같거나 나쁨).
				if (labelBoardings > 0 && labelStation == destination) continue;
				if (outsideWindow(pool.arrivalSeconds[label], labelStation)) {
					limits.count(JourneyRaptorPruningInventoryV1.PROFILE_ALTERNATIVE_WINDOW);
					continue;
				}
				int labelIncomingLine = pool.incomingLine[label];

				for (int packed : timetable.packedFirstPatternPosByStop(labelStation)) {
					limits.consumeWork();
					expandedRoutes += 1;
					int pattern = packed >>> 16;
					int position = packed & 0xFFFF;
					ProfilePatternTrips patternTrips = trips.tripsByPattern(pattern);
					if (patternTrips.trips().isEmpty()) continue;
					int boardingLine = timetable.patternLine(pattern, position);
					if (boardingLine < 0) continue;
					int transition = labelBoardings == 0
						? PLATFORM_BOUNDARY
						: timetable.transferTransition(labelStation, labelIncomingLine, boardingLine,
							input.accessProfileBit(), false, input.requiresVerifiedJourneyDistance(), accessOverlay);
					if (transition < 0) {
						limits.count("HARD_TRANSFER_ACCESS_ELIGIBILITY_V1");
						continue;
					}
					if (labelBoardings > 0) expandedTransfers += 1;
					boardPattern(label, pattern, position, boardingLine, transition, patternTrips);
				}
				if (labelBoardings > 0) {
					propagateOutOfStationFootpaths(label, labelStation, labelIncomingLine);
				}
			}
		}

		// 역 밖 환승은 역 안 환승 목록이 아니라 footpath로 컴파일되므로 point·역방향 탐색처럼 따로 읽는다.
		private void propagateOutOfStationFootpaths(int label, int labelStation, int labelIncomingLine) {
			OutOfStationFootpath[] footpaths = timetable.footpathsFromStation(labelStation);
			if (footpaths == null) return;
			for (OutOfStationFootpath footpath : footpaths) {
				if (footpath.fromLine() != labelIncomingLine) continue;
				int transition = timetable.selectTransition(footpath.candidateTransitions(), input.accessProfileBit(),
					false, input.requiresVerifiedJourneyDistance(), accessOverlay);
				if (transition < 0) {
					limits.count("HARD_TRANSFER_ACCESS_ELIGIBILITY_V1");
					continue;
				}
				for (int packed : timetable.packedFirstPatternPosByStop(footpath.toStation())) {
					limits.consumeWork();
					expandedRoutes += 1;
					// packedFirstPatternPosByStop은 stopsByPattern의 역색인이라 도착역은 항상 패턴 안에 있다.
					int pattern = packed >>> 16;
					int position = packed & 0xFFFF;
					ProfilePatternTrips patternTrips = trips.tripsByPattern(pattern);
					if (patternTrips.trips().isEmpty()
						|| timetable.patternLine(pattern, position) != footpath.toLine()) continue;
					expandedTransfers += 1;
					boardPattern(label, pattern, position, footpath.toLine(), transition, patternTrips);
				}
			}
		}

		private void boardPattern(
			int label,
			int pattern,
			int position,
			int boardingLine,
			int transition,
			ProfilePatternTrips patternTrips
		) {
			int labelBoardings = pool.boardings[label];
			int labelArrivalSeconds = pool.arrivalSeconds[label];
			int labelAccessSeconds = pool.accessSeconds[label];
			int labelAccessMeters = pool.accessDistanceMeters[label];
			int labelStairs = pool.stairBurden[label];
			int labelSlack = pool.slackSeconds[label];
			byte labelWarnings = pool.warningBits[label];
			int accessSeconds = labelBoardings == 0 ? 0 : journeyTransferSeconds(input,
				timetable.transitionDurationSeconds(transition), timetable.transitionDistanceMeters(transition));
			int earliestDeparture = Math.addExact(Math.addExact(labelArrivalSeconds, accessSeconds),
				input.boardingSlackSeconds());
			int[] stops = timetable.stopsByPattern(pattern);
			if ((long) labelBoardings + 1 + remainingAfterBoarding(pattern, position) > input.maxTransfers() + 1L) {
				limits.count(JourneyRaptorPruningInventoryV1.PROFILE_TRANSFER_BUDGET);
				return;
			}
			List<ProfileDatedTrip> datedTrips = patternTrips.trips();
			for (int block = 0; block < patternTrips.blockCount(); block += 1) {
				int end = patternTrips.blockEnd(block);
				boolean ordered = patternTrips.ordered(block);
				int from = ordered
					? firstDepartingAtOrAfter(datedTrips, patternTrips.blockStart(block), end, position, earliestDeparture)
					: patternTrips.blockStart(block);
				for (int index = from; index < end; index += 1) {
					ProfileDatedTrip trip = datedTrips.get(index);
					limits.consumeWork();
					int departure = trip.departureSeconds(position);
					if (departure < earliestDeparture) continue;
					if (outsideWindow(departure, stops[position])) {
						limits.count(JourneyRaptorPruningInventoryV1.PROFILE_ALTERNATIVE_WINDOW);
						// 시각 순서가 보장된 묶음에서는 뒤 열차도 모두 창 밖이다.
						if (ordered) break;
						continue;
					}
					if (!trip.allowsPickup(position) || trip.cancelled()) continue;
					expandedTrips += 1;
					long transferSlack = (long) departure - labelArrivalSeconds - accessSeconds - input.boardingSlackSeconds();
					if (transferSlack < 0) continue;
					int childSlack = labelBoardings == 0
						? PrimitiveProfileLabelPool.NO_TRANSFER_SLACK
						: Math.min(labelSlack, (int) Math.min(transferSlack, Integer.MAX_VALUE - 1L));
					byte warnings = (byte) (labelWarnings
						| timetable.transitionWarningCodes(transition, input.accessProfileBit(), false));
					for (int alight = position + 1; alight < trip.stopTimes().size(); alight += 1) {
						limits.consumeWork();
						if (!trip.allowsDropOff(alight)) continue;
						if (overBudget(labelBoardings + 1, stops[alight], boardingLine)) {
							limits.count(JourneyRaptorPruningInventoryV1.PROFILE_TRANSFER_BUDGET);
							continue;
						}
						int arrival = trip.arrivalSeconds(alight);
						if (outsideWindow(arrival, stops[alight])) {
							limits.count(JourneyRaptorPruningInventoryV1.PROFILE_ALTERNATIVE_WINDOW);
							continue;
						}
						int child = pool.allocate(
							pool.startSeconds[label],
							arrival,
							labelBoardings + 1,
							stops[alight],
							boardingLine,
							warnings,
							Math.addExact(labelAccessSeconds, accessSeconds),
							Math.addExact(labelAccessMeters, timetable.transitionDistanceMeters(transition)),
							Math.addExact(labelStairs, timetable.transitionIncludesStairs(transition) ? 1 : 0),
							childSlack,
							label,
							trip.scheduledTrip().index(),
							position,
							alight,
							transition,
							trip.nativeServiceDate(),
							trip);
						if (!admit(child)) pool.discardLast(child);
					}
				}
			}
		}

		/** 시각 순서가 보장된 [start, end) 구간에서 position 출발이 earliest 이상인 첫 열차. */
		private static int firstDepartingAtOrAfter(
			List<ProfileDatedTrip> trips, int start, int end, int position, int earliest
		) {
			int low = start;
			int high = end;
			while (low < high) {
				int middle = (low + high) >>> 1;
				if (trips.get(middle).departureSeconds(position) < earliest) low = middle + 1;
				else high = middle;
			}
			return low;
		}

		private static long packProfileStateKey(int boardings, int station, int incomingLine) {
			if ((boardings & ~0x7F) != 0
				|| station < 0 || station >= (1 << 28)
				|| incomingLine < -1 || incomingLine >= (1 << 27)) {
				throw new IllegalArgumentException(
					"Profile state key out of packed range: boardings=" + boardings
						+ ", station=" + station + ", incomingLine=" + incomingLine);
			}
			return ((long) boardings << 56)
				| ((long) station << 28)
				| ((long) (incomingLine + 1) & 0x0FFF_FFFFL);
		}

		private boolean isCurrent(int label) {
			long stateKey = packProfileStateKey(
				pool.boardings[label], pool.station[label], pool.incomingLine[label]);
			IntArrayList labels = labelsByState.get(stateKey);
			return labels != null && labels.contains(label);
		}

		List<JourneyItinerary> destinationItineraries(
			ScanInput pointInput,
			int destination,
			int accessProfileBit
		) {
			List<ProfileDestinationLabel> candidates = new ArrayList<>();
			int earliestArrival = UNREACHED;
			for (int idx = 0, count = labelsByState.touchedCount(); idx < count; idx += 1) {
				int slot = labelsByState.touchedSlotAt(idx);
				long stateKey = labelsByState.keyAt(slot);
				if (stateKey == PrimitiveLongObjectMap.EMPTY_KEY) {
					continue;
				}
				int stateStation = (int) ((stateKey >>> 28) & 0x0FFF_FFFFL);
				int stateBoardings = (int) (stateKey >>> 56);
				// #454: 도착역의 어느 승강장(역-노선)에 내려도 도착이다. 하차 시간·거리를 더하지 않는다.
				if (stateStation != destination || stateBoardings == 0) continue;
				IntArrayList list = labelsByState.valueAt(slot);
				int labelCount = list.size();
				for (int i = 0; i < labelCount; i++) {
					int label = list.get(i);
					limits.consumeWork();
					earliestArrival = Math.min(earliestArrival, pool.arrivalSeconds[label]);
					candidates.add(new ProfileDestinationLabel(label,
						pool.arrivalSeconds[label],
						pool.accessSeconds[label],
						pool.accessDistanceMeters[label],
						pool.stairBurden[label],
						pool.warningBits[label]));
				}
			}
			// #461: 이 시점의 가장 이른 도착 + 대안 창 안의 여정만 파레토 집합에 넣는다.
			long windowEnd = (long) earliestArrival + windowSeconds;
			List<ProfileDestinationLabel> windowed = new ArrayList<>(candidates.size());
			for (ProfileDestinationLabel candidate : candidates) {
				if (candidate.arrivalSeconds() <= windowEnd) windowed.add(candidate);
				else limits.count(JourneyRaptorPruningInventoryV1.PROFILE_ALTERNATIVE_WINDOW);
			}
			List<ProfileDestinationLabel> frontier = destinationFrontier(windowed);
			limits.observeDestinationLabels(frontier.size());
			if (frontier.size() > limits.maxDestinationProfileLabels()) {
				limits.count("FAIL_CLOSED_FRONTIER_CAPACITY_V1");
				throw new ProfilePlanningLimitException(ProfilePlanningLimit.MAX_DESTINATION_PROFILE_LABELS,
					frontier.size(), limits.maxDestinationProfileLabels());
			}
			return frontier.stream()
				.map(candidate -> toJourneyItinerary(pointInput, timetable,
					candidate.toScalarLabel(materialize(candidate.labelIndex()), pointInput.readyAtSeconds())))
				.sorted(Comparator.comparing(JourneyItinerary::plannedArrivalTime)
					.thenComparing(JourneyItinerary::plannedDepartureTime))
				.toList();
		}

		ScanMetrics scanMetrics() {
			return new ScanMetrics(expandedRoutes, expandedTrips, expandedTransfers);
		}

		private boolean admit(int candidate) {
			limits.consumeWork();
			if (outsideWindow(pool.arrivalSeconds[candidate], pool.station[candidate])) {
				limits.count(JourneyRaptorPruningInventoryV1.PROFILE_ALTERNATIVE_WINDOW);
				return false;
			}
			if (pool.boardings[candidate] > 0 && pool.station[candidate] == destination
				&& pool.arrivalSeconds[candidate] < bestDestinationArrival) {
				bestDestinationArrival = pool.arrivalSeconds[candidate];
				long bound = (long) bestDestinationArrival + windowSeconds;
				if (arrivalBound == UNREACHED || bound < arrivalBound) arrivalBound = (int) Math.min(bound, UNREACHED - 1L);
			}
			long stateKey = packProfileStateKey(
				pool.boardings[candidate], pool.station[candidate], pool.incomingLine[candidate]);
			IntArrayList labels = labelsByState.get(stateKey);
			if (labels == null) {
				labels = new IntArrayList(4);
				labelsByState.put(stateKey, labels);
			}
			// 한 번 훑으며 (1) 상한이 좁혀져 창 밖이 된 라벨을 비우고(창 안 라벨을 지배할 수 없음: 도착이 더 늦음)
			// (2) 후보를 지배하는 라벨이 있으면 거절하고 (3) 후보가 지배하는 라벨을 뺀다. 파레토 집합 안에서는 후보를
			// 지배하는 라벨과 후보가 지배하는 라벨이 함께 있을 수 없으므로(추이성) 거절될 후보는 아무것도 빼지 않는다.
			int kept = 0;
			boolean rejected = false;
			for (int read = 0; read < labels.size(); read++) {
				int existing = labels.get(read);
				if (outsideWindow(pool.arrivalSeconds[existing], pool.station[existing])) {
					limits.count(JourneyRaptorPruningInventoryV1.PROFILE_ALTERNATIVE_WINDOW);
					continue;
				}
				if (!rejected) {
					if (PrimitiveProfileLabelPool.dominates(pool, existing, candidate)) {
						limits.count("FORWARD_STATE_DOMINANCE_V1");
						rejected = true;
					} else if (PrimitiveProfileLabelPool.sameVector(pool, existing, candidate)) {
						limits.count("FORWARD_STATE_EQUAL_VECTOR_CANONICAL_TRACE_V1");
						if (PrimitiveProfileLabelPool.compareTrace(pool, existing, candidate) <= 0) {
							rejected = true;
						} else {
							continue;
						}
					} else if (PrimitiveProfileLabelPool.dominates(pool, candidate, existing)) {
						limits.count("FORWARD_STATE_DOMINANCE_V1");
						continue;
					}
				}
				labels.set(kept++, existing);
			}
			labels.truncate(kept);
			if (rejected) return false;
			labels.add(candidate);
			limits.observeStateLabels(labels.size());
			if (labels.size() > limits.maxLabelsPerState()) {
				limits.count("FAIL_CLOSED_FRONTIER_CAPACITY_V1");
				throw new ProfilePlanningLimitException(ProfilePlanningLimit.MAX_LABELS_PER_STATE,
					labels.size(), limits.maxLabelsPerState());
			}
			long priority = (long) pool.arrivalSeconds[candidate] + lowerBounds[pool.station[candidate]];
			pending.add((priority << 32) | candidate);
			return true;
		}

		private List<ProfileDestinationLabel> destinationFrontier(List<ProfileDestinationLabel> labels) {
			List<ProfileDestinationLabel> frontier = new ArrayList<>();
			for (ProfileDestinationLabel candidate : labels) {
				boolean dominated = false;
				for (ProfileDestinationLabel other : labels) {
					if (other != candidate && destinationDominates(other, candidate)) {
						dominated = true;
						break;
					}
				}
				if (!dominated) frontier.add(candidate);
				else limits.count("FORWARD_DESTINATION_DOMINANCE_V1");
			}
			frontier.sort((a, b) -> PrimitiveProfileLabelPool.compareTrace(pool, a.labelIndex(), b.labelIndex()));
			return List.copyOf(frontier);
		}

		private boolean destinationDominates(ProfileDestinationLabel left, ProfileDestinationLabel right) {
			int leftLabel = left.labelIndex();
			int rightLabel = right.labelIndex();
			int leftBoardings = pool.boardings[leftLabel];
			int rightBoardings = pool.boardings[rightLabel];
			int leftSlack = pool.slackSeconds[leftLabel];
			int rightSlack = pool.slackSeconds[rightLabel];

			// 한 profile point의 준비 시각은 같다. 이전 iteration의 시작 시각은 state 재사용에만 쓴다.
			return left.arrivalSeconds() <= right.arrivalSeconds()
				&& leftBoardings <= rightBoardings
				&& left.accessSeconds() <= right.accessSeconds()
				&& left.accessDistanceMeters() <= right.accessDistanceMeters()
				&& left.stairBurden() <= right.stairBurden()
				&& leftSlack >= rightSlack
				&& (left.warningBits() & right.warningBits()) == left.warningBits()
				&& (left.arrivalSeconds() < right.arrivalSeconds()
					|| leftBoardings < rightBoardings
					|| left.accessSeconds() < right.accessSeconds()
					|| left.accessDistanceMeters() < right.accessDistanceMeters()
					|| left.stairBurden() < right.stairBurden()
					|| leftSlack > rightSlack
					|| left.warningBits() != right.warningBits());
		}

		private ProfileLabel materialize(int index) {
			if (index < 0) {
				return null;
			}
			ProfileRideTrace trace = null;
			int parent = pool.parentIndex[index];
			if (parent >= 0 && pool.trip[index] != null) {
				trace = new ProfileRideTrace(
					materialize(parent),
					pool.trip[index],
					pool.fromStopIndex[index],
					pool.toStopIndex[index],
					pool.transition[index]
				);
			}
			return new ProfileLabel(
				pool.startSeconds[index],
				pool.arrivalSeconds[index],
				pool.boardings[index],
				pool.station[index],
				pool.incomingLine[index],
				pool.warningBits[index],
				pool.accessSeconds[index],
				pool.accessDistanceMeters[index],
				pool.stairBurden[index],
				PrimitiveProfileLabelPool.decodeSlack(pool.slackSeconds[index]),
				trace
			);
		}
	}

	private record ProfileLabel(
		int startSeconds,
		int arrivalSeconds,
		int boardings,
		int station,
		int incomingLine,
		byte warningBits,
		long verifiedAccessSeconds,
		long verifiedAccessDistanceMeters,
		long stairBurden,
		JourneyProfileRaptorPort.ConnectionSlack connectionSlack,
		ProfileRideTrace trace
	) {
	}

	private record ProfileRideTrace(
		ProfileLabel parent,
		ProfileDatedTrip trip,
		int boardStop,
		int alightStop,
		int accessTransition
	) {
	}

	private record ProfileDestinationLabel(
		int labelIndex,
		int arrivalSeconds,
		long accessSeconds,
		long accessDistanceMeters,
		long stairBurden,
		byte warningBits
	) {
		private Label toScalarLabel(ProfileLabel label, int readyAtSeconds) {
			List<RideLeg> reversePath = new ArrayList<>();
			int[] transitions = new int[label.boardings()];
			ProfileRideTrace current = label.trace();
			for (int index = label.boardings() - 1; index >= 0; index -= 1) {
				if (current == null) throw new IllegalStateException("profile label trace is incomplete");
				reversePath.add(new RideLeg(
					current.trip().scheduledTrip(), current.boardStop(), current.alightStop(),
					current.trip().realtimeOverlay(), current.trip().nativeServiceDate()));
				transitions[index] = current.accessTransition();
				current = current.parent().trace();
			}
			java.util.Collections.reverse(reversePath);
			return new Label("", arrivalSeconds, readyAtSeconds, label.boardings(), List.copyOf(reversePath),
				transitions, PLATFORM_BOUNDARY, warningBits);
		}
	}

	record OptionalIntValue(boolean present, int value) {
		static OptionalIntValue empty() {
			return new OptionalIntValue(false, 0);
		}

		static OptionalIntValue of(int value) {
			return new OptionalIntValue(true, value);
		}
	}
}
