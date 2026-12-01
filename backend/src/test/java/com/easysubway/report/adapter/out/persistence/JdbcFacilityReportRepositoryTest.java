package com.easysubway.report.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import com.easysubway.report.application.port.in.FacilityReportListQuery;
import com.easysubway.report.application.port.in.FacilityReportPageRequest;
import com.easysubway.report.domain.FacilityReport;
import com.easysubway.report.domain.FacilityReportStatus;
import com.easysubway.report.domain.FacilityReportSummary;
import com.easysubway.report.domain.FacilityReportType;
import com.easysubway.report.domain.ReportProcessingTimeSummary;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

@DisplayName("JDBC 시설 신고 저장소")
class JdbcFacilityReportRepositoryTest {

	private JdbcFacilityReportRepository repository;
	private JdbcTemplate jdbcTemplate;

	@BeforeEach
	void setUp() {
		var dataSource = new DriverManagerDataSource(
			"jdbc:h2:mem:facility-reports;MODE=PostgreSQL;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE",
			"sa",
			""
		);
		jdbcTemplate = new JdbcTemplate(dataSource);
		jdbcTemplate.execute("DROP TABLE IF EXISTS facility_reports");
		jdbcTemplate.execute("""
			CREATE TABLE facility_reports (
				report_id VARCHAR(120) NOT NULL PRIMARY KEY,
				public_receipt_code VARCHAR(16) NOT NULL UNIQUE,
				user_id VARCHAR(120) NOT NULL,
				station_id VARCHAR(120) NOT NULL,
				facility_id VARCHAR(120) NOT NULL,
				report_type VARCHAR(40) NOT NULL,
				description VARCHAR(1000),
				photo_file_name VARCHAR(255),
				photo_content_type VARCHAR(80),
				photo_object_key VARCHAR(255),
				photo_thumbnail_object_key VARCHAR(255),
				photo_sha256 CHAR(64),
				photo_size_bytes BIGINT,
				latitude DECIMAL(10, 7),
				longitude DECIMAL(10, 7),
				duplicate_of_report_id VARCHAR(120),
				status VARCHAR(40) NOT NULL,
				created_at TIMESTAMP NOT NULL,
				reviewed_at TIMESTAMP,
				reviewed_by VARCHAR(120),
				client_submission_id VARCHAR(120),
				receipt_token_hash CHAR(64),
				CONSTRAINT ux_facility_reports_client_submission UNIQUE (client_submission_id),
				CONSTRAINT fk_facility_reports_duplicate
					FOREIGN KEY (duplicate_of_report_id) REFERENCES facility_reports(report_id)
					ON DELETE SET NULL ON UPDATE CASCADE,
				CONSTRAINT chk_facility_reports_report_type
					CHECK (report_type IN ('BROKEN', 'UNDER_CONSTRUCTION', 'CLOSED', 'LOCATION_WRONG', 'INFORMATION_WRONG', 'RECOVERED')),
				CONSTRAINT chk_facility_reports_status
					CHECK (status IN ('SUBMITTED', 'DUPLICATE', 'UNDER_REVIEW', 'ACCEPTED', 'REJECTED', 'RESOLVED'))
			)
			""");
		repository = new JdbcFacilityReportRepository(jdbcTemplate);
	}

	@Test
	@DisplayName("시설 신고를 저장하고 신고 식별자로 조회한다")
	void saveFacilityReportAndLoadByReportId() {
		var report = submittedReport("report-1", "anonymous-user-1", 9);

		repository.saveReport(report);

		assertThat(repository.loadReport("report-1")).contains(report);
	}

	@Test
	@DisplayName("시설 신고 목록은 생성 시각 최신순과 신고 식별자 순서로 조회한다")
	void loadReportsOrdersByCreatedAtDescAndReportId() {
		var olderReport = submittedReport("report-2", "anonymous-user-1", 8);
		var sameTimeSecondReport = submittedReport("report-3", "anonymous-user-2", 9);
		var sameTimeFirstReport = submittedReport("report-1", "anonymous-user-3", 9);
		repository.saveReport(olderReport);
		repository.saveReport(sameTimeSecondReport);
		repository.saveReport(sameTimeFirstReport);

		assertThat(repository.loadReports())
			.containsExactly(sameTimeFirstReport, sameTimeSecondReport, olderReport);
	}

	@Test
	@DisplayName("사용자 신고 summary 목록은 사용자와 page 범위로 제한한다")
	void loadUserReportSummariesReturnsRequestedUserPage() {
		var olderReport = submittedReport("report-1", "anonymous-user-1", 8);
		var middleReport = submittedReport("report-2", "anonymous-user-1", 9);
		var newerReport = submittedReport("report-3", "anonymous-user-1", 10);
		var otherUserReport = submittedReport("report-4", "anonymous-user-2", 11);
		repository.saveReport(olderReport);
		repository.saveReport(middleReport);
		repository.saveReport(newerReport);
		repository.saveReport(otherUserReport);

		var page = repository.loadUserReportSummaries(
			"anonymous-user-1",
			new FacilityReportPageRequest(0, 2)
		);

		assertThat(page.items())
			.extracting("id")
			.containsExactly(newerReport.id(), middleReport.id());
		assertThat(page.hasNext()).isTrue();
	}

	@Test
	@DisplayName("관리자 신고 summary 목록은 상태와 page 범위로 제한한다")
	void loadReportSummariesReturnsStatusPage() {
		var originalReport = submittedReport("report-0", "anonymous-user-0", 7);
		var firstSubmittedReport = submittedReport("report-1", "anonymous-user-1", 8);
		var secondSubmittedReport = submittedReport("report-2", "anonymous-user-2", 9);
		var reviewedReport = reviewedReport("report-3");
		repository.saveReport(originalReport);
		repository.saveReport(firstSubmittedReport);
		repository.saveReport(secondSubmittedReport);
		repository.saveReport(reviewedReport);

		var page = repository.loadReportSummaries(
			FacilityReportStatus.SUBMITTED,
			new FacilityReportPageRequest(0, 1)
		);

		assertThat(page.items())
			.extracting("id")
			.containsExactly(secondSubmittedReport.id());
		assertThat(page.hasNext()).isTrue();
		assertThat(page.items().getFirst().hasPhoto()).isTrue();
	}

