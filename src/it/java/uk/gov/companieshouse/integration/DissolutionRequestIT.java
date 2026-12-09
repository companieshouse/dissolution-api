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

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.client.RestTestClient;
import uk.gov.companieshouse.api.model.transaction.Transaction;
import uk.gov.companieshouse.api.model.transaction.TransactionStatus;
import uk.gov.companieshouse.fixtures.CompanyProfileApiFixtures;
import uk.gov.companieshouse.fixtures.CreatedByTestDataBuilder;
import uk.gov.companieshouse.fixtures.DissolutionTestDataBuilder;
import uk.gov.companieshouse.model.enums.DissolutionStatus;

class DissolutionRequestIT extends AbstractIntegrationTest {

    private static final String COMPANY_NUMBER = "10001";
    private static final String OFFICER_ID_ONE = "03333333";
    private static final String OFFICER_ONE_EMAIL = "john@doe.com";
    private static final String OFFICER_ID_TWO = "06666666";
    private static final String OFFICER_TWO_EMAIL = "fred@mercure.com";

    private static final String BASE_PATH = "/dissolution-request/{companyNumber}";
    private static final String COMPANY_PROFILE_URI = "/company/" + COMPANY_NUMBER;
    private static final String OFFICERS_URI = "/company/" + COMPANY_NUMBER + "/officers";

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
        stubFor(get(urlPathEqualTo(OFFICERS_URI)).willReturn(okJson(toJson(officersResponse(OFFICER_ID_ONE, OFFICER_ID_TWO)))));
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
                .headers(h -> h.addAll(ericUserHeaders(ERIC_IDENTITY_VALUE, COMPANY_NUMBER)));
    }

    private static Transaction openTransaction() {
        return transaction(TransactionStatus.OPEN, COMPANY_NUMBER);
    }

    private RestTestClient.RequestHeadersSpec<?> ericGet() {
        return client.get().uri(BASE_PATH, COMPANY_NUMBER)
                .headers(h -> h.addAll(ericUserHeaders(ERIC_IDENTITY_VALUE, COMPANY_NUMBER)));
    }

}
