package uk.gov.companieshouse.integration;

import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.springframework.test.web.servlet.client.RestTestClient;
import uk.gov.companieshouse.api.model.company.CompanyProfileApi;
import uk.gov.companieshouse.api.model.transaction.Transaction;
import uk.gov.companieshouse.api.model.transaction.TransactionStatus;
import uk.gov.companieshouse.fixtures.CreatedByTestDataBuilder;
import uk.gov.companieshouse.fixtures.DissolutionTestDataBuilder;
import uk.gov.companieshouse.model.db.dissolution.Dissolution;
import uk.gov.companieshouse.model.db.dissolution.DissolutionDirector;
import uk.gov.companieshouse.model.enums.DissolutionStatus;

/**
 * Shared fixtures and helpers for the dissolution endpoint integration tests.
 */
public abstract class AbstractDissolutionIT extends AbstractIntegrationTest {

    protected static final String COMPANY_NUMBER = "10001";
    protected static final String OTHER_COMPANY_NUMBER = "99999";
    protected static final String UNKNOWN_OFFICER_ID = "unknown999";
    protected static final String UNKNOWN_OFFICER_EMAIL = "nobody@nowhere.com";

    protected static final String COMPANY_PROFILE_URI = "/company/" + COMPANY_NUMBER;
    protected static final String OFFICERS_URI = "/company/" + COMPANY_NUMBER + "/officers";

    protected static final String OFFICER_ONE = "abc123";
    protected static final String OFFICER_ONE_EMAIL = "john@doe.com";
    protected static final String OFFICER_TWO = "def456";
    protected static final String OFFICER_TWO_EMAIL = "fred@mercure.com";

    protected static Transaction openTransaction() {
        return transaction(TransactionStatus.OPEN);
    }

    protected static Transaction transaction(TransactionStatus status) {
        return transaction(status, COMPANY_NUMBER);
    }

    protected static Transaction unlinkedOpenTransaction() {
        return unlinkedTransaction(TransactionStatus.OPEN, COMPANY_NUMBER);
    }

    protected void stubCompanyProfile(CompanyProfileApi companyProfile) {
        stubFor(get(COMPANY_PROFILE_URI).willReturn(okJson(toJson(companyProfile))));
    }

    protected void stubOfficers() {
        stubFor(get(urlPathEqualTo(OFFICERS_URI)).willReturn(okJson(toJson(officersResponse(OFFICER_ONE, OFFICER_TWO)))));
    }

    protected static DissolutionTestDataBuilder aDissolution() {
        return DissolutionTestDataBuilder.aDissolution()
                .withCompanyNumber(COMPANY_NUMBER)
                .withTransactionId(TRANSACTION_ID)
                .withCreatedBy(CreatedByTestDataBuilder.aCreatedBy().withUserId(ERIC_IDENTITY_VALUE))
                .withDirectors(signatory(OFFICER_ONE, OFFICER_ONE_EMAIL), signatory(OFFICER_TWO, OFFICER_TWO_EMAIL))
                .withActive(false);
    }

    protected Dissolution insertDissolution(DissolutionStatus status, DissolutionTestDataBuilder builder) {
        return mongoTemplate.insert(builder.withStatus(status).build());
    }

    protected Dissolution findOnlyDissolution() {
        final List<Dissolution> stored = mongoTemplate.findAll(Dissolution.class);
        assertThat(stored).hasSize(1);
        return stored.getFirst();
    }

    protected static DissolutionDirector findSignatory(Dissolution dissolution, String officerId) {
        return dissolution.findSignatory(officerId).orElseThrow();
    }

    protected static Map<String, Object> approvalBody(String officerId) {
        return Map.of("officer_id", officerId, "has_approved", true, "ip_address", "127.0.0.1");
    }

    /**
     * Builds a director entry for the initiation request body, including a nested {@code date_of_birth}
     * object (month/year only, matching the public officers API).
     */
    protected static Map<String, Object> initiationDirector(String officerId, String email, long dobMonth, long dobYear) {
        return Map.of(
                "officer_id", officerId,
                "email", email,
                "date_of_birth", Map.of("month", dobMonth, "year", dobYear));
    }

    @SafeVarargs
    protected static Map<String, Object> initiationBody(Map<String, Object>... directors) {
        return Map.of("directors", List.of(directors));
    }

    protected RestTestClient.RequestBodySpec authorisedPost(String path, Object... extraUriVars) {
        return asUser(client.post(), path, extraUriVars);
    }

    protected RestTestClient.RequestBodySpec authorisedPatch(String path, Object... extraUriVars) {
        return asUser(client.patch(), path, extraUriVars);
    }

    protected static RestTestClient.RequestBodySpec asUser(RestTestClient.RequestBodyUriSpec request,
                                                           String path, Object... extraUriVars) {
        return request.uri(path, uriVars(extraUriVars))
                .headers(h -> h.addAll(ericUserHeaders(ERIC_IDENTITY_VALUE, COMPANY_NUMBER)));
    }

    protected static Object[] uriVars(Object... extraUriVars) {
        return Stream.concat(Stream.of(COMPANY_NUMBER, TRANSACTION_ID), Arrays.stream(extraUriVars)).toArray();
    }
}