	@Test
	@DisplayName("시설 신고 상태별 집계는 상태와 개수만 조회한다")
	void loadReportStatusCountsAggregatesByStatus() {
		repository.saveReport(submittedReport("report-0", "anonymous-user-0", 8));
		repository.saveReport(submittedReport("report-1", "anonymous-user-1", 9));
		repository.saveReport(submittedReport("report-2", "anonymous-user-2", 10));
		repository.saveReport(reviewedReport("report-3"));

		assertThat(repository.loadReportStatusCounts())
			.containsExactlyInAnyOrderEntriesOf(Map.of(
				FacilityReportStatus.SUBMITTED, 3L,
				FacilityReportStatus.DUPLICATE, 1L
			));
	}

	@Test
	@DisplayName("시설 신고 저장소는 반복 고장 신고 시설을 집계한다")
	void loadRepeatedBrokenReportFacilitiesAggregatesBrokenReportsByFacility() {
		repository.saveReport(submittedReport("report-1", "anonymous-user-1", 9));
		repository.saveReport(submittedReport("report-2", "anonymous-user-2", 10));
		repository.saveReport(new FacilityReport(
			"report-3",
			"anonymous-user-3",
			"station-sangnoksu",
			"facility-elevator-1",
			FacilityReportType.INFORMATION_WRONG,
			"시설 정보가 다릅니다.",
			null,
			null,
			null,
			null,
			null,
			null,
			FacilityReportStatus.SUBMITTED,
			LocalDateTime.of(2026, 6, 17, 11, 0),
			null,
			null
		));

		assertThat(repository.loadRepeatedBrokenReportFacilities())
			.extracting("stationId", "facilityId", "reportCount")
			.containsExactly(tuple("station-sangnoksu", "facility-elevator-1", 2L));
	}

	@Test
	@DisplayName("이미 저장된 시설 신고는 검수 상태와 중복 신고 정보를 갱신한다")
	void saveReportUpdatesExistingReport() {
		repository.saveReport(submittedReport("report-0", "anonymous-user-2", 8));
		repository.saveReport(submittedReport("report-1", "anonymous-user-1", 9));
		var reviewedReport = reviewedReport("report-1");

		repository.saveReport(reviewedReport);

		assertThat(repository.loadReport("report-1")).contains(reviewedReport);
	}

	@Test
	@DisplayName("이미 저장된 시설 신고는 처리 결과 확인 완료 상태로 갱신된다")
	void saveReportUpdatesExistingReportToResolvedStatus() {
		var submittedReport = submittedReport("report-1", "anonymous-user-1", 9);
		var confirmedReport = new FacilityReport(
			"report-1",
			"anonymous-user-1",
			"station-sangnoksu",
			"facility-elevator-1",
			FacilityReportType.BROKEN,
			"엘리베이터가 멈춰 있습니다.",
			"elevator.jpg",
			"image/jpeg",
			"aW1hZ2UtYnl0ZXM=",
			new BigDecimal("37.3123450"),
			new BigDecimal("126.9876540"),
			null,
			FacilityReportStatus.RESOLVED,
			LocalDateTime.of(2026, 6, 17, 9, 0),
			LocalDateTime.of(2026, 6, 17, 10, 0),
			"admin-user"
		);
		repository.saveReport(submittedReport);

		repository.saveReport(confirmedReport);

		assertThat(repository.loadReport("report-1")).contains(confirmedReport);
	}

	@Test
	@DisplayName("이미 저장된 시설 신고 갱신은 최초 생성 시각을 유지한다")
	void saveReportKeepsOriginalCreatedAtWhenUpdatingExistingReport() {
		var originalReport = submittedReport("report-1", "anonymous-user-1", 9);
		var updatedReport = new FacilityReport(
			"report-1",
			"anonymous-user-1",
			"station-sangnoksu",
			"facility-elevator-1",
			FacilityReportType.BROKEN,
			"엘리베이터가 다시 움직이지 않습니다.",
			"elevator-updated.jpg",
			"image/jpeg",
			"dXBkYXRlZC1pbWFnZQ==",
			new BigDecimal("37.3123450"),
			new BigDecimal("126.9876540"),
			null,
			FacilityReportStatus.UNDER_REVIEW,
			LocalDateTime.of(2026, 6, 17, 11, 0),
			LocalDateTime.of(2026, 6, 17, 11, 10),
			"admin-user"
		);
		repository.saveReport(originalReport);

		repository.saveReport(updatedReport);

		FacilityReport savedReport = repository.loadReport("report-1").orElseThrow();
		assertThat(savedReport.createdAt()).isEqualTo(originalReport.createdAt());
		assertThat(savedReport.status()).isEqualTo(FacilityReportStatus.UNDER_REVIEW);
		assertThat(savedReport.reviewedAt()).isEqualTo(updatedReport.reviewedAt());
	}

	@Test
	@DisplayName("검수 저장은 기대 상태와 일치할 때만 신고 상태를 바꾼다")
	void saveReviewedReportIfStatusUpdatesOnlyWhenExpectedStatusMatches() {
		var submittedReport = submittedReport("report-1", "anonymous-user-1", 9);
		var reviewedReport = new FacilityReport(
			"report-1",
			"anonymous-user-1",
			"station-sangnoksu",
			"facility-elevator-1",
			FacilityReportType.BROKEN,
			"엘리베이터가 멈춰 있습니다.",
			"elevator.jpg",
			"image/jpeg",
			"aW1hZ2UtYnl0ZXM=",
			new BigDecimal("37.3123450"),
			new BigDecimal("126.9876540"),
			null,
			FacilityReportStatus.ACCEPTED,
			LocalDateTime.of(2026, 6, 17, 9, 0),
			LocalDateTime.of(2026, 6, 17, 10, 0),
			"admin-user"
		);
		repository.saveReport(submittedReport);

		var savedReport = repository.saveReviewedReportIfStatus(reviewedReport, FacilityReportStatus.SUBMITTED);
		var repeatedSave = repository.saveReviewedReportIfStatus(reviewedReport, FacilityReportStatus.SUBMITTED);

		assertThat(savedReport).contains(reviewedReport);
		assertThat(repeatedSave).isEmpty();
		assertThat(repository.loadReport("report-1")).contains(reviewedReport);
	}

