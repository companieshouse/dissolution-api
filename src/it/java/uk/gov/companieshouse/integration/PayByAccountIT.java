package uk.gov.companieshouse.integration;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.noContent;
import static com.github.tomakehurst.wiremock.client.WireMock.patch;
import static com.github.tomakehurst.wiremock.client.WireMock.patchRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.verify;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.client.RestTestClient;
import uk.gov.companieshouse.model.db.dissolution.Dissolution;
import uk.gov.companieshouse.model.db.payment.PaymentInformation;
import uk.gov.companieshouse.model.enums.DissolutionStatus;
import uk.gov.companieshouse.model.enums.PaymentMethod;

/**
 * Tests for the pay by account endpoint, which records the account payment against the dissolution and removes the
 * costs from the transaction. Both must succeed or neither: if the transaction cannot be updated, the dissolution in
 * Mongo is left unchanged.
 */
class PayByAccountIT extends AbstractDissolutionIT {

    private static final String PAYMENT_PATH = DISSOLUTION_PATH + "/payment";
    private static final String ACCOUNT_NUMBER = "12345678";
    private static final LocalDateTime PAID_AT = LocalDateTime.of(2026, 1, 1, 10, 30);

    @BeforeEach
    void stubTransactionApi() {
        stubTransaction(openTransaction());
    }

    @Test
    void patchPaymentRecordsAccountPaymentAndRemovesCostsFromTransaction() {
        stubFor(patch(urlPathEqualTo(PRIVATE_TRANSACTION_URI)).willReturn(noContent()));
        insertUnpaidSubmittedDissolution();

        patchPayment()
                .exchange()
                .expectStatus().isNoContent();

        final PaymentInformation paymentInformation = findOnlyDissolution().getPaymentInformation();
        assertThat(paymentInformation.getMethod()).isEqualTo(PaymentMethod.ACCOUNT);
        assertThat(paymentInformation.getAccountNumber()).isEqualTo(ACCOUNT_NUMBER);
        assertThat(paymentInformation.getDateTime()).isEqualTo(PAID_AT);
        verify(patchRequestedFor(urlPathEqualTo(PRIVATE_TRANSACTION_URI)).withQueryParam("force", equalTo("true")));
    }

    @Test
    void patchPaymentReturnsInternalServerErrorAndRollsBackPaymentWhenTransactionPatchFails() {
        stubFor(patch(urlPathEqualTo(PRIVATE_TRANSACTION_URI)).willReturn(aResponse().withStatus(500)));
        insertUnpaidSubmittedDissolution();
        final List<Document> before = storedDissolutionDocuments();

        patchPayment()
                .exchange()
                .expectStatus().isEqualTo(500);

        verify(patchRequestedFor(urlPathEqualTo(PRIVATE_TRANSACTION_URI)));
        assertThat(storedDissolutionDocuments()).isEqualTo(before);
        assertThat(findOnlyDissolution().getPaymentInformation()).isNull();
    }

    private RestTestClient.RequestHeadersSpec<?> patchPayment() {
        return authorisedPatch(PAYMENT_PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of(
                        "account_number", ACCOUNT_NUMBER,
                        "paid_at", PAID_AT.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()));
    }

    private void insertUnpaidSubmittedDissolution() {
        insertDissolution(DissolutionStatus.SUBMITTED, aDissolution().withPaymentInformation(null));
    }

    private List<Document> storedDissolutionDocuments() {
        return mongoTemplate.findAll(Document.class, mongoTemplate.getCollectionName(Dissolution.class));
    }
}
