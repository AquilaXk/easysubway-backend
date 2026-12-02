package com.easysubway.route.application.service;

import com.easysubway.route.application.service.RouteTimetableRaptorPlanner.CompiledTimetable;
import com.easysubway.route.application.service.RouteTimetableRaptorPlanner.OutOfStationFootpath;
import com.easysubway.route.application.service.RouteTimetableRaptorPlanner.RealtimeOverlay;
import com.easysubway.route.application.service.RouteTimetableRaptorPlanner.ScanInput;
import com.easysubway.route.application.service.RouteTimetableRaptorPlanner.ScheduledTrip;
import com.easysubway.route.application.service.RouteTimetableRaptorPlanner.StationHeap;
import static com.easysubway.route.application.service.RouteTimetableRaptorPlanner.UNREACHABLE_BOARDINGS;
import java.util.Arrays;
import java.util.List;

final class RaptorLowerBoundCalculator {

	private RaptorLowerBoundCalculator() {}

	static int[] computeStationLowerBounds(CompiledTimetable timetable, int destinationStation) {
		int stationCount = timetable.stationCount();
		int[] lb = new int[stationCount];
		Arrays.fill(lb, Integer.MAX_VALUE / 2);
		if (destinationStation < 0 || destinationStation >= stationCount) {
			return lb;
		}
		lb[destinationStation] = 0;
		StationHeap pq = new StationHeap(lb);
		pq.decreased(destinationStation);

		while (!pq.isEmpty()) {
			int u = pq.poll();
			int dist = lb[u];
			propagatePatternLowerBounds(timetable, u, dist, lb, pq);
			propagateFootpathLowerBounds(timetable, u, dist, lb, pq);
		}
		return lb;
	}

	private static void propagatePatternLowerBounds(
		CompiledTimetable timetable, int u, int dist, int[] lb, StationHeap pq
	) {
		int[] occurrences = timetable.stopOccurrences(u);
		for (int packed : occurrences) {
			int pattern = packed >>> 16;
			int pos = packed & 0xFFFF;
			int[] stops = timetable.stopsByPattern(pattern);
			int[] hops = timetable.minPatternRunningTimes(pattern);
			for (int prevPos = 0; prevPos < pos; prevPos += 1) {
				int v = stops[prevPos];
				long nextDist = (long) dist + hops[prevPos * stops.length + pos];
				if (nextDist < lb[v]) {
					lb[v] = (int) nextDist;
					pq.decreased(v);
				}
			}
		}
	}

	private static void propagateFootpathLowerBounds(
		CompiledTimetable timetable, int u, int dist, int[] lb, StationHeap pq
	) {
		OutOfStationFootpath[] incoming = timetable.footpathsToStation(u);
		if (incoming != null) {
			for (OutOfStationFootpath fp : incoming) {
				int v = fp.fromStation();
				int[] cand = fp.candidateTransitions();
				int footTime = cand.length > 0 ? timetable.transitionDurationSeconds(cand[0]) : 0;
				long nextDist = (long) dist + footTime;
				if (nextDist < lb[v]) {
					lb[v] = (int) nextDist;
					pq.decreased(v);
				}
			}
		}
	}

	/**
	 * #461 프로필 대안 창의 가지치기 하한(각 역에서 도착역까지). 노선 최소 주행 시간만 더하고 역 밖 환승 보행은 0으로
	 * 둔다(걸음 속도에 따라 줄 수 있음). 실시간 변경이 닿은 패턴은 변경 시각으로 최소 주행 시간을 다시 잡아 하한이
	 * 실제보다 커지지 않게 한다.
	 */
	static int[] computeProfileLowerBounds(
		CompiledTimetable timetable,
		int destinationStation,
		List<RealtimeOverlay> overlays
	) {
		return profileLowerBounds(timetable, destinationStation, overlays, true);
	}

	/** {@link #computeProfileLowerBounds}의 방향을 뒤집은 하한(출발역에서 각 역까지). 도착 희망·막차 탐색이 쓴다. */
	static int[] computeProfileLowerBoundsFrom(
		CompiledTimetable timetable,
		int originStation,
		List<RealtimeOverlay> overlays
	) {
		return profileLowerBounds(timetable, originStation, overlays, false);
	}

	private static int[] profileLowerBounds(
		CompiledTimetable timetable,
		int anchorStation,
		List<RealtimeOverlay> overlays,
		boolean towardAnchor
	) {
		int stationCount = timetable.stationCount();
		int[] lb = new int[stationCount];
		Arrays.fill(lb, Integer.MAX_VALUE / 2);
		if (anchorStation < 0 || anchorStation >= stationCount) return lb;
		int[][] realtimeHops = realtimeMinimumHops(timetable, overlays);
		lb[anchorStation] = 0;
		StationHeap pq = new StationHeap(lb);
		pq.decreased(anchorStation);
		while (!pq.isEmpty()) {
			int u = pq.poll();
			int dist = lb[u];
			for (int packed : timetable.stopOccurrences(u)) {
				int pattern = packed >>> 16;
				int pos = packed & 0xFFFF;
				int[] stops = timetable.stopsByPattern(pattern);
				int[] adjusted = realtimeHops != null ? realtimeHops[pattern] : null;
				int from = towardAnchor ? 0 : pos + 1;
				int to = towardAnchor ? pos : stops.length;
				for (int other = from; other < to; other += 1) {
					int earlier = towardAnchor ? other : pos;
					int later = towardAnchor ? pos : other;
					int runTime = adjusted != null ? adjusted[earlier * stops.length + later]
						: timetable.minPatternRunningTime(pattern, earlier, later);
					long nextDist = (long) dist + Math.max(0, runTime);
					int v = stops[other];
					if (nextDist < lb[v]) {
						lb[v] = (int) nextDist;
						pq.decreased(v);
					}
				}
			}
			OutOfStationFootpath[] footpaths = towardAnchor
				? timetable.footpathsToStation(u) : timetable.footpathsFromStation(u);
			if (footpaths != null) {
				for (OutOfStationFootpath fp : footpaths) {
					int v = towardAnchor ? fp.fromStation() : fp.toStation();
					if (dist < lb[v]) {
						lb[v] = dist;
						pq.decreased(v);
					}
				}
			}
		}
		return lb;
	}