	@Test
	@DisplayName("사용자 데이터 삭제 요청은 미검수 신고 본문과 사진과 위치를 익명화한다")
	void anonymizeFacilityReportsByUserIdClearsSubmittedReportPersonalData() {
		var targetReport = submittedReport("report-1", "anonymous-user-1", 9);
		var otherUserReport = submittedReport("report-2", "anonymous-user-2", 10);
		repository.saveReport(targetReport);
		repository.saveReport(otherUserReport);

		int anonymizedCount = repository.anonymizeFacilityReportsByUserId("anonymous-user-1");
		int anonymizedAgainCount = repository.anonymizeFacilityReportsByUserId("anonymous-user-1");

		assertThat(anonymizedCount).isEqualTo(1);
		assertThat(anonymizedAgainCount).isZero();
		assertThat(repository.loadReport("report-1")).contains(new FacilityReport(
			"report-1",
			FacilityReport.ANONYMIZED_USER_ID,
			targetReport.stationId(),
			targetReport.facilityId(),
			targetReport.reportType(),
			"사용자 데이터 삭제로 신고 내용이 삭제되었습니다.",
			null,
			null,
			null,
			null,
			null,
			targetReport.duplicateOfReportId(),
			targetReport.status(),
			targetReport.createdAt(),
			targetReport.reviewedAt(),
			targetReport.reviewedBy()
		));
		assertThat(repository.loadReport("report-2")).contains(otherUserReport);
	}

	@Test
	@DisplayName("사용자 데이터 삭제는 사진 객체 삭제 실패를 성공으로 숨기지 않고 재시도할 수 있다")
	void anonymizeFacilityReportsByUserIdPropagatesPhotoDeletionFailure() {
		var targetReport = submittedReport("report-1", "anonymous-user-1", 9);
		repository.saveReport(targetReport);
		repository = new JdbcFacilityReportRepository(jdbcTemplate, objectKey -> {
			throw new IllegalStateException("object storage unavailable");
		});

		assertThatThrownBy(() -> repository.anonymizeFacilityReportsByUserId("anonymous-user-1"))
			.isInstanceOf(IllegalStateException.class)
			.hasMessage("object storage unavailable");
		FacilityReport pendingDeletion = repository.loadReport(targetReport.id()).orElseThrow();
		assertThat(pendingDeletion.userId()).isEqualTo(FacilityReport.ANONYMIZED_USER_ID);
		assertThat(pendingDeletion.description())
			.isEqualTo("사용자 데이터 삭제로 신고 내용이 삭제되었습니다.");
		assertThat(pendingDeletion.photoObjectKey()).isEqualTo(targetReport.photoObjectKey());
		assertThat(pendingDeletion.latitude()).isNull();
		assertThat(pendingDeletion.receiptTokenHash()).isNull();

		var deletedPhotoObjectKeys = new ArrayList<String>();
		repository = new JdbcFacilityReportRepository(jdbcTemplate, deletedPhotoObjectKeys::add);
		assertThat(repository.purgePersonalDataCreatedBefore(
			LocalDateTime.of(2026, 6, 17, 10, 0)
		)).isZero();
		assertThat(deletedPhotoObjectKeys).containsExactly(targetReport.photoObjectKey());
		assertThat(repository.loadReport(targetReport.id()).orElseThrow().photoObjectKey()).isNull();
	}

	@Test
	@DisplayName("사용자 데이터 삭제는 일부 사진 삭제 후 실패해도 완료한 키와 남은 재시도 키를 구분한다")
	void anonymizeFacilityReportsByUserIdPersistsPartialPhotoDeletionProgress() {
		var firstReport = submittedReport("report-1", "anonymous-user-1", 8);
		var secondReport = submittedReport("report-2", "anonymous-user-1", 9);
		repository.saveReport(firstReport);
		repository.saveReport(secondReport);
		String firstObjectKey = "facility-reports/report-1/original.jpg";
		String secondObjectKey = "facility-reports/report-2/original.jpg";
		jdbcTemplate.update(
			"UPDATE facility_reports SET photo_object_key = ? WHERE report_id = ?",
			firstObjectKey,
			firstReport.id()
		);
		jdbcTemplate.update(
			"UPDATE facility_reports SET photo_object_key = ? WHERE report_id = ?",
			secondObjectKey,
			secondReport.id()
		);
		var deletedPhotoObjectKeys = new ArrayList<String>();
		repository = new JdbcFacilityReportRepository(jdbcTemplate, objectKey -> {
			if (objectKey.equals(secondObjectKey)) {
				throw new IllegalStateException("object storage unavailable");
			}
			deletedPhotoObjectKeys.add(objectKey);
		});

		assertThatThrownBy(() -> repository.anonymizeFacilityReportsByUserId("anonymous-user-1"))
			.isInstanceOf(IllegalStateException.class)
			.hasMessage("object storage unavailable");

		assertThat(deletedPhotoObjectKeys).containsExactly(firstObjectKey);
		FacilityReport firstAnonymized = repository.loadReport(firstReport.id()).orElseThrow();
		FacilityReport secondPending = repository.loadReport(secondReport.id()).orElseThrow();
		assertThat(firstAnonymized.userId()).isEqualTo(FacilityReport.ANONYMIZED_USER_ID);
		assertThat(firstAnonymized.photoObjectKey()).isNull();
		assertThat(secondPending.userId()).isEqualTo(FacilityReport.ANONYMIZED_USER_ID);
		assertThat(secondPending.photoObjectKey()).isEqualTo(secondObjectKey);
	}

	@Test
	@DisplayName("사용자 데이터 삭제는 다른 사용자의 과거 사진 삭제 backlog를 동기 재시도하지 않는다")
	void anonymizeFacilityReportsByUserIdDeletesOnlyTargetUserPhotoObjects() {
		var targetReport = submittedReport("report-target", "anonymous-user-1", 8);
		var backlogReport = submittedReport("report-backlog", "anonymous-user-2", 8);
		repository.saveReport(targetReport);
		repository.saveReport(backlogReport);
		jdbcTemplate.update(
			"UPDATE facility_reports SET user_id = ? WHERE report_id = ?",
			FacilityReport.ANONYMIZED_USER_ID,
			backlogReport.id()
		);
		var deletedPhotoObjectKeys = new ArrayList<String>();
		repository = new JdbcFacilityReportRepository(jdbcTemplate, deletedPhotoObjectKeys::add);

		repository.anonymizeFacilityReportsByUserId("anonymous-user-1");

		assertThat(deletedPhotoObjectKeys).containsExactly(targetReport.photoObjectKey());
		assertThat(repository.loadReport(backlogReport.id()).orElseThrow().photoObjectKey())
			.isEqualTo(backlogReport.photoObjectKey());
	}

