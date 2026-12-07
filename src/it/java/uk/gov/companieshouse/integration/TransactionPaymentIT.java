package uk.gov.companieshouse.integration;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.verify;
import static uk.gov.companieshouse.model.Constants.FILING_KIND_DS01;
import static uk.gov.companieshouse.model.Constants.HEADER_ERIC_REQUEST_ID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import uk.gov.companieshouse.api.model.payment.PaymentApi;
import uk.gov.companieshouse.api.model.transaction.Transaction;
import uk.gov.companieshouse.api.model.transaction.TransactionPayment;
import uk.gov.companieshouse.api.model.transaction.TransactionStatus;
import uk.gov.companieshouse.api.util.security.EricConstants;
import uk.gov.companieshouse.api.util.security.SecurityConstants;
import uk.gov.companieshouse.config.FeeConfig;
import uk.gov.companieshouse.fixtures.DirectorApprovalTestDataBuilder;
import uk.gov.companieshouse.fixtures.DissolutionDirectorTestDataBuilder;
import uk.gov.companieshouse.fixtures.DissolutionTestDataBuilder;
import uk.gov.companieshouse.fixtures.TransactionFixtures;
import uk.gov.companieshouse.fixtures.TransactionTestDataBuilder;
import uk.gov.companieshouse.model.db.dissolution.Dissolution;
import uk.gov.companieshouse.model.db.dissolution.DissolutionCertificate;
import uk.gov.companieshouse.model.db.payment.PaymentInformation;
import uk.gov.companieshouse.model.enums.DissolutionStatus;
import uk.gov.companieshouse.model.enums.PaymentMethod;

/**
 * Exercises {@code TransactionPaymentService#getPaymentSession} through the filings endpoint. The service is only
 * reached for non-account payments, so these tests use credit card payment information.
 */
class TransactionPaymentIT extends AbstractIntegrationTest {

    @Autowired
    private FeeConfig feeConfig;

    private static final String COMPANY_NUMBER = "10001";
    private static final String TRANSACTION_ID = TransactionFixtures.TRANSACTION_ID;
    private static final String OFFICER_ID = "abc123";
    private static final String CERTIFICATE_BUCKET = "certificates-bucket";
    private static final String CERTIFICATE_KEY = "certificate-key.pdf";
    private static final String PAYMENT_REFERENCE = "pay-ref-123";
    private static final String PAYMENT_LINK = "/transactions/" + TRANSACTION_ID + "/payment";
    private static final String PAYMENT_SESSION_URI = "/payments/" + PAYMENT_REFERENCE;
    private static final String TRANSACTION_URI = "/transactions/" + TRANSACTION_ID;
    private static final String CREDIT_CARD_PAYMENT_METHOD = "credit-card";

    private static final String FILINGS_PATH = "/private/company/{companyNumber}/transactions/{transactionId}/dissolution/filings";

    private static final String IDENTITY_HEADER_VALUE = "internal-user";
    private static final String ERIC_REQUEST_ID = "XaBcDeF12345";

    @BeforeEach
    void stubTransactionApi() {
        stubFor(get(TRANSACTION_URI).willReturn(okJson(toJson(transactionWithPaymentLink()))));
        stubFor(get(PAYMENT_LINK).willReturn(okJson(toJson(transactionPayment()))));
        stubFor(get(PAYMENT_SESSION_URI).willReturn(okJson(toJson(paymentSession()))));
    }

    @Nested
    class GetPaymentSession {

        @Test
        void getFilingsRetrievesPaymentSessionForCreditCardPaymentReference() {
            insertDissolution(creditCardPaymentInformation());

            client.get().uri(FILINGS_PATH, COMPANY_NUMBER, TRANSACTION_ID)
                    .headers(h -> h.addAll(apiKeyHeaders()))
                    .exchange()
                    .expectStatus().isOk()
                    .expectBody()
                    .jsonPath("$.length()").isEqualTo(1)
                    .jsonPath("$[0].kind").exists()
                    .jsonPath("$[0].cost").isEqualTo(feeConfig.getClosingPounds());

            verify(getRequestedFor(urlEqualTo(PAYMENT_SESSION_URI)));
        }

        @Test
        void getFilingsReturnsInternalServerErrorWhenPaymentSessionCannotBeRetrieved() {
            insertDissolution(creditCardPaymentInformation());
            stubFor(get(PAYMENT_SESSION_URI).willReturn(aResponse().withStatus(500)));

            client.get().uri(FILINGS_PATH, COMPANY_NUMBER, TRANSACTION_ID)
                    .headers(h -> h.addAll(apiKeyHeaders()))
                    .exchange()
                    .expectStatus().isEqualTo(500);
        }
    }

    private void insertDissolution(PaymentInformation paymentInformation) {
        final Dissolution dissolution = DissolutionTestDataBuilder.aDissolution()
                .withCompanyNumber(COMPANY_NUMBER)
                .withTransactionId(TRANSACTION_ID)
                .withStatus(DissolutionStatus.SUBMITTED)
                .withActive(false)
                .withPaymentInformation(paymentInformation)
                .withDirectors(approvedDirector())
                .build();
        dissolution.setCertificate(certificate());
        mongoTemplate.insert(dissolution);
    }

    private static DissolutionCertificate certificate() {
        final DissolutionCertificate certificate = new DissolutionCertificate();
        certificate.setBucket(CERTIFICATE_BUCKET);
        certificate.setKey(CERTIFICATE_KEY);
        return certificate;
    }

    private static DissolutionDirectorTestDataBuilder approvedDirector() {
        return DissolutionDirectorTestDataBuilder.aDissolutionDirector()
                .withOfficerId(TransactionPaymentIT.OFFICER_ID)
                .withDirectorApproval(DirectorApprovalTestDataBuilder.aDirectorApproval());
    }

    private static PaymentInformation creditCardPaymentInformation() {
        final PaymentInformation paymentInformation = new PaymentInformation();
        paymentInformation.setMethod(PaymentMethod.CREDIT_CARD);
        return paymentInformation;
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
        paymentSession.setPaymentMethod(TransactionPaymentIT.CREDIT_CARD_PAYMENT_METHOD);
        return paymentSession;
    }

    /**
     * Headers for an internal API-key caller, as used by the filings endpoint.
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
