package com.paayo.proposal;

import static org.assertj.core.api.Assertions.assertThat;

import com.paayo.config.SecurityConfig;
import com.paayo.model.Category;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;

/** Executable checks for proposal contracts plus explicitly disabled route tests whose controllers are absent. */
@Tag("tc-04-06-12-14")
class ProposalTraceabilityTest {
    @Test
    void tc04_reportCategoriesExposeTheThreeProposalFilterChoices() {
        assertThat(Arrays.stream(Category.values()).map(Category::getDisplayName))
                .containsExactly("Sanitation", "Roadworks", "Electrical");
    }

    @Test
    void tc06_passwordEncoderStoresAHashRatherThanTheRawPassword() {
        PasswordEncoder encoder = new SecurityConfig().passwordEncoder();
        String raw = "PaAyo-Admin-Password-2026";
        String hash = encoder.encode(raw);
        assertThat(hash).isNotEqualTo(raw);
        assertThat(encoder.matches(raw, hash)).isTrue();
        assertThat(encoder.matches("wrong-password", hash)).isFalse();
    }

    @Test
    void tc12_dashboardTemplateContainsReportCardsAndCategoryFilterBindings() throws IOException {
        String html = resource("templates/dashboard.html");
        String css = resource("static/css/style.css");
        assertThat(html).contains("th:each=\"report, i : ${reports}\"")
                .contains("th:each=\"category : ${categories}\"")
                .contains("report-placeholder.png")
                .contains("Community Reports");
        assertThat(css).contains("grid-template-columns: repeat(4, minmax(0, 1fr))");
    }

    @Test
    void tc14_adminPasswordTemplatesUseEscapedThymeleafOutputAndCsrfFields() throws IOException {
        String forgot = resource("templates/admin/forgot-password.html");
        String reset = resource("templates/admin/reset-password.html");
        assertThat(forgot).contains("th:text=\"${message}\"")
                .contains("th:name=\"${_csrf.parameterName}\"");
        assertThat(reset).contains("th:text=\"${error}\"")
                .contains("th:name=\"${_csrf.parameterName}\"");
    }

    @Test
    @Disabled("Full HTTP category-filter route is not implemented in this main branch: no report controller exists.")
    void tc04_httpFilterReturnsOnlySelectedCategoryAndInvalidFallsBackToAll() {
        // Enable when the report/dashboard controller is added; exercise GET /?category=ROADWORKS.
    }

    @Test
    @Disabled("Admin/report controllers are absent from this main branch; route-level status transition cannot run yet.")
    void tc05_adminCanTransitionReportedToInProgressToResolvedThroughHttp() {
        // Enable when admin controller and report service are implemented.
    }

    @Test
    @Disabled("Admin controller is absent; HTTP redirect/session/no-write behavior cannot be exercised yet.")
    void tc06_unauthenticatedAdminRoutesRedirectAndDoNotCreateASession() {
        // Enable when admin controller is implemented and a Spring MVC test context can be started.
    }

    @Test
    @Disabled("Full UI security scenario needs a running controller-backed app; template contract is checked above.")
    void tc14_postWithoutCsrfIsRejectedAndScriptInputIsRenderedAsText() {
        // Enable as MockMvc/Playwright coverage after report/admin controllers are merged.
    }

    private static String resource(String path) throws IOException {
        try (var in = Thread.currentThread().getContextClassLoader().getResourceAsStream(path)) {
            if (in == null) throw new IOException("Missing classpath resource: " + path);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
