package com.easysubway.route.application.service;

import com.easysubway.route.application.port.out.LoadRouteTimetablePort.PathwayEdge;
import com.easysubway.route.application.port.out.LoadRouteTimetablePort.PathwayNode;
import com.easysubway.route.application.port.out.LoadRouteTimetablePort.RouteEdgeEvidence;
import com.easysubway.route.application.port.out.LoadRouteTimetablePort.RouteTimetable;
import com.easysubway.route.application.port.out.LoadRouteTimetablePort.TransitStopTime;
import com.easysubway.route.application.port.out.LoadRouteTimetablePort.TransferRule;
import com.easysubway.route.application.service.RouteTimetableRaptorPlanner.OutOfStationFootpath;
import com.easysubway.route.application.service.RouteTimetableRaptorPlanner.RealtimeOverlay;
import static com.easysubway.route.application.service.RouteTimetableRaptorPlanner.NON_STRICT_PROFILE_MASK;
import static com.easysubway.route.application.service.RouteTimetableRaptorPlanner.NO_TRANSITIONS;
import static com.easysubway.route.application.service.RouteTimetableRaptorPlanner.PLATFORM_BOUNDARY_STATUS;
import static com.easysubway.route.application.service.RouteTimetableRaptorPlanner.STAIR_ACCESS_STEP_FREE;
import static com.easysubway.route.application.service.RouteTimetableRaptorPlanner.STAIR_ACCESS_UNCONFIRMED;
import static com.easysubway.route.application.service.RouteTimetableRaptorPlanner.STRICT_PROFILE_MASK;
import static com.easysubway.route.application.service.RouteTimetableRaptorPlanner.TARGET_FACILITY_TRANSFER;
import static com.easysubway.route.application.service.RouteTimetableRaptorPlanner.TRANSFER_DISTANCE_METERS;
import static com.easysubway.route.application.service.RouteTimetableRaptorPlanner.TRANSFER_DURATION_SECONDS;
import static com.easysubway.route.application.service.RouteTimetableRaptorPlanner.WARNING_LOW_CONFIDENCE;
import static com.easysubway.route.application.service.RouteTimetableRaptorPlanner.WARNING_STAIRS;
import static com.easysubway.route.application.service.RouteTimetableRaptorPlanner.WARNING_STALE;
import static com.easysubway.route.application.service.RouteTimetableRaptorPlanner.prefersStepFree;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class RaptorAccessTransitions {
	private static final Comparator<Candidate> CANDIDATE_ORDER = Comparator
		.comparingInt(Candidate::durationSeconds)
		.thenComparingInt(candidate -> Integer.bitCount(candidate.warningCodes()))
		.thenComparingInt(Candidate::distanceMeters)
		.thenComparing(candidate -> candidate.edgeId() == null ? "" : candidate.edgeId());
	private final int stationCount;
	private final int lineCount;
	private final long[] transferKeys;
	private final long[] explicitTransferKeys;
	/**
	 * #462: (역, 출발 노선)마다 정렬된 {@link #transferKeys}에서 그 접두사가 시작하는 칸. 칸 {@code p}의 범위는
	 * {@code [transferRangeStart[p], transferRangeStart[p + 1])}이고 그 안에서 도착 노선만 찾는다.
	 */
	private final int[] transferRangeStart;
	private final int[][] transferTransitions;
	private final int[] durationSeconds;
	private final int[] distanceMeters;
	private final int[] blockedProfiles;
	private final int[] warningProfiles;
	private final byte[] warningCodes;
	/** 계단 없음이 확정되지 않았으면 true다(계단 확정·미확정). */
	private final boolean[] includesStairs;
	private final byte[] stairAccess;
	private final String[] edgeIds;
	private final Map<String, int[]> edgeTransitions;
	private final String[] verificationStatuses;
	private final boolean[] outOfStation;
	private final List<OutOfStationFootpath> outOfStationFootpaths;
	/** #469: 전환마다 같은 환승(또는 같은 역 밖 보행)의 동선 후보 묶음. 컴파일 때 한 번 만든다. */
	private final int[][] transitionGroups;
	private final int unsupportedTransferCount;
	private RaptorAccessTransitions(
		int stationCount,
		int lineCount,
		long[] transferKeys,
		long[] explicitTransferKeys,
		int[][] transferTransitions,
		List<Candidate> candidates,
		boolean[] outOfStation,
		List<OutOfStationFootpath> outOfStationFootpaths,
		int unsupportedTransferCount
	) {
		this.stationCount = stationCount;
		this.lineCount = lineCount;
		this.transferKeys = transferKeys;
		this.explicitTransferKeys = explicitTransferKeys;
		this.transferRangeStart = new int[stationCount * lineCount + 1];
		for (long key : transferKeys) {
			transferRangeStart[(int) (key / lineCount) + 1] += 1;
		}
		for (int prefix = 0; prefix < stationCount * lineCount; prefix += 1) {
			transferRangeStart[prefix + 1] += transferRangeStart[prefix];
		}
		this.transferTransitions = transferTransitions;
		this.outOfStation = outOfStation;
		this.outOfStationFootpaths = outOfStationFootpaths;
		this.unsupportedTransferCount = unsupportedTransferCount;
		durationSeconds = new int[candidates.size()];
		distanceMeters = new int[candidates.size()];
		blockedProfiles = new int[candidates.size()];
		warningProfiles = new int[candidates.size()];
		warningCodes = new byte[candidates.size()];
		includesStairs = new boolean[candidates.size()];
		stairAccess = new byte[candidates.size()];
		edgeIds = new String[candidates.size()];
		verificationStatuses = new String[candidates.size()];
		Map<String, List<Integer>> edgeMap = new HashMap<>();
		for (int index = 0; index < candidates.size(); index += 1) {
			Candidate candidate = candidates.get(index);
			durationSeconds[index] = candidate.durationSeconds();
			distanceMeters[index] = candidate.distanceMeters();
			blockedProfiles[index] = candidate.blockedProfiles();
			warningProfiles[index] = candidate.warningProfiles();
			warningCodes[index] = candidate.warningCodes();
			includesStairs[index] = candidate.includesStairs();
			stairAccess[index] = candidate.stairAccess();
			edgeIds[index] = candidate.edgeId();
			verificationStatuses[index] = candidate.verificationStatus();
			String edgeId = candidate.edgeId();
			if (edgeId != null) {
				edgeMap.computeIfAbsent(edgeId, ignored -> new ArrayList<>()).add(index);
			}
		}
		Map<String, int[]> compiledEdgeTransitions = new HashMap<>();
		for (Map.Entry<String, List<Integer>> entry : edgeMap.entrySet()) {
			compiledEdgeTransitions.put(entry.getKey(), entry.getValue().stream().mapToInt(Integer::intValue).toArray());
		}
		this.edgeTransitions = Map.copyOf(compiledEdgeTransitions);
		this.transitionGroups = new int[candidates.size()][];
		Arrays.fill(transitionGroups, NO_TRANSITIONS);
		for (int[] group : transferTransitions) {
			for (int transition : group) {
				transitionGroups[transition] = group;
			}
		}
		for (OutOfStationFootpath footpath : outOfStationFootpaths) {
			int[] group = footpath.candidateTransitions();
			for (int transition : group) {
				transitionGroups[transition] = group;
			}
		}
	}

	int[] transitionGroup(int transition) {
		return transitionGroups[transition];
	}

	static RaptorAccessTransitions compile(
		RouteTimetable timetable,
		Map<String, Integer> stationIndex,
		Map<String, Integer> lineIndex
	) {
		int stationCount = stationIndex.size();
		int lineCount = lineIndex.size();
		Map<Long, List<Candidate>> transfers = new HashMap<>();
		Map<String, PathwayEdge> edges = new HashMap<>();
		Set<String> ambiguousEdgeIds = new HashSet<>();
		for (PathwayEdge edge : timetable.routeAccessData().pathwayEdges()) {
			indexEdge(edges, ambiguousEdgeIds, edge.id(), edge);
			indexEdge(edges, ambiguousEdgeIds, edge.legacyInternalRouteEdgeId(), edge);
		}
		Map<String, PathwayNode> nodes = new HashMap<>();
		for (PathwayNode node : timetable.routeAccessData().pathwayNodes()) {
			nodes.put(node.id(), node);
		}
		Map<EvidenceKey, List<RouteEdgeEvidence>> evidenceByIdentity = new HashMap<>();
		for (RouteEdgeEvidence evidence : timetable.routeAccessData().routeEdgeEvidence()) {
			PathwayEdge edge = edges.get(evidence.edgeId());
			evidenceByIdentity.computeIfAbsent(EvidenceKey.from(evidence, edge == null ? evidence.edgeId() : edge.id()),
				ignored -> new ArrayList<>())
				.add(evidence);
		}
		// #454: 진입·하차(ENTRY/EXIT) 간선은 번들에 남아 있어도 전환으로 만들지 않는다(하위 호환 무시).
		int unsupported = 0;
		List<List<Candidate>> outFootpathCandidates = new ArrayList<>();
		List<int[]> outFootpathEndpoints = new ArrayList<>();
		for (TransferRule rule : timetable.routeAccessData().transferRules()) {
			boolean outOfStation = "OUT_OF_STATION".equals(rule.transferType())
				|| !rule.fromStationId().equals(rule.toStationId());
			if (outOfStation) {
				unsupported += 1;
			}
			Integer fromStation = stationIndex.get(rule.fromStationId());
			Integer toStation = stationIndex.get(rule.toStationId());
			Integer fromLine = lineIndex.get(rule.fromLineId());
			Integer toLine = lineIndex.get(rule.toLineId());
			if (fromStation == null || toStation == null || fromLine == null || toLine == null) {
				continue;
			}
			List<Candidate> candidates;
			if (outOfStation) {
				candidates = new ArrayList<>();
				outFootpathCandidates.add(candidates);
				outFootpathEndpoints.add(new int[] {fromStation, fromLine, toStation, toLine});
			} else {
				long key = transferKey(fromStation, fromLine, toLine, lineCount);
				candidates = transfers.computeIfAbsent(key, ignored -> new ArrayList<>());
			}
			PathwayEdge normalEdge = ownedByRule(edges.get(rule.pathwayEdgeId()), rule, nodes);
			PathwayEdge strictEdge = ownedByRule(edges.get(rule.strictStepFreePathwayEdgeId()), rule, nodes);
			if (normalEdge == null && strictEdge == null && rule.minTransferSeconds() > 0) {
				// #469 F1: 동선이 없는 규칙은 계단 여부도 미확정이다.
				candidates.add(new Candidate(rule.minTransferSeconds(), TRANSFER_DISTANCE_METERS,
					STRICT_PROFILE_MASK, NON_STRICT_PROFILE_MASK, (byte) (WARNING_LOW_CONFIDENCE | WARNING_STAIRS),
					true, STAIR_ACCESS_UNCONFIRMED, null, "MISSING"));
			}
			if (normalEdge != null) {
				boolean strictCandidate = normalEdge.id().equals(rule.strictStepFreePathwayEdgeId());
				candidates.add(candidate(
					normalEdge,
					uniqueTransferEvidence(evidenceByIdentity, rule, normalEdge.id()),
					rule,
					Math.max(rule.minTransferSeconds(), normalEdge.durationSeconds()),
					strictCandidate
				));
			}
			if (strictEdge != null && (normalEdge == null || !strictEdge.id().equals(normalEdge.id()))) {
				candidates.add(candidate(
					strictEdge,
					uniqueTransferEvidence(evidenceByIdentity, rule, strictEdge.id()),
					rule,
					Math.max(rule.minTransferSeconds(), strictEdge.durationSeconds()),
					true
				));
			}
		}
		long[] explicitTransferKeys = transfers.keySet().stream().mapToLong(Long::longValue).sorted().toArray();
		boolean[][] served = new boolean[stationCount][lineCount];
		for (TransitStopTime stopTime : timetable.transitStopTimes()) {
			Integer station = stationIndex.get(stopTime.stationId());
			Integer line = lineIndex.get(stopTime.lineId());
			if (station != null && line != null) {
				served[station][line] = true;
			}
		}
		for (int station = 0; station < stationCount; station += 1) {
			for (int line = 0; line < lineCount; line += 1) {
				if (!served[station][line]) {
					continue;
				}
				for (int toLine = 0; toLine < lineCount; toLine += 1) {
					if (served[station][toLine]) {
						long key = transferKey(station, line, toLine, lineCount);
						List<Candidate> transferList = transfers.computeIfAbsent(key, ignored -> new ArrayList<>());
						addDefaultIfEmpty(
							transferList,
							TRANSFER_DURATION_SECONDS,
							TRANSFER_DISTANCE_METERS
						);
					}
				}
			}
		}
		List<Candidate> flattened = new ArrayList<>();
		// 출발·도착 승강장 경계(PLATFORM_BOUNDARY): 이동 없음, 경고·차단 없음, 간선 없음.
		flattened.add(new Candidate(0, 0, 0, 0, (byte) 0, false, STAIR_ACCESS_STEP_FREE, null, PLATFORM_BOUNDARY_STATUS));

		long[] transferKeys = transfers.keySet().stream().mapToLong(Long::longValue).sorted().toArray();
		int[][] transferIds = new int[transferKeys.length][];
		for (int k = 0; k < transferKeys.length; k += 1) {
			long key = transferKeys[k];
			List<Candidate> candidates = transfers.get(key);
			candidates.sort(CANDIDATE_ORDER);
			int[] ids = new int[candidates.size()];
			for (int index = 0; index < candidates.size(); index += 1) {
				ids[index] = flattened.size();
				flattened.add(candidates.get(index));
			}
			transferIds[k] = ids;
		}
		int inStationCount = flattened.size();

		List<OutOfStationFootpath> outOfStationFootpaths = new ArrayList<>();
		for (int index = 0; index < outFootpathCandidates.size(); index += 1) {
			List<Candidate> candidates = outFootpathCandidates.get(index);
			if (candidates.isEmpty()) {
				continue;
			}
			candidates.sort(CANDIDATE_ORDER);
			int[] ids = new int[candidates.size()];
			for (int c = 0; c < candidates.size(); c += 1) {
				ids[c] = flattened.size();
				flattened.add(candidates.get(c));
			}
			int[] ep = outFootpathEndpoints.get(index);
			outOfStationFootpaths.add(new OutOfStationFootpath(ep[0], ep[1], ep[2], ep[3], ids));
		}
		boolean[] outOfStation = new boolean[flattened.size()];
		for (int i = inStationCount; i < flattened.size(); i += 1) {
			outOfStation[i] = true;
		}
		return new RaptorAccessTransitions(
			stationCount, lineCount, transferKeys, explicitTransferKeys, transferIds, flattened, outOfStation, outOfStationFootpaths, unsupported);
	}
	private static void indexEdge(Map<String, PathwayEdge> edges, Set<String> ambiguous, String id, PathwayEdge edge) {
		if (id == null || id.isBlank() || ambiguous.contains(id)) {
			return;
		}
		PathwayEdge existing = edges.putIfAbsent(id, edge);
		if (existing != null && existing != edge) {
			edges.remove(id);
			ambiguous.add(id);
		}
	}
	private static PathwayEdge ownedByRule(PathwayEdge edge, TransferRule rule, Map<String, PathwayNode> nodes) {
		if (edge == null) {
			return null;
		}
		PathwayNode from = nodes.get(edge.fromNodeId()), to = nodes.get(edge.toNodeId());
		boolean forward = from != null && to != null && rule.fromStationId().equals(from.stationId())
			&& rule.toStationId().equals(to.stationId()) && rule.fromLineId().equals(from.lineId())
			&& rule.toLineId().equals(to.lineId());
		boolean reverse = edge.bidirectional() && from != null && to != null
			&& rule.fromStationId().equals(to.stationId()) && rule.toStationId().equals(from.stationId())
			&& rule.fromLineId().equals(to.lineId()) && rule.toLineId().equals(from.lineId());
		return forward || reverse ? edge : null;
	}
	private static Candidate candidate(
		PathwayEdge edge,
		RouteEdgeEvidence evidence,
		TransferRule rule,
		int durationSeconds,
		boolean strictCandidate
	) {
		boolean verified = evidence != null
			&& "VERIFIED".equals(evidence.verificationStatus())
			&& "VERIFIED".equals(edge.verificationStatus())
			&& "VERIFIED".equals(rule.verificationStatus());
		boolean trusted = evidence != null
			&& trustedProvenance(evidence.provenanceKind())
			&& trustedProvenance(edge.provenanceKind());
		boolean available = "AVAILABLE".equals(edge.accessibilityStatus());
		boolean unavailable = "UNAVAILABLE".equals(edge.accessibilityStatus())
			|| "UNDER_MAINTENANCE".equals(edge.accessibilityStatus());
		byte stairAccess = RouteTimetableRaptorPlanner.stairAccess(edge);
		boolean mayIncludeStairs = stairAccess != STAIR_ACCESS_STEP_FREE;
		boolean strictAllowed = strictCandidate
			&& verified
			&& trusted
			&& available
			&& edge.reliabilityScore() >= 80
			&& evidence.strictRouteEligible()
			&& !mayIncludeStairs;
		byte warnings = 0;
		if (!verified || !trusted || !available || edge.reliabilityScore() < 80
			|| evidence != null && !evidence.strictRouteEligible()) {
			warnings |= WARNING_LOW_CONFIDENCE;
		}
		if (mayIncludeStairs) {
			warnings |= WARNING_STAIRS;
		}
		if ("STALE".equals(edge.verificationStatus())
			|| evidence != null && "STALE".equals(evidence.verificationStatus())
			|| "STALE".equals(rule.verificationStatus())) {
			warnings |= WARNING_STALE;
		}
		String verificationStatus = combinedVerificationStatus(edge, evidence, rule);
		return new Candidate(
			durationSeconds,
			edge.distanceMeters(),
			unavailable ? STRICT_PROFILE_MASK | NON_STRICT_PROFILE_MASK
				: (strictAllowed ? 0 : STRICT_PROFILE_MASK),
			warnings == 0 ? 0 : NON_STRICT_PROFILE_MASK,
			warnings,
			mayIncludeStairs,
			stairAccess,
			edge.id(),
			verificationStatus
		);
	}

	private static boolean trustedProvenance(String provenance) {
		return "OFFICIAL_SOURCE".equals(provenance)
			|| "OPERATOR_CONFIRMED".equals(provenance)
			|| "FIELD_VERIFIED".equals(provenance);
	}
	private static String combinedVerificationStatus(
		PathwayEdge edge,
		RouteEdgeEvidence evidence,
		TransferRule rule
	) {
		if (evidence == null) {
			return "MISSING";
		}
		List<String> statuses = List.of(
			edge.verificationStatus(), evidence.verificationStatus(), rule.verificationStatus());
		if (statuses.contains("STALE")) {
			return "STALE";
		}
		if (statuses.contains("GENERATED")) {
			return "GENERATED";
		}
		if (statuses.contains("MISSING")) {
			return "MISSING";
		}
		return statuses.stream().allMatch("VERIFIED"::equals) ? "VERIFIED" : "UNKNOWN";
	}

	private static RouteEdgeEvidence uniqueTransferEvidence(
		Map<EvidenceKey, List<RouteEdgeEvidence>> evidenceByIdentity,
		TransferRule rule,
		String edgeId
	) {
		List<RouteEdgeEvidence> evidence = evidenceByIdentity.getOrDefault(
			new EvidenceKey(rule.toStationId(), rule.toLineId(), edgeId, TARGET_FACILITY_TRANSFER),
			List.of()
		);
		return evidence.size() == 1 ? evidence.getFirst() : null;
	}

	private static void addDefaultIfEmpty(List<Candidate> candidates, int durationSeconds, int distanceMeters) {
		if (candidates.isEmpty()) {
			candidates.add(new Candidate(
				durationSeconds,
				distanceMeters,
				STRICT_PROFILE_MASK,
				NON_STRICT_PROFILE_MASK,
				(byte) (WARNING_LOW_CONFIDENCE | WARNING_STAIRS),
				// #469 F1: 동선 근거가 없으면 계단 여부도 미확정이다.
				true,
				STAIR_ACCESS_UNCONFIRMED,
				null,
				"MISSING"
			));
		}
	}
	private static long transferKey(int station, int fromLine, int toLine, int lineCount) {
		return (((long) station) * lineCount + fromLine) * lineCount + toLine;
	}
	boolean hasExplicitTransferRule(int station, int fromLine, int toLine) {
		if (station < 0 || station >= stationCount || fromLine < 0 || fromLine >= lineCount || toLine < 0 || toLine >= lineCount) {
			return false;
		}
		return Arrays.binarySearch(explicitTransferKeys, transferKey(station, fromLine, toLine, lineCount)) >= 0;
	}
	int[] transitionIdsForEdge(String edgeId) {
		if (edgeId == null) {
			return NO_TRANSITIONS;
		}
		int[] ids = edgeTransitions.get(edgeId);
		return ids != null ? ids : NO_TRANSITIONS;
	}
	int transfer(
		int station, int fromLine, int toLine, int profileBit, boolean ignoreBlocked, boolean requireVerifiedDistance, RealtimeOverlay realtimeOverlay
	) {
		return select(transferCandidates(station, fromLine, toLine), profileBit,
			ignoreBlocked, requireVerifiedDistance, requireVerifiedDistance, realtimeOverlay);
	}
	int select(
		int[] candidates,
		int profileBit,
		boolean ignoreBlocked,
		boolean requireVerified,
		boolean requireMeasurement,
		RealtimeOverlay realtimeOverlay
	) {
		RealtimeOverlay overlay = realtimeOverlay != null ? realtimeOverlay : RealtimeOverlay.empty();
		if (requireVerified) {
			int selected = -1;
			for (int transition : candidates) {
				if (overlay.isTransitionBlocked(transition)) {
					continue;
				}
				if ((ignoreBlocked || (blockedProfiles[transition] & profileBit) == 0)
					&& (!requireMeasurement || hasMeasurement(transition))
					&& "VERIFIED".equals(verificationStatuses[transition])
					&& (warningCodes[transition] & (WARNING_LOW_CONFIDENCE | WARNING_STALE)) == 0
					&& (selected < 0 || isPreferredVerifiedTransition(transition, selected, profileBit))) {
					selected = transition;
				}
			}
			return selected;
		}
		for (int transition : candidates) {
			if (overlay.isTransitionBlocked(transition)) {
				continue;
			}
			if (ignoreBlocked || (blockedProfiles[transition] & profileBit) == 0) {
				return transition;
			}
		}
		return -1;
	}
	/**
	 * 검증 환승의 근거 측정값이 있는지. 공식 거리가 있거나, 거리 없이 공식 실측 소요시간만 있는 경우다
	 * (#454·data#876, 서울교통공사 15098252). 둘 다 없으면 시간을 계산할 근거가 없어 쓰지 않는다.
	 */
	private boolean hasMeasurement(int transition) {
		return distanceMeters[transition] > 0 || durationSeconds[transition] > 0;
	}
	private boolean isPreferredVerifiedTransition(int candidate, int selected, int profileBit) {
		boolean preferStepFree = prefersStepFree(profileBit);
		boolean candidateHasStairs = (warningCodes[candidate] & WARNING_STAIRS) != 0;
		boolean selectedHasStairs = (warningCodes[selected] & WARNING_STAIRS) != 0;
		if (preferStepFree && candidateHasStairs != selectedHasStairs) {
			return !candidateHasStairs;
		}
		return distanceMeters[candidate] < distanceMeters[selected];
	}
	int durationSeconds(int transition) {
		return durationSeconds[transition];
	}
	int distanceMeters(int transition) {
		return distanceMeters[transition];
	}
	String verificationStatus(int transition) {
		return verificationStatuses[transition];
	}
	byte warningCodes(int transition, int profileBit, boolean ignoreBlocked) {
		return ignoreBlocked || (warningProfiles[transition] & profileBit) != 0 ? warningCodes[transition] : 0;
	}
	boolean includesStairs(int transition) {
		return includesStairs[transition];
	}
	byte stairAccess(int transition) {
		return stairAccess[transition];
	}
	boolean verified(int transition) {
		return "VERIFIED".equals(verificationStatuses[transition])
			&& (warningCodes[transition] & (WARNING_LOW_CONFIDENCE | WARNING_STALE)) == 0;
	}
	boolean isOutOfStation(int transition) {
		return outOfStation[transition];
	}
	List<OutOfStationFootpath> outOfStationFootpaths() {
		return outOfStationFootpaths;
	}
	int select(int[] candidates, int profileBit, boolean ignoreBlocked, boolean requireVerifiedDistance) {
		return select(candidates, profileBit, ignoreBlocked, requireVerifiedDistance, requireVerifiedDistance, null);
	}
	int allocatedTransferSlotCount() {
		return transferKeys.length;
	}
	int[] transferCandidates(int station, int fromLine, int toLine) {
		if (station < 0 || station >= stationCount || fromLine < 0 || fromLine >= lineCount || toLine < 0 || toLine >= lineCount) {
			return NO_TRANSITIONS;
		}
		long key = transferKey(station, fromLine, toLine, lineCount);
		int prefix = station * lineCount + fromLine;
		for (int index = transferRangeStart[prefix]; index < transferRangeStart[prefix + 1]; index += 1) {
			if (transferKeys[index] == key) {
				return transferTransitions[index];
			}
		}
		return NO_TRANSITIONS;
	}
	boolean isEligible(
		int transition, int profileBit, boolean ignoreBlocked, boolean requireVerifiedDistance, boolean requireMeasurement
	) {
		if (transition < 0 || transition >= blockedProfiles.length) {
			return false;
		}
		if (!ignoreBlocked && (blockedProfiles[transition] & profileBit) != 0) {
			return false;
		}
		if (requireVerifiedDistance) {
			if (requireMeasurement && !hasMeasurement(transition)) {
				return false;
			}
			if (!"VERIFIED".equals(verificationStatuses[transition])) {
				return false;
			}
			if ((warningCodes[transition] & (WARNING_LOW_CONFIDENCE | WARNING_STALE)) != 0) {
				return false;
			}
		}
		return true;
	}
	int unsupportedTransferCount() {
		return unsupportedTransferCount;
	}
	private record Candidate(
		int durationSeconds,
		int distanceMeters,
		int blockedProfiles,
		int warningProfiles,
		byte warningCodes,
		boolean includesStairs,
		byte stairAccess,
		String edgeId,
		String verificationStatus
	) {
	}
	private record EvidenceKey(String stationId, String lineId, String edgeId, String edgeType) {
		private static EvidenceKey from(RouteEdgeEvidence evidence, String edgeId) {
			return new EvidenceKey(
				evidence.stationId(), evidence.lineId(), edgeId, evidence.edgeType());
		}
	}
}
