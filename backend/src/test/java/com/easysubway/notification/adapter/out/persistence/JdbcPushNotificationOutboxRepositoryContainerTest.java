package com.easysubway.notification.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import com.easysubway.notification.domain.DevicePlatform;
import com.easysubway.notification.domain.PushNotification;
import com.easysubway.notification.domain.PushNotificationStatus;
import com.easysubway.notification.domain.PushNotificationType;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Properties;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

@Testcontainers
@DisplayName("PostgreSQL 푸시 알림 outbox 저장소")
class JdbcPushNotificationOutboxRepositoryContainerTest {

	@Container
	private static final PostgreSQLContainer<?> POSTGRES =
		new PostgreSQLContainer<>(DockerImageName.parse("postgres:16-alpine"));

	@Test
	@DisplayName("idempotent 대기 알림 저장은 같은 트랜잭션 안에서 중복 키 예외 없이 기존 알림을 반환한다")
	void savePendingPushNotificationIfAbsentDoesNotAbortPostgresqlTransaction() {
		var dataSource = new DriverManagerDataSource(
			POSTGRES.getJdbcUrl(),
			POSTGRES.getUsername(),
			POSTGRES.getPassword()
		);
		Flyway.configure()
			.configuration(java.util.Map.of("flyway.postgresql.transactional.lock", "false"))
			.dataSource(dataSource)
			.locations("classpath:db/migration/postgresql")
			.load()
			.migrate();
		var jdbcTemplate = new JdbcTemplate(dataSource);
		var repository = new JdbcPushNotificationOutboxRepository(jdbcTemplate);
		var transactionTemplate = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
		var pendingNotification = notification("push-postgres-idempotent", PushNotificationStatus.PENDING);
		var sentNotification = notification("push-postgres-idempotent", PushNotificationStatus.SENT);
		repository.savePushNotification(sentNotification);

		PushNotification savedNotification = transactionTemplate.execute(status -> {
			PushNotification existingNotification =
				repository.savePendingPushNotificationIfAbsent(pendingNotification);
			Integer count = jdbcTemplate.queryForObject(
				"SELECT COUNT(*) FROM push_notification_outbox WHERE notification_id = ?",
				Integer.class,
				pendingNotification.notificationId()
			);
			assertThat(count).isEqualTo(1);
			return existingNotification;
		});

		assertThat(savedNotification).isEqualTo(sentNotification);
		assertThat(repository.loadPushNotifications("anonymous-user-postgres"))
			.containsExactly(sentNotification);
	}

	@Test
	@DisplayName("PostgreSQL reWriteBatchedInserts=true 배치 저장은 SUCCESS_NO_INFO(-2) 반환 시 500건 청크로 재조회한다")
	void savePendingPushNotificationsIfAbsentChunksReloadUnderPostgresqlReWriteBatchedInserts() {
		var dataSource = new DriverManagerDataSource(
			POSTGRES.getJdbcUrl(),
			POSTGRES.getUsername(),
			POSTGRES.getPassword()
		);
		var properties = new Properties();
		properties.setProperty("reWriteBatchedInserts", "true");
		dataSource.setConnectionProperties(properties);
		Flyway.configure()
			.configuration(java.util.Map.of("flyway.postgresql.transactional.lock", "false"))
			.dataSource(dataSource)
			.locations("classpath:db/migration/postgresql")
			.load()
			.migrate();

		List<int[]> observedBatchCounts = new ArrayList<>();
		List<Integer> observedInPlaceholderCounts = new ArrayList<>();
		var recordingJdbcTemplate = new JdbcTemplate(dataSource) {
			@Override
			public int[] batchUpdate(String sql, List<Object[]> batchArgs) {
				int[] counts = super.batchUpdate(sql, batchArgs);
				observedBatchCounts.add(counts);
				return counts;
			}

			@Override
			public <T> List<T> query(String sql, RowMapper<T> rowMapper, Object... args) {
				if (sql.contains("WHERE notification_id IN (")) {
					observedInPlaceholderCounts.add(args.length);
				}
				return super.query(sql, rowMapper, args);
			}
		};
		var repository = new JdbcPushNotificationOutboxRepository(recordingJdbcTemplate);

		var alreadySent = notification("push-pg-batch-0", PushNotificationStatus.SENT);
		repository.savePushNotification(alreadySent);

		List<PushNotification> batch = new ArrayList<>(505);
		for (int index = 0; index < 505; index++) {
			batch.add(notification("push-pg-batch-" + index, PushNotificationStatus.PENDING));
		}

		List<PushNotification> resolved = repository.savePendingPushNotificationsIfAbsent(batch);

		// pgjdbc reWriteBatchedInserts=true는 2의 거듭제곱 단위로 묶는다(500=128*3+64+32+16+4 -> 전원 -2, 5=4+1 -> 앞 4건 -2·마지막 1건 1).
		assertThat(observedBatchCounts).hasSize(2);
		assertThat(observedBatchCounts.getFirst()).hasSize(500).containsOnly(Statement.SUCCESS_NO_INFO);
		assertThat(observedBatchCounts.getLast()).containsExactly(
			Statement.SUCCESS_NO_INFO,
			Statement.SUCCESS_NO_INFO,
			Statement.SUCCESS_NO_INFO,
			Statement.SUCCESS_NO_INFO,
			1
		);
		assertThat(observedInPlaceholderCounts).containsExactly(500, 4);
		assertThat(resolved).hasSize(505);
		assertThat(resolved.getFirst()).isEqualTo(alreadySent);
		assertThat(resolved.get(503).notificationId()).isEqualTo("push-pg-batch-503");
		assertThat(resolved.get(503).status()).isEqualTo(PushNotificationStatus.PENDING);
		assertThat(resolved.getLast().notificationId()).isEqualTo("push-pg-batch-504");
		assertThat(resolved.getLast().status()).isEqualTo(PushNotificationStatus.PENDING);

		observedInPlaceholderCounts.clear();
		assertThat(repository.loadPushNotificationsByIds(Arrays.asList(null, "push-pg-batch-0", "push-pg-batch-0", null)))
			.containsExactly(alreadySent);
		assertThat(observedInPlaceholderCounts).containsExactly(1);
	}

	private PushNotification notification(String notificationId, PushNotificationStatus status) {
		return new PushNotification(
			notificationId,
			"anonymous-user-postgres",
			DevicePlatform.ANDROID,
			"device-token-" + notificationId,
			PushNotificationType.REPORT_STATUS,
			"신고 처리 결과",
			"제보해 주신 신고가 확인되어 시설 정보에 반영되었습니다.",
			status,
			LocalDateTime.of(2026, 6, 19, 19, 40)
		);
	}
}