	private static int[][] realtimeMinimumHops(CompiledTimetable timetable, List<RealtimeOverlay> overlays) {
		int[][] adjusted = null;
		for (RealtimeOverlay overlay : overlays) {
			for (int entry = 0; entry < overlay.tripIndexes.length; entry += 1) {
				if (overlay.cancelled[entry]) continue;
				int durationDelta = overlay.arrivalDeltas[entry] - overlay.departureDeltas[entry];
				if (durationDelta >= 0) continue;
				ScheduledTrip trip = timetable.scheduledTrip(overlay.tripIndexes[entry]);
				int pattern = timetable.patternOfScheduledTrip(trip.index());
				if (pattern < 0) continue;
				int numStops = timetable.stopsByPattern(pattern).length;
				if (adjusted == null) {
					adjusted = new int[timetable.routePatternCount()][];
				}
				int[] hops = adjusted[pattern];
				if (hops == null) {
					hops = timetable.minPatternRunningTimes(pattern).clone();
					adjusted[pattern] = hops;
				}
				for (int i = 0; i < numStops; i += 1) {
					int depI = trip.departureSeconds(i);
					int rowOffset = i * numStops;
					for (int j = i + 1; j < numStops; j += 1) {
						int duration = trip.arrivalSeconds(j) - depI + durationDelta;
						if (duration < hops[rowOffset + j]) hops[rowOffset + j] = duration;
					}
				}
			}
		}
		return adjusted;
	}

	/**
	 * #461: (역, 들어온 노선)에서 도착역까지 필요한 최소 승차 수. 시각을 보지 않는 완화이고 환승 적격성은 출발 범위
	 * 탐색과 같은 규칙(역 안 환승 {@link CompiledTimetable#transferTransition}, 역 밖 보행 {@code selectTransition})을
	 * 쓴다. 결과는 {@code station * lineCount + line} 색인이며 {@code maxBoardings}를 넘으면
	 * {@link #UNREACHABLE_BOARDINGS}다.
	 */
	static int[] forwardRemainingBoardings(
		CompiledTimetable timetable,
		ScanInput input,
		RealtimeOverlay accessOverlay,
		int destination,
		int maxBoardings
	) {
		int lines = timetable.lineCount();
		int stations = timetable.stationCount();
		int[] remaining = new int[stations * lines];
		Arrays.fill(remaining, UNREACHABLE_BOARDINGS);
		if (destination < 0) return remaining;
		for (int line = 0; line < lines; line += 1) remaining[destination * lines + line] = 0;
		for (int boardings = 1; boardings <= maxBoardings; boardings += 1) {
			boolean[] boardable = new boolean[stations * lines];
			for (int pattern = 0; pattern < timetable.routePatternCount(); pattern += 1) {
				int[] stops = timetable.stopsByPattern(pattern);
				ScheduledTrip representative = timetable.patternRepresentative(pattern);
				for (int board = 0; board < stops.length; board += 1) {
					if (!representative.allowsPickup(board)) continue;
					int line = timetable.patternLine(pattern, board);
					if (line < 0) continue;
					for (int alight = board + 1; alight < stops.length; alight += 1) {
						if (representative.allowsDropOff(alight)
							&& remaining[stops[alight] * lines + line] <= boardings - 1) {
							boardable[stops[board] * lines + line] = true;
							break;
						}
					}
				}
			}
			int[] next = remaining.clone();
			for (int station = 0; station < stations; station += 1) {
				OutOfStationFootpath[] footpaths = timetable.footpathsFromStation(station);
				for (int incoming = 0; incoming < lines; incoming += 1) {
					int index = station * lines + incoming;
					if (remaining[index] <= boardings) continue;
					boolean reachable = false;
					for (int local = 0; local < timetable.stationLineCount(station) && !reachable; local += 1) {
						int boardingLine = timetable.stationLine(station, local);
						reachable = boardable[station * lines + boardingLine]
							&& timetable.transferTransition(station, incoming, boardingLine, input.accessProfileBit(), false,
								input.requiresVerifiedJourneyDistance(), accessOverlay) >= 0;
					}
					if (!reachable && footpaths != null) {
						for (OutOfStationFootpath footpath : footpaths) {
							if (footpath.fromLine() == incoming && boardable[footpath.toStation() * lines + footpath.toLine()]
								&& timetable.selectTransition(footpath.candidateTransitions(), input.accessProfileBit(), false,
									input.requiresVerifiedJourneyDistance(), accessOverlay) >= 0) {
								reachable = true;
								break;
							}
						}
					}
					if (reachable) next[index] = boardings;
				}
			}
			remaining = next;
		}
		return remaining;
	}
}
