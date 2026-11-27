package com.easysubway.admin.navigation;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.core.env.Environment;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

@ControllerAdvice
class AdminNavigationAdvice {

	private static final AdminLocation DEFAULT_LOCATION = new AdminLocation(
		AdminWorkspace.OVERVIEW.id(),
		AdminWorkspace.OVERVIEW.displayName(),
		AdminProgram.DASHBOARD.label()
	);

	private static final List<ProgramPrefix> PROGRAM_PREFIXES_DESC = Arrays.stream(AdminProgram.values())
		.map(program -> new ProgramPrefix(prefixOf(program.path()), program))
		.sorted(Comparator.comparingInt((ProgramPrefix entry) -> entry.prefix().length()).reversed())
		.toList();

	private final Environment environment;

	AdminNavigationAdvice(Environment environment) {
		this.environment = environment;
	}

	@ModelAttribute("adminProgramIds")
	Set<String> adminProgramIds(Authentication authentication) {
		return AdminProgram.visibleTo(authentication).stream()
			.map(AdminProgram::id)
			.collect(Collectors.toUnmodifiableSet());
	}

	// #2277 (V6-05): shell IA를 7개 업무 영역(workspace)으로 묶는다. permission 필터(visibleTo) 뒤
	// 프로그램이 0개인 workspace는 목록에서 제외해 렌더하지 않는다. workspace 순서는 enum 선언 순서를,
	// 각 workspace 내부 program 순서는 AdminProgram 선언 순서를 따른다(EnumMap + groupingBy가 유지).
	@ModelAttribute("adminWorkspaces")
	List<AdminWorkspaceSection> adminWorkspaces(Authentication authentication) {
		var grouped = AdminProgram.visibleTo(authentication).stream()
			.collect(Collectors.groupingBy(
				AdminProgram::workspace,
				() -> new EnumMap<AdminWorkspace, List<AdminProgram>>(AdminWorkspace.class),
				Collectors.toList()
			));
		return Arrays.stream(AdminWorkspace.values())
			.filter(grouped::containsKey)
			.map(workspace -> new AdminWorkspaceSection(
				workspace.id(),
				workspace.displayName(),
				grouped.get(workspace)
			))
			.toList();
	}

	@ModelAttribute("adminLocation")
	AdminLocation adminLocation(HttpServletRequest request) {
		if (request == null) {
			return DEFAULT_LOCATION;
		}
		String uri = request.getRequestURI();
		if (uri == null || uri.isBlank()) {
			return DEFAULT_LOCATION;
		}
		String contextPath = request.getContextPath();
		if (contextPath != null && !contextPath.isEmpty() && uri.startsWith(contextPath)) {
			uri = uri.substring(contextPath.length());
		}
		return resolveLocation(uri);
	}

	static AdminLocation resolveLocation(String path) {
		if (path == null || path.isBlank()) {
			return DEFAULT_LOCATION;
		}
		if (path.equals("/admin/reports/elevator-status") || path.startsWith("/admin/reports/elevator-status/")) {
			return new AdminLocation(
				AdminWorkspace.ACCESSIBILITY_DATA.id(),
				AdminWorkspace.ACCESSIBILITY_DATA.displayName(),
				"승강기 가동 상태 확인"
			);
		}
		if (path.equals("/admin/search") || path.startsWith("/admin/search/")) {
			return new AdminLocation("console", "콘솔", "통합 검색");
		}
		if (path.equals("/admin/alerts") || path.startsWith("/admin/alerts/")) {
			return new AdminLocation(AdminWorkspace.OPERATIONS.id(), AdminWorkspace.OPERATIONS.displayName(), "알림 센터");
		}
		if (path.equals("/admin/error") || path.startsWith("/admin/error/")) {
			return new AdminLocation(AdminWorkspace.SYSTEM_AUDIT.id(), AdminWorkspace.SYSTEM_AUDIT.displayName(), "요청 오류");
		}
		for (ProgramPrefix entry : PROGRAM_PREFIXES_DESC) {
			String prefix = entry.prefix();
			if (path.equals(prefix) || path.startsWith(prefix + "/")) {
				AdminProgram program = entry.program();
				String programLabel = program.label();
				if (!path.equals(program.path()) && path.endsWith("/page")) {
					programLabel = switch (program) {
						case STATIONS -> "역 상세";
						case REPORTS -> "제보 상세";
						case FIELD -> "현장 확인 상세";
						case DATAPACK_CANDIDATES -> "후보 팩 상세";
						case DATAPACK_RELEASE_REQUESTS -> "릴리스 요청 상세";
						default -> program.label();
					};
				}
				return new AdminLocation(
					program.workspace().id(),
					program.workspace().displayName(),
					programLabel
				);
			}
		}
		return DEFAULT_LOCATION;
	}