	@Test
	@DisplayName("처리시간 SQL은 방언별 표현식을 제공하고 기준 시각 이후 신고 건수를 집계한다")
	void processingTimeSqlCoversDialectsAndCountReportsCreatedSince() {
		assertThat(JdbcFacilityReportRepository.processingTimeSummarySql(JdbcFacilityReportRepository.DatabaseDialect.H2))
			.contains("DATEDIFF('MICROSECOND'");
		assertThat(JdbcFacilityReportRepository.processingTimeSummarySql(JdbcFacilityReportRepository.DatabaseDialect.POSTGRESQL))
			.contains("EXTRACT(EPOCH FROM");

		repository.saveReport(submittedReport("report-since-1", "anonymous-user-1", 8));
		repository.saveReport(submittedReport("report-since-2", "anonymous-user-1", 10));
		assertThat(repository.countReportsCreatedSince(LocalDateTime.of(2026, 6, 17, 9, 0)))
			.isEqualTo(1L);
	}

	@Test
	@DisplayName("사용자 데이터 삭제 요청은 검수 완료 신고의 검수 정보를 유지한다")
	void anonymizeFacilityReportsByUserIdKeepsReviewedReportMetadata() {
		repository.saveReport(submittedReport("report-0", "anonymous-user-2", 8));
		var targetReport = reviewedReport("report-1");
		repository.saveReport(targetReport);

		int anonymizedCount = repository.anonymizeFacilityReportsByUserId("anonymous-user-1");

		assertThat(anonymizedCount).isEqualTo(1);
		FacilityReport anonymizedReport = repository.loadReport("report-1").orElseThrow();
		assertThat(anonymizedReport.userId()).isEqualTo(FacilityReport.ANONYMIZED_USER_ID);
		assertThat(anonymizedReport.description()).isEqualTo("사용자 데이터 삭제로 신고 내용이 삭제되었습니다.");
		assertThat(anonymizedReport.photoObjectKey()).isNull();
		assertThat(anonymizedReport.photoThumbnailObjectKey()).isNull();
		assertThat(anonymizedReport.photoSha256()).isNull();
		assertThat(anonymizedReport.photoSizeBytes()).isNull();
		assertThat(anonymizedReport.latitude()).isNull();
		assertThat(anonymizedReport.longitude()).isNull();
		assertThat(anonymizedReport.duplicateOfReportId()).isEqualTo(targetReport.duplicateOfReportId());
		assertThat(anonymizedReport.status()).isEqualTo(targetReport.status());
		assertThat(anonymizedReport.reviewedAt()).isEqualTo(targetReport.reviewedAt());
		assertThat(anonymizedReport.reviewedBy()).isEqualTo(targetReport.reviewedBy());
	}

	@Test
	@DisplayName("1년 보관 상한이 지난 신고는 운영 통계만 남기고 개인정보를 파기한다")
	void purgePersonalDataCreatedBeforeKeepsOnlyOperationalMetadata() {
		var deletedPhotoObjectKeys = new ArrayList<String>();
		repository = new JdbcFacilityReportRepository(jdbcTemplate, deletedPhotoObjectKeys::add);
		var expiredReport = submittedReport("report-expired", "anonymous-user-1", 8);
		var retainedReport = submittedReport("report-retained", "anonymous-user-2", 10);
		repository.saveReport(expiredReport);
		repository.saveReport(retainedReport);

		int purged = repository.purgePersonalDataCreatedBefore(
			LocalDateTime.of(2026, 6, 17, 9, 0)
		);

		assertThat(purged).isEqualTo(1);
		FacilityReport anonymized = repository.loadReport("report-expired").orElseThrow();
		assertThat(anonymized.userId()).isEqualTo(FacilityReport.ANONYMIZED_USER_ID);
		assertThat(anonymized.description()).isEqualTo("사용자 데이터 삭제로 신고 내용이 삭제되었습니다.");
		assertThat(anonymized.photoObjectKey()).isNull();
		assertThat(anonymized.photoThumbnailObjectKey()).isNull();
		assertThat(anonymized.latitude()).isNull();
		assertThat(anonymized.longitude()).isNull();
		assertThat(anonymized.stationId()).isEqualTo(expiredReport.stationId());
		assertThat(anonymized.facilityId()).isEqualTo(expiredReport.facilityId());
		assertThat(anonymized.status()).isEqualTo(expiredReport.status());
		assertThat(deletedPhotoObjectKeys).containsExactly(expiredReport.photoObjectKey());
		assertThat(repository.loadReport("report-retained")).contains(retainedReport);
	}

	@Test
	@DisplayName("과거 익명 신고도 보관 상한이 지나면 남아 있는 개인정보를 파기한다")
	void purgePersonalDataCreatedBeforeClearsLegacyAnonymizedReportPersonalData() {
		var legacyReport = submittedReport("report-legacy", "legacy-guest", 8);
		repository.saveReport(legacyReport);
		jdbcTemplate.update(
			"UPDATE facility_reports SET user_id = ? WHERE report_id = ?",
			FacilityReport.ANONYMIZED_USER_ID,
			legacyReport.id()
		);

		int purged = repository.purgePersonalDataCreatedBefore(
			LocalDateTime.of(2026, 6, 17, 9, 0)
		);

		assertThat(purged).isEqualTo(1);
		FacilityReport anonymized = repository.loadReport(legacyReport.id()).orElseThrow();
		assertThat(anonymized.userId()).isEqualTo(FacilityReport.ANONYMIZED_USER_ID);
		assertThat(anonymized.description()).isEqualTo("사용자 데이터 삭제로 신고 내용이 삭제되었습니다.");
		assertThat(anonymized.photoFileName()).isNull();
		assertThat(anonymized.photoContentType()).isNull();
		assertThat(anonymized.photoObjectKey()).isNull();
		assertThat(anonymized.latitude()).isNull();
		assertThat(anonymized.longitude()).isNull();
	}

