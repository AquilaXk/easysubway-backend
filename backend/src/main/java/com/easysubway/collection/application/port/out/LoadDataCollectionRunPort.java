package com.easysubway.collection.application.port.out;

import com.easysubway.collection.domain.DataCollectionRun;
import com.easysubway.collection.domain.DataCollectionSource;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

public interface LoadDataCollectionRunPort {

	Optional<DataCollectionRun> loadRun(String runId);

	Optional<DataCollectionRun> loadLatestCompletedRun(DataCollectionSource source);

	Optional<DataCollectionRun> loadRunningRun(DataCollectionSource source);

	default Set<DataCollectionSource> loadRunningSources() {
		Set<DataCollectionSource> running = EnumSet.noneOf(DataCollectionSource.class);
		for (DataCollectionSource source : DataCollectionSource.values()) {
			if (loadRunningRun(source).isPresent()) {
				running.add(source);
			}
		}
		return Set.copyOf(running);
	}

	List<DataCollectionRun> loadRecentRuns(int limit);

	List<DataCollectionRun> loadRecentRuns(int limit, int offset);
}