	private static String prefixOf(String programPath) {
		if (programPath.endsWith("/page")) {
			return programPath.substring(0, programPath.length() - "/page".length());
		}
		return programPath;
	}

	@ModelAttribute("adminShell")
	AdminShell adminShell(Authentication authentication) {
		String username = isAuthenticated(authentication) ? authentication.getName() : "anonymous";
		return new AdminShell(
			environmentLabel(),
			environmentTone(),
			username,
			roleLabel(authentication),
			environment.getProperty("easysubway.admin.revision", "local"),
			environment.getProperty("easysubway.admin.master-data-version", "unknown")
		);
	}

	private String environmentLabel() {
		List<String> profiles = activeProfiles();
		if (profiles.contains("staging")) {
			return "STAGING";
		}
		if (profiles.contains("prod")) {
			return "PRODUCTION";
		}
		return profiles.isEmpty() ? "DEV" : profiles.getFirst().toUpperCase(java.util.Locale.ROOT);
	}

	private String environmentTone() {
		List<String> profiles = activeProfiles();
		if (profiles.contains("staging")) {
			return "staging";
		}
		if (profiles.contains("prod")) {
			return "production";
		}
		return "development";
	}

	private List<String> activeProfiles() {
		return Arrays.stream(environment.getActiveProfiles()).toList();
	}

	// 사용자 신원 표기는 역할 등급(ROLE_*)만 노출한다. 세부 RBAC 권한(authority) 개수는
	// 내부 구현 상세라 상단바에 드러내지 않는다(#2047 후속 오너 지시).
	private static String roleLabel(Authentication authentication) {
		if (!isAuthenticated(authentication)) {
			return "권한 없음";
		}
		List<String> roles = authentication.getAuthorities().stream()
			.map(GrantedAuthority::getAuthority)
			.filter(authority -> authority.startsWith("ROLE_"))
			.map(authority -> authority.substring("ROLE_".length()))
			.sorted(Comparator.naturalOrder())
			.toList();
		if (roles.isEmpty()) {
			return "권한 없음";
		}
		return String.join(", ", roles);
	}

	private static boolean isAuthenticated(Authentication authentication) {
		return authentication != null
			&& authentication.isAuthenticated()
			&& !(authentication instanceof AnonymousAuthenticationToken);
	}

	// #2277 (V6-05): shell 사이드바가 렌더하는 업무 영역 섹션. id는 disclosure의 aria-controls 대상
	// element id를, programs는 permission 필터를 통과한(0개가 아닌) 해당 workspace의 program을 담는다.
	record AdminWorkspaceSection(String id, String label, List<AdminProgram> programs) {
	}

	record AdminShell(
		String environmentLabel,
		String environmentTone,
		String username,
		String rolesLabel,
		String revision,
		String masterDataVersion
	) {
	}

	record AdminLocation(
		String workspaceId,
		String workspaceLabel,
		String programLabel
	) {
	}

	private record ProgramPrefix(String prefix, AdminProgram program) {
	}
}
