package com.easysubway.operator.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;

@DisplayName("운영기관 셸 모델 어드바이스")
class OperatorShellModelAdviceTest {

	private final OperatorShellModelAdvice advice = new OperatorShellModelAdvice();

	@Test
	@DisplayName("인증된 운영기관 사용자 이름을 노출한다")
	void exposesAuthenticatedOperatorUsername() {
		var auth = UsernamePasswordAuthenticationToken.authenticated(
			"seoul-metro-ops",
			"ignored",
			AuthorityUtils.createAuthorityList("ROLE_OPERATOR_ADMIN")
		);

		assertThat(advice.operatorUsername(auth)).isEqualTo("seoul-metro-ops");
	}

	@Test
	@DisplayName("미인증·익명·공백 사용자 이름은 기본 라벨로 안전 대체한다")
	void fallsBackToDefaultOperatorLabelWhenUnauthenticatedOrBlank() {
		var unauthenticated = new TestingAuthenticationToken("operator-user", "pass");
		unauthenticated.setAuthenticated(false);

		var anonymous = new AnonymousAuthenticationToken(
			"key",
			"anonymousUser",
			AuthorityUtils.createAuthorityList("ROLE_ANONYMOUS")
		);

		var blankName = UsernamePasswordAuthenticationToken.authenticated(
			"   ",
			"ignored",
			AuthorityUtils.createAuthorityList("ROLE_OPERATOR_ADMIN")
		);

		var nullName = new TestingAuthenticationToken(null, "ignored", List.of());
		nullName.setAuthenticated(true);

		assertThat(advice.operatorUsername(null)).isEqualTo("운영기관 담당자");
		assertThat(advice.operatorUsername(unauthenticated)).isEqualTo("운영기관 담당자");
		assertThat(advice.operatorUsername(anonymous)).isEqualTo("운영기관 담당자");
		assertThat(advice.operatorUsername(blankName)).isEqualTo("운영기관 담당자");
		assertThat(advice.operatorUsername(nullName)).isEqualTo("운영기관 담당자");
	}
}
