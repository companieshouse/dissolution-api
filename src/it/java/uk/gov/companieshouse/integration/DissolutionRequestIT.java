package uk.gov.companieshouse.integration;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.noContent;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.patch;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.verify;
import static uk.gov.companieshouse.model.Constants.FILING_KIND_DS01;
import static uk.gov.companieshouse.model.Constants.HEADER_ERIC_REQUEST_ID;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.client.RestTestClient;
import uk.gov.companieshouse.api.model.transaction.Transaction;
import uk.gov.companieshouse.api.model.transaction.TransactionStatus;
import uk.gov.companieshouse.api.util.security.EricConstants;
import uk.gov.companieshouse.api.util.security.Permission;
import uk.gov.companieshouse.fixtures.CompanyOfficerFixtures;
import uk.gov.companieshouse.fixtures.CompanyProfileApiFixtures;
import uk.gov.companieshouse.fixtures.CreatedByTestDataBuilder;
import uk.gov.companieshouse.fixtures.DissolutionDirectorTestDataBuilder;
import uk.gov.companieshouse.fixtures.DissolutionTestDataBuilder;
import uk.gov.companieshouse.fixtures.TransactionFixtures;
import uk.gov.companieshouse.fixtures.TransactionTestDataBuilder;
import uk.gov.companieshouse.model.dto.companyofficers.CompanyOfficer;
import uk.gov.companieshouse.model.dto.companyofficers.CompanyOfficersResponse;
import uk.gov.companieshouse.model.enums.DissolutionStatus;

class DissolutionRequestIT extends AbstractIntegrationTest {

    private static final String COMPANY_NUMBER = "10001";
    private static final String OFFICER_ID_ONE = "03333333";
    private static final String OFFICER_ONE_EMAIL = "john@doe.com";
    private static final String OFFICER_ID_TWO = "06666666";
    private static final String OFFICER_TWO_EMAIL = "fred@mercure.com";
    private static final String ERIC_IDENTITY_VALUE = "user123";
    private static final String ERIC_EMAIL = "user@mail.com";
    private static final String ERIC_REQUEST_ID = "XaBcDeF12345";
    private static final String ERIC_ACCESS_TOKEN = "{\"token_type\":\"Bearer\",\"access_token\":\"test-token\",\"expires_in\":3600}";

    private static final String BASE_PATH = "/dissolution-request/{companyNumber}";
    private static final String TRANSACTION_ID = TransactionFixtures.TRANSACTION_ID;
    private static final String TRANSACTION_URI = "/transactions/" + TRANSACTION_ID;
    private static final String PRIVATE_TRANSACTION_URI = "/private/transactions/" + TRANSACTION_ID;
    private static final String COMPANY_PROFILE_URI = "/company/" + COMPANY_NUMBER;
    private static final String OFFICERS_URI = "/company/" + COMPANY_NUMBER + "/officers";
    private static final String SEND_EMAIL_URI = "/send-email";
    private static final String DISSOLUTION_PATH = "/company/{companyNumber}/transactions/{transactionId}/dissolution";
    private static final String INITIATION_PATH = DISSOLUTION_PATH + "/initiation";

    /**
     * Tests for the GET /dissolution-request/{companyNumber} endpoint, which retrieves the dissolution application for a company.
     * This is the only legacy endpoint still used after migration to the transaction model.
     */
    @Nested
    @DisplayName("GET " + BASE_PATH)
    class GetDissolutionApplication {

        @Test
        @DisplayName("returns 200 with the active legacy dissolution without calling the transactions API")
        void returns200WithActiveLegacyDissolution() {
            insertDissolution(aDissolution().withActive(true));

            ericGet()
                    .exchange()
                    .expectStatus().isOk()
                    .expectBody()
                    .jsonPath("$.company_number").isEqualTo(COMPANY_NUMBER)
                    .jsonPath("$.dissolution_status").isEqualTo(DissolutionStatus.PENDING.toString().toLowerCase());

            verify(0, getRequestedFor(urlEqualTo(TRANSACTION_URI)));
        }

        @Test
        @DisplayName("returns 200 with the pending transaction dissolution")
        void returns200WithPendingTransactionDissolution() {
            createPendingTransactionDissolution();

            ericGet()
                    .exchange()
                    .expectStatus().isOk()
                    .expectBody()
                    .jsonPath("$.company_number").isEqualTo(COMPANY_NUMBER)
                    .jsonPath("$.dissolution_status").isEqualTo(DissolutionStatus.PENDING.toString().toLowerCase())
                    .jsonPath("$.transaction_id").isEqualTo(TRANSACTION_ID);

            verify(2, getRequestedFor(urlEqualTo(TRANSACTION_URI)));
        }

        @Test
        @DisplayName("returns the active legacy dissolution in preference to a pending transaction dissolution")
        void returnsActiveLegacyDissolutionWhenPendingTransactionDissolutionAlsoExists() {
            insertDissolution(aDissolution().withActive(false).withTransactionId(TRANSACTION_ID));
            insertDissolution(aDissolution().withActive(true));

            ericGet()
                    .exchange()
                    .expectStatus().isOk()
                    .expectBody()
                    .jsonPath("$.company_number").isEqualTo(COMPANY_NUMBER)
                    .jsonPath("$.transaction_id").doesNotExist();

            verify(0, getRequestedFor(urlEqualTo(TRANSACTION_URI)));
        }