	@Test
	@DisplayName("파기 전에 읽은 신고를 다시 저장해도 개인정보는 복원되지 않는다")
	void saveReportDoesNotRestorePurgedPersonalDataFromStaleAggregate() {
		var originalReport = submittedReport("report-stale", "anonymous-user-1", 8);
		repository.saveReport(originalReport);
		FacilityReport staleReport = repository.loadReport(originalReport.id()).orElseThrow();
		repository.purgePersonalDataCreatedBefore(LocalDateTime.of(2026, 6, 17, 9, 0));
		var staleResolvedReport = new FacilityReport(
			staleReport.id(),
			staleReport.publicReceiptCode(),
			staleReport.userId(),
			staleReport.stationId(),
			staleReport.facilityId(),
			staleReport.reportType(),
			staleReport.description(),
			staleReport.photoFileName(),
			staleReport.photoContentType(),
			staleReport.photoObjectKey(),
			staleReport.photoThumbnailObjectKey(),
			staleReport.photoSha256(),
			staleReport.photoSizeBytes(),
			staleReport.latitude(),
			staleReport.longitude(),
			staleReport.duplicateOfReportId(),
			FacilityReportStatus.RESOLVED,
			staleReport.createdAt(),
			LocalDateTime.of(2026, 6, 17, 10, 0),
			"admin-user",
			staleReport.clientSubmissionId(),
			staleReport.receiptTokenHash()
		);

		FacilityReport returned = repository.saveReport(staleResolvedReport);

		FacilityReport saved = repository.loadReport(originalReport.id()).orElseThrow();
		assertThat(returned).isEqualTo(saved);
		assertThat(returned.description()).isEqualTo("사용자 데이터 삭제로 신고 내용이 삭제되었습니다.");
		assertThat(saved.status()).isEqualTo(FacilityReportStatus.RESOLVED);
		assertThat(saved.userId()).isEqualTo(FacilityReport.ANONYMIZED_USER_ID);
		assertThat(saved.description()).isEqualTo("사용자 데이터 삭제로 신고 내용이 삭제되었습니다.");
		assertThat(saved.photoFileName()).isNull();
		assertThat(saved.photoContentType()).isNull();
		assertThat(saved.photoObjectKey()).isNull();
		assertThat(saved.latitude()).isNull();
		assertThat(saved.longitude()).isNull();
		assertThat(saved.clientSubmissionId()).isNull();
		assertThat(saved.receiptTokenHash()).isNull();
	}

	@Test
	@DisplayName("파기 전에 읽은 신고를 검수 저장해도 개인정보는 복원되지 않는다")
	void saveReviewedReportDoesNotRestorePurgedPersonalDataFromStaleAggregate() {
		var originalReport = submittedReport("report-stale-review", "anonymous-user-1", 8);
		repository.saveReport(originalReport);
		FacilityReport staleReport = repository.loadReport(originalReport.id()).orElseThrow();
		repository.purgePersonalDataCreatedBefore(LocalDateTime.of(2026, 6, 17, 9, 0));
		var staleReviewedReport = new FacilityReport(
			staleReport.id(),
			staleReport.publicReceiptCode(),
			staleReport.userId(),
			staleReport.stationId(),
			staleReport.facilityId(),
			staleReport.reportType(),
			staleReport.description(),
			staleReport.photoFileName(),
			staleReport.photoContentType(),
			staleReport.photoObjectKey(),
			staleReport.photoThumbnailObjectKey(),
			staleReport.photoSha256(),
			staleReport.photoSizeBytes(),
			staleReport.latitude(),
			staleReport.longitude(),
			staleReport.duplicateOfReportId(),
			FacilityReportStatus.ACCEPTED,
			staleReport.createdAt(),
			LocalDateTime.of(2026, 6, 17, 10, 0),
			"admin-user",
			staleReport.clientSubmissionId(),
			staleReport.receiptTokenHash()
		);

		var savedResult = repository.saveReviewedReportIfStatus(
			staleReviewedReport,
			FacilityReportStatus.SUBMITTED
		);

		assertThat(savedResult).isPresent();
		FacilityReport saved = savedResult.orElseThrow();
		assertThat(saved.status()).isEqualTo(FacilityReportStatus.ACCEPTED);
		assertThat(saved.userId()).isEqualTo(FacilityReport.ANONYMIZED_USER_ID);
		assertThat(saved.description()).isEqualTo("사용자 데이터 삭제로 신고 내용이 삭제되었습니다.");
		assertThat(saved.photoObjectKey()).isNull();
		assertThat(saved.latitude()).isNull();
		assertThat(saved.longitude()).isNull();
		assertThat(saved.clientSubmissionId()).isNull();
		assertThat(saved.receiptTokenHash()).isNull();
	}

	@Test
	@DisplayName("사진 객체 하나의 삭제 실패를 격리하고 나머지를 처리한 뒤 재시도한다")
	void purgePersonalDataIsolatesPhotoDeletionFailureAndRetainsRetryState() {
		var expiredReport = submittedReport("report-expired", "anonymous-user-1", 8);
		var followingReport = submittedReport("report-following", "anonymous-user-2", 8);
		repository.saveReport(expiredReport);
		repository.saveReport(followingReport);
		var deletedPhotoObjectKeys = new ArrayList<String>();
		var firstDeletion = new AtomicBoolean(true);
		repository = new JdbcFacilityReportRepository(jdbcTemplate, objectKey -> {
			if (firstDeletion.getAndSet(false)) {
				throw new IllegalStateException("object storage unavailable");
			}
			deletedPhotoObjectKeys.add(objectKey);
		});
		LocalDateTime cutoff = LocalDateTime.of(2026, 6, 17, 9, 0);

		assertThat(repository.purgePersonalDataCreatedBefore(cutoff)).isEqualTo(2);

		FacilityReport pendingDeletion = repository.loadReport("report-expired").orElseThrow();
		assertThat(pendingDeletion.userId()).isEqualTo(FacilityReport.ANONYMIZED_USER_ID);
		assertThat(pendingDeletion.description())
			.isEqualTo("사용자 데이터 삭제로 신고 내용이 삭제되었습니다.");
		assertThat(pendingDeletion.photoFileName()).isNull();
		assertThat(pendingDeletion.photoContentType()).isNull();
		assertThat(pendingDeletion.photoObjectKey()).isEqualTo(expiredReport.photoObjectKey());
		assertThat(pendingDeletion.latitude()).isNull();
		assertThat(pendingDeletion.receiptTokenHash()).isNull();
		assertThat(repository.loadReport("report-following").orElseThrow().photoObjectKey()).isNull();
		assertThat(deletedPhotoObjectKeys).containsExactly(followingReport.photoObjectKey());

		repository = new JdbcFacilityReportRepository(jdbcTemplate, deletedPhotoObjectKeys::add);
		assertThat(repository.purgePersonalDataCreatedBefore(cutoff)).isZero();
		assertThat(repository.loadReport("report-expired").orElseThrow().photoObjectKey()).isNull();
		assertThat(deletedPhotoObjectKeys)
			.containsExactly(followingReport.photoObjectKey(), expiredReport.photoObjectKey());
	}

