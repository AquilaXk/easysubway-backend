package com.easysubway.route.application.service;

import com.easysubway.journey.application.JourneyProfileRaptorPort;
import com.easysubway.journey.application.JourneyRaptorPruningInventoryV1;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/** Request-local observations only; dominance counts include both rejected and evicted labels. */
final class JourneyProfilePruningObservationAccumulator {
	private final String requestId;
	private final JourneyRaptorPruningInventoryV1.AlgorithmSemanticIdentity algorithmIdentity;
	/** 규칙별 횟수. 가지치기마다 부르므로 박싱 없이 칸 하나짜리 배열을 고친다(#462). */
	private final Map<String, long[]> counts = new HashMap<>();
	private long workConsumed;
	private long peakStateLabels;
	private long peakDestinationLabels;
	private long reservedProfileBreakpoints;

	JourneyProfilePruningObservationAccumulator(
		String requestId,
		JourneyRaptorPruningInventoryV1.AlgorithmSemanticIdentity algorithmIdentity
	) {
		this.requestId = Objects.requireNonNull(requestId, "requestId");
		this.algorithmIdentity = Objects.requireNonNull(algorithmIdentity, "algorithmIdentity");
		JourneyRaptorPruningInventoryV1.activeRuleIds(algorithmIdentity).forEach(rule -> counts.put(rule, new long[1]));
	}

	void increment(String ruleId) {
		long[] count = counts.get(ruleId);
		if (count == null) throw new IllegalArgumentException("inactive pruning rule: " + ruleId);
		count[0] = Math.addExact(count[0], 1L);
	}

	void consumeWork() {
		workConsumed = Math.addExact(workConsumed, 1L);
	}

	void observeStateLabels(int labels) {
		peakStateLabels = Math.max(peakStateLabels, labels);
	}

	void observeDestinationLabels(int labels) {
		peakDestinationLabels = Math.max(peakDestinationLabels, labels);
	}

	void reserveProfileBreakpoints(int additional) {
		reservedProfileBreakpoints = Math.addExact(reservedProfileBreakpoints, additional);
	}

	JourneyRaptorPruningInventoryV1.CountSnapshot snapshot() {
		Map<String, Long> snapshot = new LinkedHashMap<>();
		counts.forEach((rule, count) -> snapshot.put(rule, count[0]));
		return new JourneyRaptorPruningInventoryV1.CountSnapshot(requestId, algorithmIdentity, snapshot);
	}

	JourneyProfileRaptorPort.PlanningMetrics planningMetrics() {
		return new JourneyProfileRaptorPort.PlanningMetrics(
			workConsumed, peakStateLabels, peakDestinationLabels, reservedProfileBreakpoints);
	}
}
