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

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.client.RestTestClient;
import uk.gov.companieshouse.api.model.payment.PaymentApi;
import uk.gov.companieshouse.api.model.transaction.Transaction;
import uk.gov.companieshouse.api.model.transaction.TransactionPayment;
import uk.gov.companieshouse.api.model.transaction.TransactionStatus;
import uk.gov.companieshouse.config.FeeConfig;
import uk.gov.companieshouse.fixtures.CompanyProfileApiFixtures;
import uk.gov.companieshouse.fixtures.TransactionFixtures;
import uk.gov.companieshouse.fixtures.TransactionTestDataBuilder;

/**
 * Exercises the payment resolution performed by the filings endpoint for credit card payments, which retrieves the
 * payment session via {@code TransactionPaymentService#getPaymentSession}. The dissolution is created and submitted
 * through the transaction-scoped endpoints, so the filing is produced from the same flow a real user follows. The
 * filing should carry the payment reference and no account number.
 */
class TransactionPaymentIT extends AbstractIntegrationTest {

    @Autowired
    private FeeConfig feeConfig;

    private static final String COMPANY_NUMBER = "10001";
    private static final String OFFICER_ID = "abc123";
    private static final String OFFICER_EMAIL = "john@doe.com";
    private static final String PAYMENT_REFERENCE = "pay-ref-123";
    private static final String PAYMENT_LINK = "/transactions/" + TRANSACTION_ID + "/payment";
    private static final String PAYMENT_SESSION_URI = "/payments/" + PAYMENT_REFERENCE;
    private static final String COMPANY_PROFILE_URI = "/company/" + COMPANY_NUMBER;
    private static final String OFFICERS_URI = "/company/" + COMPANY_NUMBER + "/officers";
    private static final String DOCUMENT_RENDER_URI = "/document-render/store";
    private static final String CREDIT_CARD_PAYMENT_METHOD = "credit-card";

    private static final String FILINGS_PATH = "/private/company/{companyNumber}/transactions/{transactionId}/dissolution/filings";

    @BeforeEach
    void stubApis() {
        stubFor(get(PAYMENT_LINK).willReturn(okJson(toJson(transactionPayment()))));
        stubFor(get(PAYMENT_SESSION_URI).willReturn(okJson(toJson(paymentSession()))));
        stubFor(get(COMPANY_PROFILE_URI).willReturn(okJson(toJson(CompanyProfileApiFixtures.generateCompanyProfileApi()))));
        stubFor(patch(PRIVATE_TRANSACTION_URI).willReturn(noContent()));
        stubFor(post(SEND_EMAIL_URI).willReturn(aResponse().withStatus(200)));
        stubFor(post(DOCUMENT_RENDER_URI).willReturn(aResponse()
                .withStatus(201)
                .withHeader("Location", "s3://some-pdf-bucket/certificate.pdf")));
    }

    @Nested
    class GetPaymentSession {

        @Test
        void getFilingsRetrievesPaymentSessionForCreditCardPaymentReference() {
            submitDissolutionWithCreditCardPayment();

            client.get().uri(FILINGS_PATH, COMPANY_NUMBER, TRANSACTION_ID)
                    .headers(h -> h.addAll(apiKeyHeaders()))
                    .exchange()
                    .expectStatus().isOk()
                    .expectBody()
                    .jsonPath("$.length()").isEqualTo(1)
                    .jsonPath("$[0].kind").exists()
                    .jsonPath("$[0].cost").isEqualTo(feeConfig.getClosingPounds())
                    .jsonPath("$[0].data.payment_method").isEqualTo(CREDIT_CARD_PAYMENT_METHOD)
                    .jsonPath("$[0].data.payment_reference").isEqualTo(PAYMENT_REFERENCE)
                    .jsonPath("$[0].data.account_number").doesNotExist();

            verify(getRequestedFor(urlEqualTo(PAYMENT_LINK)));
            verify(getRequestedFor(urlEqualTo(PAYMENT_SESSION_URI)));
        }

        @Test
        void getFilingsReturnsInternalServerErrorWhenPaymentSessionCannotBeRetrieved() {
            submitDissolutionWithCreditCardPayment();
            stubFor(get(PAYMENT_SESSION_URI).willReturn(aResponse().withStatus(500)));

            client.get().uri(FILINGS_PATH, COMPANY_NUMBER, TRANSACTION_ID)
                    .headers(h -> h.addAll(apiKeyHeaders()))
                    .exchange()
                    .expectStatus().isEqualTo(500);
        }
    }

    /**
     * Creates a draft dissolution, initiates it for the sole officer and approves it, so that it is submitted and
     * has a certificate. The transaction is then closed and linked to its payment, as it would be once the user has
     * paid.
     */
    private void submitDissolutionWithCreditCardPayment() {
        stubFor(get(TRANSACTION_URI).willReturn(okJson(toJson(transaction(TransactionStatus.OPEN, COMPANY_NUMBER)))));
        stubFor(get(urlPathEqualTo(OFFICERS_URI)).willReturn(okJson(toJson(officersResponse(OFFICER_ID)))));

        authorisedPost(DISSOLUTION_PATH)
                .exchange()
                .expectStatus().isCreated();

        authorisedPost(INITIATION_PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("directors", List.of(Map.of("officer_id", OFFICER_ID, "email", OFFICER_EMAIL))))
                .exchange()
                .expectStatus().isNoContent();

        authorisedPatch()
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("officer_id", OFFICER_ID, "has_approved", true, "ip_address", "127.0.0.1"))
                .exchange()
                .expectStatus().isNoContent();

        stubFor(get(TRANSACTION_URI).willReturn(okJson(toJson(transactionWithPaymentLink()))));
    }

    private static Transaction transactionWithPaymentLink() {
        return TransactionTestDataBuilder.aTransaction()
                .withStatus(TransactionStatus.CLOSED)
                .withCompanyNumber(COMPANY_NUMBER)
                .withResources(TransactionFixtures.generateTransactionResource(FILING_KIND_DS01, COMPANY_NUMBER))
                .withPaymentLink(PAYMENT_LINK)
                .build();
    }

    private static TransactionPayment transactionPayment() {
        final TransactionPayment payment = new TransactionPayment();
        payment.setPaymentReference(PAYMENT_REFERENCE);
        return payment;
    }

    private static PaymentApi paymentSession() {
        final PaymentApi paymentSession = new PaymentApi();
        paymentSession.setPaymentMethod(CREDIT_CARD_PAYMENT_METHOD);
        return paymentSession;
    }

    private RestTestClient.RequestBodySpec authorisedPost(String path) {
        return client.post().uri(path, COMPANY_NUMBER, TRANSACTION_ID)
                .headers(h -> h.addAll(ericUserHeaders(ERIC_IDENTITY_VALUE, COMPANY_NUMBER)));
    }

    private RestTestClient.RequestBodySpec authorisedPatch() {
        return client.patch().uri(APPROVE_PATH, COMPANY_NUMBER, TRANSACTION_ID)
                .headers(h -> h.addAll(ericUserHeaders(ERIC_IDENTITY_VALUE, COMPANY_NUMBER)));
    }
}
