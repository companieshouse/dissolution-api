package uk.gov.companieshouse.integration;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.client.RestTestClient;
import uk.gov.companieshouse.api.model.transaction.TransactionStatus;
import uk.gov.companieshouse.model.db.payment.PaymentInformation;
import uk.gov.companieshouse.model.enums.DissolutionStatus;
import uk.gov.companieshouse.model.enums.PaymentMethod;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Map;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.noContent;
import static com.github.tomakehurst.wiremock.client.WireMock.patch;
import static com.github.tomakehurst.wiremock.client.WireMock.patchRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.verify;
import static org.assertj.core.api.Assertions.assertThat;

class PayByAccountIT extends AbstractDissolutionIT {

    private static final String ACCOUNT_NUMBER = "12345678";
    private static final LocalDateTime PAID_AT = LocalDateTime.of(2026, 1, 1, 10, 30);

    @BeforeEach
    void stubTransactionApi() {
        stubTransaction(openTransaction());
    }

    @Test
    @DisplayName("returns 204, records the account payment and removes the costs from the transaction")
    void patchPaymentRecordsAccountPaymentAndRemovesCostsFromTransaction() {
        stubFor(patch(urlPathEqualTo(PRIVATE_TRANSACTION_URI)).willReturn(noContent()));
        insertUnpaidSubmittedDissolution();

        patchPayment()
                .exchange()
                .expectStatus().isNoContent();

        verify(1, patchRequestedFor(urlPathEqualTo(PRIVATE_TRANSACTION_URI)).withQueryParam("force", equalTo("true")));
        assertThat(findOnlyDissolution().getPaymentInformation())
                .returns(PaymentMethod.ACCOUNT, PaymentInformation::getMethod)
                .returns(ACCOUNT_NUMBER, PaymentInformation::getAccountNumber)
                .returns(PAID_AT, PaymentInformation::getDateTime);
    }

    @Test
    @DisplayName("returns 204 and records the account payment when the transaction is closed pending payment")
    void patchPaymentRecordsAccountPaymentWhenTransactionIsClosedPendingPayment() {
        stubFor(patch(urlPathEqualTo(PRIVATE_TRANSACTION_URI)).willReturn(noContent()));
        stubTransaction(transaction(TransactionStatus.CLOSED_PENDING_PAYMENT));
        insertUnpaidSubmittedDissolution();

        patchPayment()
                .exchange()
                .expectStatus().isNoContent();

        verify(1, patchRequestedFor(urlPathEqualTo(PRIVATE_TRANSACTION_URI)));
        assertThat(findOnlyDissolution().getPaymentInformation())
                .returns(PaymentMethod.ACCOUNT, PaymentInformation::getMethod)
                .returns(ACCOUNT_NUMBER, PaymentInformation::getAccountNumber)
                .returns(PAID_AT, PaymentInformation::getDateTime);
    }

    @Test
    @DisplayName("returns 500 and rolls back the account payment when removing the costs from the transaction fails")
    void returns500AndRollsBackPaymentWhenRemovingCostsFails() {
        stubFor(patch(urlPathEqualTo(PRIVATE_TRANSACTION_URI)).willReturn(aResponse().withStatus(500)));
        insertUnpaidSubmittedDissolution();

        patchPayment()
                .exchange()
                .expectStatus().isEqualTo(500);

        verify(1, patchRequestedFor(urlPathEqualTo(PRIVATE_TRANSACTION_URI)));
        assertThat(findOnlyDissolution().getPaymentInformation()).isNull();
    }

    @Test
    @DisplayName("returns 500 and rolls back the account payment when the transaction is not found on update")
    void returns500AndRollsBackPaymentWhenTransactionNotFoundOnUpdate() {
        stubFor(patch(urlPathEqualTo(PRIVATE_TRANSACTION_URI)).willReturn(aResponse().withStatus(404)));
        insertUnpaidSubmittedDissolution();

        patchPayment()
                .exchange()
                .expectStatus().isEqualTo(500);

        verify(1, patchRequestedFor(urlPathEqualTo(PRIVATE_TRANSACTION_URI)));
        assertThat(findOnlyDissolution().getPaymentInformation()).isNull();
    }

    @Test
    @DisplayName("returns 404 when the company has no submitted dissolution")
    void returns404WhenNoSubmittedDissolution() {
        insertDissolution(DissolutionStatus.PENDING, aDissolution().withPaymentInformation(null));

        patchPayment()
                .exchange()
                .expectStatus().isNotFound();

        verify(0, patchRequestedFor(urlPathEqualTo(PRIVATE_TRANSACTION_URI)));
        assertThat(findOnlyDissolution().getPaymentInformation()).isNull();
    }

    @Test
    @DisplayName("returns 409 when the transaction is closed")
    void returns409WhenTransactionClosed() {
        stubTransaction(transaction(TransactionStatus.CLOSED));
        insertUnpaidSubmittedDissolution();

        patchPayment()
                .exchange()
                .expectStatus().isEqualTo(409);

        verify(0, patchRequestedFor(urlPathEqualTo(PRIVATE_TRANSACTION_URI)));
        assertThat(findOnlyDissolution().getPaymentInformation()).isNull();
    }

    @Test
    @DisplayName("returns 409 when the transaction belongs to a different company")
    void returns409WhenTransactionBelongsToDifferentCompany() {
        stubTransaction(transaction(TransactionStatus.OPEN, OTHER_COMPANY_NUMBER));
        insertUnpaidSubmittedDissolution();

        patchPayment()
                .exchange()
                .expectStatus().isEqualTo(409);

        verify(0, patchRequestedFor(urlPathEqualTo(PRIVATE_TRANSACTION_URI)));
        assertThat(findOnlyDissolution().getPaymentInformation()).isNull();
    }

    @Test
    @DisplayName("returns 400 when the transaction is not linked to the dissolution")
    void returns400WhenTransactionNotLinked() {
        stubTransaction(unlinkedOpenTransaction());
        insertUnpaidSubmittedDissolution();

        patchPayment()
                .exchange()
                .expectStatus().isBadRequest();

        verify(0, patchRequestedFor(urlPathEqualTo(PRIVATE_TRANSACTION_URI)));
        assertThat(findOnlyDissolution().getPaymentInformation()).isNull();
    }

    @Test
    @DisplayName("returns 422 when the account number and paid at date are missing")
    void returns422WhenRequiredFieldsMissing() {
        insertUnpaidSubmittedDissolution();

        authorisedPatch(PAYMENT_PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("account_number", " "))
                .exchange()
                .expectStatus().isEqualTo(422)
                .expectBody()
                .jsonPath("$.accountNumber").isEqualTo("must not be blank")
                .jsonPath("$.paidAt").isEqualTo("must not be null");

        verify(0, patchRequestedFor(urlPathEqualTo(PRIVATE_TRANSACTION_URI)));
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
}
