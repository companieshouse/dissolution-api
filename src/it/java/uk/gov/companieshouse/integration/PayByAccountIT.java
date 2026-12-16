package uk.gov.companieshouse.integration;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.client.RestTestClient;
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

        verify(1, patchRequestedFor(urlPathEqualTo(PRIVATE_TRANSACTION_URI)).withQueryParam("force", equalTo("true")));
        assertThat(findOnlyDissolution().getPaymentInformation())
                .returns(PaymentMethod.ACCOUNT, PaymentInformation::getMethod)
                .returns(ACCOUNT_NUMBER, PaymentInformation::getAccountNumber)
                .returns(PAID_AT, PaymentInformation::getDateTime);
    }

    @Test
    void patchPaymentByAccountIsAtomicOperation() {
        stubFor(patch(urlPathEqualTo(PRIVATE_TRANSACTION_URI)).willReturn(aResponse().withStatus(500)));
        insertUnpaidSubmittedDissolution();

        patchPayment()
                .exchange()
                .expectStatus().isEqualTo(500);

        verify(1, patchRequestedFor(urlPathEqualTo(PRIVATE_TRANSACTION_URI)));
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