	@Test
	@DisplayName("사진 삭제 대기열은 한 건이 실패해도 100건 이후의 행까지 한 번씩 처리한다")
	void purgePersonalDataScansEveryPhotoDeletionBatchDespiteEarlierFailure() {
		for (int index = 0; index <= 100; index++) {
			repository.saveReport(submittedReport(
				"report-%03d".formatted(index),
				"anonymous-user-%03d".formatted(index),
				8
			));
		}
		var firstDeletion = new AtomicBoolean(true);
		repository = new JdbcFacilityReportRepository(jdbcTemplate, objectKey -> {
			if (firstDeletion.getAndSet(false)) {
				throw new IllegalStateException("object storage unavailable");
			}
		});

		assertThat(repository.purgePersonalDataCreatedBefore(
			LocalDateTime.of(2026, 6, 17, 9, 0)
		)).isEqualTo(101);

		assertThat(repository.loadReport("report-000").orElseThrow().photoObjectKey()).isNotNull();
		assertThat(repository.loadReport("report-100").orElseThrow().photoObjectKey()).isNull();
	}

	@Test
	@DisplayName("검색 질의는 신고 내용 키워드를 대소문자 구분 없이 부분일치로 거른다")
	void searchFiltersByKeywordCaseInsensitively() {
		repository.saveReport(reportAt("r-1", "Elevator broken", FacilityReportStatus.SUBMITTED,
			LocalDateTime.of(2026, 6, 17, 9, 0)));
		repository.saveReport(reportAt("r-2", "에스컬레이터 멈춤", FacilityReportStatus.SUBMITTED,
			LocalDateTime.of(2026, 6, 17, 10, 0)));

		var page = repository.loadReportSummaries(
			FacilityReportListQuery.of(null, "elevator", null, null, null, null, null, null, 0, 20));

		assertThat(page.items()).extracting(FacilityReportSummary::id).containsExactly("r-1");
		assertThat(repository.countReports(
			FacilityReportListQuery.of(null, "elevator", null, null, null, null, null, null, 0, 20))).isEqualTo(1L);
	}

	@Test
	@DisplayName("키워드 검색은 LIKE 메타문자(%,_)를 리터럴로 처리한다")
	void searchTreatsLikeMetacharactersLiterally() {
		repository.saveReport(reportAt("pct-hit", "10% 할인 안내 오류", FacilityReportStatus.SUBMITTED,
			LocalDateTime.of(2026, 6, 17, 9, 0)));
		repository.saveReport(reportAt("pct-miss", "1000원 요금 오류", FacilityReportStatus.SUBMITTED,
			LocalDateTime.of(2026, 6, 17, 10, 0)));

		var percentPage = repository.loadReportSummaries(
			FacilityReportListQuery.of(null, "10%", null, null, null, null, null, null, 0, 20));
		assertThat(percentPage.items()).extracting(FacilityReportSummary::id).containsExactly("pct-hit");

		repository.saveReport(reportAt("us-hit", "a_b 코드 오류", FacilityReportStatus.SUBMITTED,
			LocalDateTime.of(2026, 6, 17, 11, 0)));
		repository.saveReport(reportAt("us-miss", "axb 코드 오류", FacilityReportStatus.SUBMITTED,
			LocalDateTime.of(2026, 6, 17, 12, 0)));
		var underscorePage = repository.loadReportSummaries(
			FacilityReportListQuery.of(null, "a_b", null, null, null, null, null, null, 0, 20));
		assertThat(underscorePage.items()).extracting(FacilityReportSummary::id).containsExactly("us-hit");
	}

	@Test
	@DisplayName("검색 질의는 접수일 기간을 한국 날짜 경계(UTC 15:00)로 포함해 거른다")
	void searchFiltersByCreatedDateRangeOnKoreanDayBoundaries() {
		// 한국 6월 15일 23:59:59 / 6월 16일 00:00 / 6월 18일 23:59:59 / 6월 19일 00:00.
		repository.saveReport(reportAt("r-before", "경계 전 신고", FacilityReportStatus.SUBMITTED,
			LocalDateTime.of(2026, 6, 15, 14, 59, 59)));
		repository.saveReport(reportAt("r-start", "시작 경계 신고", FacilityReportStatus.SUBMITTED,
			LocalDateTime.of(2026, 6, 15, 15, 0)));
		repository.saveReport(reportAt("r-middle", "중간 신고", FacilityReportStatus.SUBMITTED,
			LocalDateTime.of(2026, 6, 17, 12, 0)));
		repository.saveReport(reportAt("r-end", "끝 경계 신고", FacilityReportStatus.SUBMITTED,
			LocalDateTime.of(2026, 6, 18, 14, 59, 59)));
		repository.saveReport(reportAt("r-after", "경계 후 신고", FacilityReportStatus.SUBMITTED,
			LocalDateTime.of(2026, 6, 18, 15, 0)));
		var query = FacilityReportListQuery.of(
			null, null, null, null, null,
			java.time.LocalDate.of(2026, 6, 16), java.time.LocalDate.of(2026, 6, 18), null, 0, 20);

		assertThat(repository.loadReportSummaries(query).items())
			.extracting(FacilityReportSummary::id)
			.containsExactlyInAnyOrder("r-start", "r-middle", "r-end");
		assertThat(repository.countReports(query)).isEqualTo(3L);
	}