        @Test
        @DisplayName("returns 404 when no dissolution exists for the company")
        void returns404WhenNoDissolutionExists() {
            ericGet()
                    .exchange()
                    .expectStatus().isNotFound();
        }

        @Test
        @DisplayName("returns 401 when ERIC headers are missing")
        void returns401WithoutEricHeaders() {
            insertDissolution(aDissolution());

            client.get().uri(BASE_PATH, COMPANY_NUMBER)
                    .exchange()
                    .expectStatus().isUnauthorized();
        }
    }

    private static DissolutionTestDataBuilder aDissolution() {
        return DissolutionTestDataBuilder.aDissolution()
                .withCompanyNumber(COMPANY_NUMBER)
                .withCreatedBy(CreatedByTestDataBuilder.aCreatedBy().withUserId(ERIC_IDENTITY_VALUE).withEmail(ERIC_EMAIL))
                .withDirectors(signatory(OFFICER_ID_ONE, OFFICER_ONE_EMAIL), signatory(OFFICER_ID_TWO, OFFICER_TWO_EMAIL))
                .withActive(true);
    }

    private static DissolutionDirectorTestDataBuilder signatory(String officerId, String email) {
        return DissolutionDirectorTestDataBuilder.aDissolutionDirector().withOfficerId(officerId).withEmail(email);
    }

    private void insertDissolution(DissolutionTestDataBuilder builder) {
        mongoTemplate.insert(builder.withStatus(DissolutionStatus.PENDING).build());
    }

    /**
     * Creates a pending transaction dissolution via the transaction-scoped endpoints: a draft is created,
     * then initiated, which moves it to PENDING.
     */
    private void createPendingTransactionDissolution() {
        stubFor(get(TRANSACTION_URI).willReturn(okJson(toJson(openTransaction()))));
        stubFor(get(COMPANY_PROFILE_URI).willReturn(okJson(toJson(CompanyProfileApiFixtures.generateCompanyProfileApi()))));
        stubFor(get(urlPathEqualTo(OFFICERS_URI)).willReturn(okJson(toJson(officersResponse()))));
        stubFor(patch(PRIVATE_TRANSACTION_URI).willReturn(noContent()));
        stubFor(post(SEND_EMAIL_URI).willReturn(aResponse().withStatus(200)));

        transactionPost(DISSOLUTION_PATH)
                .exchange()
                .expectStatus().isCreated();

        transactionPost(INITIATION_PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("directors", List.of(
                        Map.of("officer_id", OFFICER_ID_ONE, "email", OFFICER_ONE_EMAIL),
                        Map.of("officer_id", OFFICER_ID_TWO, "email", OFFICER_TWO_EMAIL))))
                .exchange()
                .expectStatus().isNoContent();
    }

    private RestTestClient.RequestBodySpec transactionPost(String path) {
        return client.post().uri(path, COMPANY_NUMBER, TRANSACTION_ID)
                .headers(h -> h.addAll(ericUserHeaders()));
    }

    private static Transaction openTransaction() {
        return TransactionTestDataBuilder.aTransaction()
                .withStatus(TransactionStatus.OPEN)
                .withCompanyNumber(COMPANY_NUMBER)
                .withResources(TransactionFixtures.generateTransactionResource(FILING_KIND_DS01, COMPANY_NUMBER))
                .build();
    }

    private static CompanyOfficersResponse officersResponse() {
        final CompanyOfficersResponse response = new CompanyOfficersResponse();
        response.setItems(List.of(officer(OFFICER_ID_ONE), officer(OFFICER_ID_TWO)));
        return response;
    }

    private static CompanyOfficer officer(String officerId) {
        final CompanyOfficer officer = CompanyOfficerFixtures.generateCompanyOfficer();
        officer.setLinks(CompanyOfficerFixtures.generateCompanyOfficerLinks(officerId));
        return officer;
    }

    private RestTestClient.RequestHeadersSpec<?> ericGet() {
        return client.get().uri(DissolutionRequestIT.BASE_PATH, DissolutionRequestIT.COMPANY_NUMBER)
                .headers(h -> h.addAll(ericUserHeaders()));
    }

    /**
     * Headers for a signed-in user with UPDATE permission on the company, as provided by the ERIC gateway.
     */
    private static HttpHeaders ericUserHeaders() {
        final HttpHeaders headers = new HttpHeaders();
        headers.add(EricConstants.ERIC_IDENTITY, ERIC_IDENTITY_VALUE);
        headers.add("ERIC-Authorised-User", DissolutionRequestIT.ERIC_EMAIL);
        headers.add(HEADER_ERIC_REQUEST_ID, ERIC_REQUEST_ID);
        headers.add(EricConstants.ERIC_AUTHORISED_TOKEN_PERMISSIONS, String.format(
                "%s=%s %s=%s",
                Permission.Key.COMPANY_NUMBER, COMPANY_NUMBER,
                Permission.Key.COMPANY_STATUS, Permission.Value.UPDATE
        ));
        headers.add("ERIC-Access-Token", ERIC_ACCESS_TOKEN);
        return headers;
    }

}
