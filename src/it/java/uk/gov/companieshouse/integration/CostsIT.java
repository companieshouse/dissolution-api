package uk.gov.companieshouse.integration;

import static uk.gov.companieshouse.model.Constants.PAYMENT_AVAILABLE_PAYMENT_METHOD;
import static uk.gov.companieshouse.model.Constants.PAYMENT_CLASS_OF_PAYMENT;
import static uk.gov.companieshouse.model.Constants.PAYMENT_DESCRIPTION;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import uk.gov.companieshouse.api.model.transaction.TransactionStatus;
import uk.gov.companieshouse.api.util.security.EricConstants;
import uk.gov.companieshouse.config.FeeConfig;
import uk.gov.companieshouse.fixtures.DissolutionTestDataBuilder;
import uk.gov.companieshouse.model.enums.DissolutionStatus;

class CostsIT extends AbstractIntegrationTest {

    private static final String COMPANY_NUMBER = "10001";
    private static final String COMPANY_NAME = "ACME LTD";
    private static final String COSTS_PATH = "/company/{companyNumber}/transactions/{transactionId}/dissolution/costs";
    private static final String USER_IDENTITY_TYPE = "oauth2";
    private static final String NON_INTERNAL_KEY_ROLES = "payments";

    @Autowired
    private FeeConfig feeConfig;

    @BeforeEach
    void stubTransactionApi() {
        stubTransaction(transaction(TransactionStatus.OPEN, COMPANY_NUMBER));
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
        stubTransaction(unlinkedTransaction(TransactionStatus.OPEN, COMPANY_NUMBER));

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

}