	@Test
	@DisplayName("처리 시간 요약은 검토된 신고만 평균내고 검토 시각이 접수보다 빠른 행은 제외한다")
	void processingTimeSummaryAveragesReviewedReportsOnly() {
		assertThat(repository.loadReportProcessingTimeSummary()).isEqualTo(ReportProcessingTimeSummary.empty());
		repository.saveReport(reviewedReport("done-30", LocalDateTime.of(2026, 6, 17, 9, 0), LocalDateTime.of(2026, 6, 17, 9, 30)));
		repository.saveReport(reviewedReport("done-90", LocalDateTime.of(2026, 6, 17, 10, 0), LocalDateTime.of(2026, 6, 17, 11, 30)));
		repository.saveReport(reviewedReport("clock-skew", LocalDateTime.of(2026, 6, 17, 12, 0), LocalDateTime.of(2026, 6, 17, 11, 0)));
		repository.saveReport(reportAt("pending", "검토 전 신고", FacilityReportStatus.SUBMITTED,
			LocalDateTime.of(2026, 6, 17, 13, 0)));

		assertThat(repository.loadReportProcessingTimeSummary())
			.isEqualTo(new ReportProcessingTimeSummary(2, 60));

		// 59.5초는 Java Duration.toMinutes() == 0으로 절사돼야 하며 초 경계 반올림(1분)이 일어나면 안 된다.
		repository.saveReport(reviewedReport(
			"sub-minute",
			LocalDateTime.of(2026, 6, 17, 14, 0, 0, 900_000_000),
			LocalDateTime.of(2026, 6, 17, 14, 1, 0, 400_000_000)
		));
		assertThat(repository.loadReportProcessingTimeSummary())
			.isEqualTo(new ReportProcessingTimeSummary(3, 40));
	}

	@Test
	@DisplayName("검색 질의는 접수일 오름차순 정렬을 지원한다")
	void searchSortsByCreatedAtAscending() {
		repository.saveReport(reportAt("r-new", "새 신고", FacilityReportStatus.SUBMITTED,
			LocalDateTime.of(2026, 6, 17, 12, 0)));
		repository.saveReport(reportAt("r-old", "오래된 신고", FacilityReportStatus.SUBMITTED,
			LocalDateTime.of(2026, 6, 17, 8, 0)));

		var page = repository.loadReportSummaries(
			FacilityReportListQuery.of(null, null, null, null, null, null, null, "created_at,asc", 0, 20));

		assertThat(page.items()).extracting(FacilityReportSummary::id).containsExactly("r-old", "r-new");
	}

	@Test
	@DisplayName("검색 질의는 상태 필터와 결합해 count한다")
	void searchCombinesStatusFilterWithCount() {
		repository.saveReport(reportAt("s-1", "접수 신고", FacilityReportStatus.SUBMITTED,
			LocalDateTime.of(2026, 6, 17, 8, 0)));
		repository.saveReport(reportAt("s-2", "접수 신고", FacilityReportStatus.SUBMITTED,
			LocalDateTime.of(2026, 6, 17, 9, 0)));
		repository.saveReport(reportAt("d-1", "반영 신고", FacilityReportStatus.ACCEPTED,
			LocalDateTime.of(2026, 6, 17, 10, 0)));

		var query = FacilityReportListQuery.of(
			FacilityReportStatus.SUBMITTED, "신고", null, null, null, null, null, null, 0, 20);

		assertThat(repository.loadReportSummaries(query).items())
			.extracting(FacilityReportSummary::id)
			.containsExactlyInAnyOrder("s-1", "s-2");
		assertThat(repository.countReports(query)).isEqualTo(2L);
	}

	@Test
	@DisplayName("검색 질의는 역 식별자로 신고를 거른다")
	void searchFiltersByStationId() {
		repository.saveReport(reportWith("sang-1", "station-sangnoksu", FacilityReportType.BROKEN, false,
			LocalDateTime.of(2026, 6, 17, 9, 0)));
		repository.saveReport(reportWith("hanl-1", "station-hanlim", FacilityReportType.BROKEN, false,
			LocalDateTime.of(2026, 6, 17, 10, 0)));

		var query = FacilityReportListQuery.of(
			null, null, "station-sangnoksu", null, null, null, null, null, 0, 20);

		assertThat(repository.loadReportSummaries(query).items())
			.extracting(FacilityReportSummary::id).containsExactly("sang-1");
		assertThat(repository.countReports(query)).isEqualTo(1L);
	}

	@Test
	@DisplayName("검색 질의는 신고 유형으로 거른다")
	void searchFiltersByReportType() {
		repository.saveReport(reportWith("broken-1", "station-sangnoksu", FacilityReportType.BROKEN, false,
			LocalDateTime.of(2026, 6, 17, 9, 0)));
		repository.saveReport(reportWith("info-1", "station-sangnoksu", FacilityReportType.INFORMATION_WRONG, false,
			LocalDateTime.of(2026, 6, 17, 10, 0)));

		var query = FacilityReportListQuery.of(
			null, null, null, FacilityReportType.INFORMATION_WRONG, null, null, null, null, 0, 20);

		assertThat(repository.loadReportSummaries(query).items())
			.extracting(FacilityReportSummary::id).containsExactly("info-1");
		assertThat(repository.countReports(query)).isEqualTo(1L);
	}

	@Test
	@DisplayName("검색 질의는 사진 유무로 거른다")
	void searchFiltersByPhotoPresence() {
		repository.saveReport(reportWith("with-photo", "station-sangnoksu", FacilityReportType.BROKEN, true,
			LocalDateTime.of(2026, 6, 17, 9, 0)));
		repository.saveReport(reportWith("no-photo", "station-sangnoksu", FacilityReportType.BROKEN, false,
			LocalDateTime.of(2026, 6, 17, 10, 0)));

		var withPhoto = FacilityReportListQuery.of(
			null, null, null, null, true, null, null, null, 0, 20);
		var withoutPhoto = FacilityReportListQuery.of(
			null, null, null, null, false, null, null, null, 0, 20);

		assertThat(repository.loadReportSummaries(withPhoto).items())
			.extracting(FacilityReportSummary::id).containsExactly("with-photo");
		assertThat(repository.loadReportSummaries(withoutPhoto).items())
			.extracting(FacilityReportSummary::id).containsExactly("no-photo");
		assertThat(repository.countReports(withPhoto)).isEqualTo(1L);
	}

