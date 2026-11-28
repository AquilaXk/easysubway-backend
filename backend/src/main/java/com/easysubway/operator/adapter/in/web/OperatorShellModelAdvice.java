package com.easysubway.operator.adapter.in.web;

import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

@ControllerAdvice(assignableTypes = {
	OperatorAccessibilityReportPageController.class,
	OperatorDataCollectionFailuresPageController.class,
	OperatorPushNotificationReportPageController.class,
	OperatorRepeatedBrokenFacilitiesPageController.class,
	OperatorRouteFeedbackReportPageController.class,
	OperatorLoginPageController.class
})
class OperatorShellModelAdvice {

	static final String DEFAULT_OPERATOR_USERNAME = "운영기관 담당자";

	@ModelAttribute("operatorUsername")
	String operatorUsername(Authentication authentication) {
		if (authentication == null
			|| !authentication.isAuthenticated()
			|| authentication instanceof AnonymousAuthenticationToken) {
			return DEFAULT_OPERATOR_USERNAME;
		}
		String name = authentication.getName();
		if (name == null || name.isBlank()) {
			return DEFAULT_OPERATOR_USERNAME;
		}
		return name;
	}
}
