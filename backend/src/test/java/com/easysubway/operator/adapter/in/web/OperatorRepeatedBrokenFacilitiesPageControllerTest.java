package com.easysubway.operator.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(properties = {
	"easysubway.admin.username=admin-user",
	"easysubway.admin.password=admin-test-password",
	"easysubway.operator.username=operator-user",
	"easysubway.operator.password=operator-test-password",
	"easysubway.user.username=basic-user",
	"easysubway.user.password=user-test-password"
})
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
@DisplayName("운영기관 반복 고장 시설 통계 화면")
class OperatorRepeatedBrokenFacilitiesPageControllerTest {

	@Autowired
	private MockMvc mockMvc;

	@Test
	@DisplayName("운영기관 계정은 읽기 전용 반복 고장 시설 통계를 확인한다")
	void operatorGetsRepeatedBrokenFacilitiesPage() throws Exception {
		createBrokenReport("첫 번째 엘리베이터 고장 신고");
		createBrokenReport("두 번째 엘리베이터 고장 신고");
		createReport("facility-sangnoksu-elevator-1", "LOCATION_WRONG", "위치 설명 오류 신고");
		createBrokenReport("station-sangnoksu", "facility-sangnoksu-escalator-1", "에스컬레이터 단일 고장 신고");

		String html = mockMvc.perform(get("/operator/repeated-broken-facilities/page")
				.with(httpBasic("operator-user", "operator-test-password")))
			.andExpect(status().isOk())
			.andReturn()
			.getResponse()
			.getContentAsString();

		assertThat(html)
			.contains("반복 고장 시설")
			.contains("운영기관 포털")
			.containsPattern("<div class=\"desktop-user-meta\">\\s*<strong>operator-user</strong>")
			.contains("method=\"get\"")
			.contains("name=\"q\"")
			.contains("aria-sort=")
			.contains("data-operator-chart=\"bar\"")
			.contains("차트 데이터 표")
			.contains("반복 고장 시설")
			.contains("시설별 반복 신고")
			.contains("역")
			.contains("시설")
			.contains("현재 상태")
			.contains("신고 건수")
			.contains("상록수")
			.contains("1번 출구 엘리베이터")
			.contains("정상")
			.contains(">2<")
			.doesNotContain("name=\"from\"")
			.doesNotContain("name=\"to\"")
			.doesNotContain("facility-sangnoksu-escalator-1")
			.doesNotContain("station-sangnoksu")
			.doesNotContain("facility-sangnoksu-elevator-1")
			.doesNotContain("basic-user")
			.doesNotContain("첫 번째 엘리베이터 고장 신고")
			.doesNotContain("두 번째 엘리베이터 고장 신고")
			.doesNotContain("에스컬레이터 단일 고장 신고")
			.doesNotContain("/admin/reports");
	}

	@Test
	@DisplayName("운영기관 반복 고장 시설 통계 화면은 운영기관 계정 인증을 요구한다")
	void repeatedBrokenFacilitiesPageRequiresOperatorAuthentication() throws Exception {
		mockMvc.perform(get("/operator/repeated-broken-facilities/page"))
			.andExpect(status().is3xxRedirection())
			.andExpect(redirectedUrl("http://localhost/operator/login"));

		mockMvc.perform(get("/operator/repeated-broken-facilities/page")
				.with(httpBasic("basic-user", "user-test-password")))
			.andExpect(status().isForbidden());

		mockMvc.perform(get("/operator/repeated-broken-facilities/page")
				.with(httpBasic("admin-user", "admin-test-password")))
			.andExpect(status().isForbidden());
	}

	private void createBrokenReport(String description) throws Exception {
		createBrokenReport("station-sangnoksu", "facility-sangnoksu-elevator-1", description);
	}

	private void createBrokenReport(String stationId, String facilityId, String description) throws Exception {
		createReport(stationId, facilityId, "BROKEN", description);
	}

	private void createReport(String facilityId, String reportType, String description) throws Exception {
		createReport("station-sangnoksu", facilityId, reportType, description);
	}

	private void createReport(String stationId, String facilityId, String reportType, String description) throws Exception {
		mockMvc.perform(post("/api/v1/reports")
				.with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user("basic-user"))
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "stationId": "%s",
					  "facilityId": "%s",
					  "reportType": "%s",
					  "description": "%s"
					}
					""".formatted(stationId, facilityId, reportType, description)))
			.andExpect(status().isCreated());
	}
}