	@Test
	@DisplayName("같은 시설 신고 조회는 역·시설이 일치하는 신고만 최신순으로 돌려준다")
	void loadReportsForFacilityReturnsMatchingReportsNewestFirst() {
		repository.saveReport(reportAtFacility("f1-old", "station-a", "facility-1",
			LocalDateTime.of(2026, 6, 17, 8, 0)));
		repository.saveReport(reportAtFacility("f1-new", "station-a", "facility-1",
			LocalDateTime.of(2026, 6, 17, 10, 0)));
		repository.saveReport(reportAtFacility("f2", "station-a", "facility-2",
			LocalDateTime.of(2026, 6, 17, 9, 0)));
		repository.saveReport(reportAtFacility("other-station", "station-b", "facility-1",
			LocalDateTime.of(2026, 6, 17, 9, 0)));

		assertThat(repository.loadReportsForFacility("station-a", "facility-1", 10))
			.extracting(FacilityReportSummary::id)
			.containsExactly("f1-new", "f1-old");
	}

	@Test
	@DisplayName("같은 시설 신고 조회는 limit로 상한을 둔다")
	void loadReportsForFacilityRespectsLimit() {
		repository.saveReport(reportAtFacility("a", "station-a", "facility-1",
			LocalDateTime.of(2026, 6, 17, 8, 0)));
		repository.saveReport(reportAtFacility("b", "station-a", "facility-1",
			LocalDateTime.of(2026, 6, 17, 9, 0)));
		repository.saveReport(reportAtFacility("c", "station-a", "facility-1",
			LocalDateTime.of(2026, 6, 17, 10, 0)));

		assertThat(repository.loadReportsForFacility("station-a", "facility-1", 2))
			.extracting(FacilityReportSummary::id)
			.containsExactly("c", "b");
	}

	@Test
	@DisplayName("대기 제보 집계는 역별로 SUBMITTED·UNDER_REVIEW만 센다")
	void countPendingReportsByStationCountsOnlyPendingStatuses() {
		repository.saveReport(reportAtFacilityStatus("a", "station-a", "facility-1", FacilityReportStatus.SUBMITTED));
		repository.saveReport(reportAtFacilityStatus("b", "station-a", "facility-2", FacilityReportStatus.UNDER_REVIEW));
		repository.saveReport(reportAtFacilityStatus("c", "station-a", "facility-1", FacilityReportStatus.ACCEPTED));
		repository.saveReport(reportAtFacilityStatus("d", "station-b", "facility-1", FacilityReportStatus.SUBMITTED));

		assertThat(repository.countPendingReportsByStation())
			.hasSize(2)
			.containsEntry("station-a", 2L)
			.containsEntry("station-b", 1L);
	}

	private FacilityReport reportAtFacilityStatus(
		String reportId,
		String stationId,
		String facilityId,
		FacilityReportStatus status
	) {
		return new FacilityReport(
			reportId,
			"anonymous-user-1",
			stationId,
			facilityId,
			FacilityReportType.BROKEN,
			"신고 내용",
			null,
			null,
			null,
			null,
			null,
			null,
			status,
			LocalDateTime.of(2026, 6, 17, 9, 0),
			null,
			null
		);
	}

	private FacilityReport reportAtFacility(
		String reportId,
		String stationId,
		String facilityId,
		LocalDateTime createdAt
	) {
		return new FacilityReport(
			reportId,
			"anonymous-user-1",
			stationId,
			facilityId,
			FacilityReportType.BROKEN,
			"신고 내용",
			null,
			null,
			null,
			null,
			null,
			null,
			FacilityReportStatus.SUBMITTED,
			createdAt,
			null,
			null
		);
	}

	private FacilityReport reportWith(
		String reportId,
		String stationId,
		FacilityReportType reportType,
		boolean withPhoto,
		LocalDateTime createdAt
	) {
		return new FacilityReport(
			reportId,
			"anonymous-user-1",
			stationId,
			"facility-elevator-1",
			reportType,
			"신고 내용",
			withPhoto ? "photo.jpg" : null,
			withPhoto ? "image/jpeg" : null,
			withPhoto ? "photo-object-key" : null,
			null,
			null,
			null,
			FacilityReportStatus.SUBMITTED,
			createdAt,
			null,
			null
		);
	}

	private FacilityReport reviewedReport(String reportId, LocalDateTime createdAt, LocalDateTime reviewedAt) {
		return new FacilityReport(
			reportId,
			"anonymous-user-1",
			"station-sangnoksu",
			"facility-elevator-1",
			FacilityReportType.BROKEN,
			"검토된 신고",
			null,
			null,
			null,
			null,
			null,
			null,
			FacilityReportStatus.ACCEPTED,
			createdAt,
			reviewedAt,
			"admin-user"
		);
	}

	private FacilityReport reportAt(
		String reportId,
		String description,
		FacilityReportStatus status,
		LocalDateTime createdAt
	) {
		return new FacilityReport(
			reportId,
			"anonymous-user-1",
			"station-sangnoksu",
			"facility-elevator-1",
			FacilityReportType.BROKEN,
			description,
			null,
			null,
			null,
			null,
			null,
			null,
			status,
			createdAt,
			null,
			null
		);
	}

	private FacilityReport submittedReport(String reportId, String userId, int hour) {
		return new FacilityReport(
			reportId,
			userId,
			"station-sangnoksu",
			"facility-elevator-1",
			FacilityReportType.BROKEN,
			"엘리베이터가 멈춰 있습니다.",
			"elevator.jpg",
			"image/jpeg",
			"aW1hZ2UtYnl0ZXM=",
			new BigDecimal("37.3123450"),
			new BigDecimal("126.9876540"),
			null,
			FacilityReportStatus.SUBMITTED,
			LocalDateTime.of(2026, 6, 17, hour, 0),
			null,
			null
		);
	}

	private FacilityReport reviewedReport(String reportId) {
		return new FacilityReport(
			reportId,
			"anonymous-user-1",
			"station-sangnoksu",
			"facility-elevator-1",
			FacilityReportType.BROKEN,
			"엘리베이터가 멈춰 있습니다.",
			"elevator.jpg",
			"image/jpeg",
			"aW1hZ2UtYnl0ZXM=",
			new BigDecimal("37.3123450"),
			new BigDecimal("126.9876540"),
			"report-0",
			FacilityReportStatus.DUPLICATE,
			LocalDateTime.of(2026, 6, 17, 9, 0),
			LocalDateTime.of(2026, 6, 17, 10, 0),
			"admin-user"
		);
	}
}
