package uk.gov.companieshouse.integration;

import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.verify;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.http.HttpMethod;
import uk.gov.companieshouse.api.util.security.Permission;
import uk.gov.companieshouse.model.db.dissolution.Dissolution;
import uk.gov.companieshouse.model.db.dissolution.DissolutionDirector;
import uk.gov.companieshouse.model.enums.DissolutionStatus;

/**
 * Authorisation matrix for the dissolution endpoints listed in {@link #endpoints()}.
 *
 * <p>Each endpoint must return 401 and leave the stored dissolution and downstream services untouched when ERIC headers
 * are missing, the user is not authorised for the company, or the user only has READ on company status. Add any new
 * endpoint to {@link #endpoints()} so it is covered.
 */
class DissolutionAuthorisationIT extends AbstractDissolutionIT {

    private static final String SIGNATORY_PATH = DISSOLUTION_PATH + "/signatories/{officerId}";
    private static final String RESEND_NOTIFICATION_PATH = SIGNATORY_PATH + "/signature-notification";

    static Stream<Arguments> endpoints() {
        return Stream.of(
                Arguments.of(HttpMethod.POST, DISSOLUTION_PATH, new Object[]{}),
                Arguments.of(HttpMethod.PATCH, APPROVE_PATH, new Object[]{}),
                Arguments.of(HttpMethod.POST, INITIATION_PATH, new Object[]{}),
                Arguments.of(HttpMethod.POST, RESEND_NOTIFICATION_PATH, new Object[]{OFFICER_ONE}),
                Arguments.of(HttpMethod.PATCH, SIGNATORY_PATH, new Object[]{OFFICER_ONE}),
                Arguments.of(HttpMethod.PATCH, PAYMENT_PATH, new Object[]{}));
    }

    @ParameterizedTest(name = "{0} {1}")
    @MethodSource("endpoints")
    @DisplayName("returns 401 and calls no downstream services when ERIC headers are missing")
    void returns401WithoutEricHeaders(HttpMethod method, String path, Object[] extraUriVars) {
        insertDissolution(DissolutionStatus.PENDING, aDissolution());

        client.method(method).uri(path, uriVars(extraUriVars))
                .exchange()
                .expectStatus().isUnauthorized();

        assertDissolutionUntouched();
    }

    @ParameterizedTest(name = "{0} {1}")
    @MethodSource("endpoints")
    @DisplayName("returns 401 and calls no downstream services when the user is not authorised for the company")
    void returns401WhenUserNotAuthorisedForCompany(HttpMethod method, String path, Object[] extraUriVars) {
        insertDissolution(DissolutionStatus.PENDING, aDissolution());

        client.method(method).uri(path, uriVars(extraUriVars))
                .headers(h -> h.addAll(ericUserHeaders(ERIC_IDENTITY_VALUE, OTHER_COMPANY_NUMBER)))
                .exchange()
                .expectStatus().isUnauthorized();

        assertDissolutionUntouched();
    }

    @ParameterizedTest(name = "{0} {1}")
    @MethodSource("endpoints")
    @DisplayName("returns 401 and calls no downstream services when the user only has READ on company status")
    void returns401WhenCompanyStatusPermissionIsReadOnly(HttpMethod method, String path, Object[] extraUriVars) {
        insertDissolution(DissolutionStatus.PENDING, aDissolution());

        client.method(method).uri(path, uriVars(extraUriVars))
                .headers(h -> h.addAll(ericUserHeaders(ERIC_IDENTITY_VALUE, COMPANY_NUMBER, Permission.Value.READ)))
                .exchange()
                .expectStatus().isUnauthorized();

        assertDissolutionUntouched();
    }

    private void assertDissolutionUntouched() {
        final Dissolution stored = findOnlyDissolution();
        assertThat(stored.getStatus()).isEqualTo(DissolutionStatus.PENDING);
        assertThat(stored.getData().getDirectors())
                .extracting(DissolutionDirector::getEmail, DissolutionDirector::hasDirectorApproval)
                .containsExactlyInAnyOrder(tuple(OFFICER_ONE_EMAIL, false), tuple(OFFICER_TWO_EMAIL, false));
        verify(0, anyRequestedFor(anyUrl()));
    }
}
