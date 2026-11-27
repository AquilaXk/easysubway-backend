package com.easysubway.admin.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class AdminDashboardWeeklyBarLevelTest {

	@Test
	void 결측_및_값_비율에_따라_막대_단계가_계산된다() {
		assertThat(AdminOverviewPageController.weeklyBarLevel(null, 8.0)).isEqualTo("none");
		assertThat(AdminOverviewPageController.weeklyBarLevel(Double.NaN, 8.0)).isEqualTo("none");
		assertThat(AdminOverviewPageController.weeklyBarLevel(Double.POSITIVE_INFINITY, 8.0)).isEqualTo("none");
		assertThat(AdminOverviewPageController.weeklyBarLevel(0.0, 8.0)).isEqualTo("zero");
		assertThat(AdminOverviewPageController.weeklyBarLevel(4.0, 0.0)).isEqualTo("zero");
		assertThat(AdminOverviewPageController.weeklyBarLevel(1.0, 8.0)).isEqualTo("low");
		assertThat(AdminOverviewPageController.weeklyBarLevel(4.0, 8.0)).isEqualTo("mid");
		assertThat(AdminOverviewPageController.weeklyBarLevel(6.0, 8.0)).isEqualTo("high");
		assertThat(AdminOverviewPageController.weeklyBarLevel(8.0, 8.0)).isEqualTo("peak");
	}

	@Test
	void 기존_5인자_생성자는_기본_barLevel_none을_설정한다() {
		AdminOverviewPageController.WeeklyReportDay day = new AdminOverviewPageController.WeeklyReportDay(
			"토", "11.28", "—", false, true);
		assertThat(day.barLevel()).isEqualTo("none");
	}
}
