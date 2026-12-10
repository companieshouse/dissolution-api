package uk.gov.companieshouse.integration;

import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static uk.gov.companieshouse.model.Constants.FILING_KIND_DS01;
import static uk.gov.companieshouse.model.Constants.HEADER_ERIC_REQUEST_ID;
import static uk.gov.companieshouse.model.Constants.PAYMENT_AVAILABLE_PAYMENT_METHOD;
import static uk.gov.companieshouse.model.Constants.PAYMENT_CLASS_OF_PAYMENT;
import static uk.gov.companieshouse.model.Constants.PAYMENT_DESCRIPTION;

import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import uk.gov.companieshouse.api.model.transaction.Transaction;
import uk.gov.companieshouse.api.model.transaction.TransactionStatus;
import uk.gov.companieshouse.api.util.security.EricConstants;
import uk.gov.companieshouse.api.util.security.SecurityConstants;
import uk.gov.companieshouse.config.FeeConfig;
import uk.gov.companieshouse.fixtures.DissolutionTestDataBuilder;
import uk.gov.companieshouse.fixtures.TransactionFixtures;
import uk.gov.companieshouse.fixtures.TransactionTestDataBuilder;
import uk.gov.companieshouse.model.enums.DissolutionStatus;

class CostsIT extends AbstractIntegrationTest {

    private static final String COMPANY_NUMBER = "10001";
    private static final String COMPANY_NAME = "ACME LTD";
    private static final String TRANSACTION_ID = TransactionFixtures.TRANSACTION_ID;
    private static final String COSTS_PATH = "/company/{companyNumber}/transactions/{transactionId}/dissolution/costs";
    private static final String TRANSACTION_URI = "/transactions/" + TRANSACTION_ID;
    private static final String IDENTITY_HEADER_VALUE = "internal-user";
    private static final String USER_IDENTITY_TYPE = "oauth2";
    private static final String NON_INTERNAL_KEY_ROLES = "payments";
    private static final String ERIC_REQUEST_ID = "XaBcDeF12345";

    @Autowired
    private FeeConfig feeConfig;

    @BeforeEach
    void stubTransactionApi() {
        stubTransaction(linkedTransaction());
    }

    @Test
    void getCostsReturnsOkWithClosingFeeForLinkedDissolution() {
        insertDissolution();

        client.get().uri(COSTS_PATH, COMPANY_NUMBER, TRANSACTION_ID)
                .headers(h -> h.addAll(apiKeyHeaders()))
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.length()").isEqualTo(1)
                .jsonPath("$[0].amount").isEqualTo(feeConfig.getDissolutionCost())
                .jsonPath("$[0].description").isEqualTo(
                        String.format(PAYMENT_DESCRIPTION, COMPANY_NAME, COMPANY_NUMBER))
                .jsonPath("$[0].available_payment_methods[0]").isEqualTo(PAYMENT_AVAILABLE_PAYMENT_METHOD)
                .jsonPath("$[0].class_of_payment[0]").isEqualTo(PAYMENT_CLASS_OF_PAYMENT);
    }

    @Test
    void getCostsReturnsNotFoundWhenNoDissolutionExistsForTransaction() {
        client.get().uri(COSTS_PATH, COMPANY_NUMBER, TRANSACTION_ID)
                .headers(h -> h.addAll(apiKeyHeaders()))
                .exchange()
                .expectStatus().isNotFound();
    }

    @Test
    void getCostsReturnsBadRequestWhenTransactionIsNotLinkedToDissolution() {
        insertDissolution();
        stubTransaction(unlinkedTransaction());

        client.get().uri(COSTS_PATH, COMPANY_NUMBER, TRANSACTION_ID)
                .headers(h -> h.addAll(apiKeyHeaders()))
                .exchange()
                .expectStatus().isBadRequest();
    }

    @Test
    void getCostsReturnsUnauthorisedWhenEricIdentityIsMissing() {
        insertDissolution();
        final HttpHeaders headers = apiKeyHeaders();
        headers.remove(EricConstants.ERIC_IDENTITY);

        client.get().uri(COSTS_PATH, COMPANY_NUMBER, TRANSACTION_ID)
                .headers(h -> h.addAll(headers))
                .exchange()
                .expectStatus().isUnauthorized();
    }

    @Test
    void getCostsReturnsForbiddenForUserToken() {
        insertDissolution();
        final HttpHeaders headers = apiKeyHeaders();
        headers.set(EricConstants.ERIC_IDENTITY_TYPE, USER_IDENTITY_TYPE);

        client.get().uri(COSTS_PATH, COMPANY_NUMBER, TRANSACTION_ID)
                .headers(h -> h.addAll(headers))
                .exchange()
                .expectStatus().isForbidden();
    }

    @Test
    void getCostsReturnsForbiddenForApiKeyWithoutInternalUserRole() {
        insertDissolution();
        final HttpHeaders headers = apiKeyHeaders();
        headers.set(EricConstants.ERIC_AUTHORISED_KEY_ROLES, NON_INTERNAL_KEY_ROLES);

        client.get().uri(COSTS_PATH, COMPANY_NUMBER, TRANSACTION_ID)
                .headers(h -> h.addAll(headers))
                .exchange()
                .expectStatus().isForbidden();
    }

    private void insertDissolution() {
        mongoTemplate.insert(DissolutionTestDataBuilder.aDissolution()
                .withCompanyNumber(COMPANY_NUMBER)
                .withCompanyName(COMPANY_NAME)
                .withTransactionId(TRANSACTION_ID)
                .withStatus(DissolutionStatus.PENDING)
                .withActive(false)
                .build());
    }

    private static Transaction linkedTransaction() {
        return TransactionTestDataBuilder.aTransaction()
                .withStatus(TransactionStatus.OPEN)
                .withCompanyNumber(COMPANY_NUMBER)
                .withResources(TransactionFixtures.generateTransactionResource(FILING_KIND_DS01, COMPANY_NUMBER))
                .build();
    }

    private static Transaction unlinkedTransaction() {
        return TransactionTestDataBuilder.aTransaction()
                .withStatus(TransactionStatus.OPEN)
                .withCompanyNumber(COMPANY_NUMBER)
                .withResources(Map.of())
                .build();
    }

    private void stubTransaction(Transaction transaction) {
        stubFor(get(TRANSACTION_URI).willReturn(okJson(toJson(transaction))));
    }

    /**
     * Headers for an internal API-key caller, as used by the costs endpoint.
     */
    private static HttpHeaders apiKeyHeaders() {
        final HttpHeaders headers = new HttpHeaders();
        headers.add(EricConstants.ERIC_IDENTITY, IDENTITY_HEADER_VALUE);
        headers.add(EricConstants.ERIC_IDENTITY_TYPE, SecurityConstants.API_KEY_IDENTITY_TYPE);
        headers.add(EricConstants.ERIC_AUTHORISED_KEY_ROLES, SecurityConstants.INTERNAL_USER_ROLE);
        headers.add(HEADER_ERIC_REQUEST_ID, ERIC_REQUEST_ID);
        return headers;
    }
}
