package uk.gov.companieshouse.integration;

import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.verify;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.client.RestTestClient;
import uk.gov.companieshouse.fixtures.CompanyProfileApiFixtures;
import uk.gov.companieshouse.model.enums.ApplicationStatus;
import uk.gov.companieshouse.model.enums.DissolutionStatus;

class DissolutionRequestIT extends AbstractDissolutionIT {

    private static final String LEGACY_BASE_PATH = "/dissolution-request/{companyNumber}";

    /**
     * Tests for the GET /dissolution-request/{companyNumber} endpoint, which retrieves the dissolution application for a company.
     * This is the only legacy endpoint still used after migration to the transaction model.
     */
    @Nested
    @DisplayName("GET " + LEGACY_BASE_PATH)
    class GetDissolutionApplication {

        @Test
        @DisplayName("returns 200 with the active legacy dissolution without calling the transactions API")
        void returns200WithActiveLegacyDissolution() {
            insertLegacyDissolution();

            ericGet()
                    .exchange()
                    .expectStatus().isOk()
                    .expectBody()
                    .jsonPath("$.company_number").isEqualTo(COMPANY_NUMBER)
                    .jsonPath("$.application_status").isEqualTo(ApplicationStatus.PENDING_APPROVAL.getValue())
                    .jsonPath("$.transaction_id").doesNotExist();

            verify(0, getRequestedFor(urlEqualTo(TRANSACTION_URI)));
        }

        @Test
        @DisplayName("returns 200 with the pending transaction dissolution")
        void returns200WithPendingTransactionDissolution() {
            stubEmailApi();
            createPendingTransactionDissolution();

            ericGet()
                    .exchange()
                    .expectStatus().isOk()
                    .expectBody()
                    .jsonPath("$.company_number").isEqualTo(COMPANY_NUMBER)
                    .jsonPath("$.dissolution_status").isEqualTo(DissolutionStatus.PENDING.toString().toLowerCase())
                    .jsonPath("$.transaction_id").isEqualTo(TRANSACTION_ID)
                    .jsonPath("$.directors[0].officer_id").isEqualTo(OFFICER_ONE)
                    .jsonPath("$.directors[0].date_of_birth.month").isEqualTo(3)
                    .jsonPath("$.directors[0].date_of_birth.year").isEqualTo(1975)
                    .jsonPath("$.directors[1].officer_id").isEqualTo(OFFICER_TWO)
                    .jsonPath("$.directors[1].date_of_birth.month").isEqualTo(7)
                    .jsonPath("$.directors[1].date_of_birth.year").isEqualTo(1982);

            verify(2, getRequestedFor(urlEqualTo(TRANSACTION_URI)));
        }

        @Test
        @DisplayName("returns the active legacy dissolution in preference to a pending transaction dissolution")
        void returnsActiveLegacyDissolutionWhenPendingTransactionDissolutionAlsoExists() {
            insertDissolution(DissolutionStatus.PENDING, aDissolution().withActive(false).withTransactionId(TRANSACTION_ID));
            insertLegacyDissolution();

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
            insertDissolution(DissolutionStatus.PENDING, aDissolution());

            client.get().uri(LEGACY_BASE_PATH, COMPANY_NUMBER)
                    .exchange()
                    .expectStatus().isUnauthorized();
        }
    }

    /**
     * Inserts a pre-migration (legacy) dissolution: `active`, with no transaction id and no top-level status.
     * Its lifecycle is tracked by the @ApplicationStatus instead.
     */
    private void insertLegacyDissolution() {
        mongoTemplate.insert(aDissolution().withActive(true).withTransactionId(null)
                .withApplicationStatus(ApplicationStatus.PENDING_APPROVAL).build());
    }

    /**
     * Creates a pending transaction dissolution via the transaction-scoped endpoints: a draft is created,
     * then initiated, which moves it to PENDING.
     */
    private void createPendingTransactionDissolution() {
        stubTransaction(openTransaction());
        stubCompanyProfile(CompanyProfileApiFixtures.generateCompanyProfileApi());
        stubOfficers();
        stubPrivateTransactionUpdate();

        authorisedPost(DISSOLUTION_PATH)
                .exchange()
                .expectStatus().isCreated();

        authorisedPost(INITIATION_PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .body(initiationBody(
                        initiationDirector(OFFICER_ONE, OFFICER_ONE_EMAIL, 3, 1975),
                        initiationDirector(OFFICER_TWO, OFFICER_TWO_EMAIL, 7, 1982)))
                .exchange()
                .expectStatus().isNoContent();
    }

    private RestTestClient.RequestHeadersSpec<?> ericGet() {
        return client.get().uri(LEGACY_BASE_PATH, COMPANY_NUMBER)
                .headers(h -> h.addAll(ericUserHeaders(ERIC_IDENTITY_VALUE, COMPANY_NUMBER)));
    }

}
