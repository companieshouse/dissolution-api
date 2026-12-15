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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.client.RestTestClient;
import uk.gov.companieshouse.api.model.payment.PaymentApi;
import uk.gov.companieshouse.api.model.transaction.Transaction;
import uk.gov.companieshouse.api.model.transaction.TransactionPayment;
import uk.gov.companieshouse.api.model.transaction.TransactionStatus;
import uk.gov.companieshouse.api.util.security.EricConstants;
import uk.gov.companieshouse.api.util.security.Permission;
import uk.gov.companieshouse.api.util.security.SecurityConstants;
import uk.gov.companieshouse.config.FeeConfig;
import uk.gov.companieshouse.fixtures.CompanyOfficerFixtures;
import uk.gov.companieshouse.fixtures.CompanyProfileApiFixtures;
import uk.gov.companieshouse.fixtures.TransactionFixtures;
import uk.gov.companieshouse.fixtures.TransactionTestDataBuilder;
import uk.gov.companieshouse.model.dto.companyofficers.CompanyOfficer;
import uk.gov.companieshouse.model.dto.companyofficers.CompanyOfficersResponse;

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
    private static final String TRANSACTION_ID = TransactionFixtures.TRANSACTION_ID;
    private static final String OFFICER_ID = "abc123";
    private static final String OFFICER_EMAIL = "john@doe.com";
    private static final String PAYMENT_REFERENCE = "pay-ref-123";
    private static final String PAYMENT_LINK = "/transactions/" + TRANSACTION_ID + "/payment";
    private static final String PAYMENT_SESSION_URI = "/payments/" + PAYMENT_REFERENCE;
    private static final String TRANSACTION_URI = "/transactions/" + TRANSACTION_ID;
    private static final String PRIVATE_TRANSACTION_URI = "/private/transactions/" + TRANSACTION_ID;
    private static final String COMPANY_PROFILE_URI = "/company/" + COMPANY_NUMBER;
    private static final String OFFICERS_URI = "/company/" + COMPANY_NUMBER + "/officers";
    private static final String SEND_EMAIL_URI = "/send-email";
    private static final String DOCUMENT_RENDER_URI = "/document-render/store";
    private static final String CREDIT_CARD_PAYMENT_METHOD = "credit-card";

    private static final String DISSOLUTION_PATH = "/company/{companyNumber}/transactions/{transactionId}/dissolution";
    private static final String APPROVE_PATH = DISSOLUTION_PATH + "/approve";
    private static final String INITIATION_PATH = DISSOLUTION_PATH + "/initiation";
    private static final String FILINGS_PATH = "/private/company/{companyNumber}/transactions/{transactionId}/dissolution/filings";

    private static final String ERIC_IDENTITY_VALUE = "user123";
    private static final String ERIC_EMAIL = "user@mail.com";
    private static final String ERIC_ACCESS_TOKEN = "{\"token_type\":\"Bearer\",\"access_token\":\"test-token\",\"expires_in\":3600}";
    private static final String IDENTITY_HEADER_VALUE = "internal-user";
    private static final String ERIC_REQUEST_ID = "XaBcDeF12345";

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
                    .jsonPath("$[0].cost").isEqualTo(feeConfig.getDissolutionCost())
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
        stubFor(get(TRANSACTION_URI).willReturn(okJson(toJson(transaction()))));
        stubOfficers();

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

    private void stubOfficers() {
        final CompanyOfficer officer = CompanyOfficerFixtures.generateCompanyOfficer();
        officer.setLinks(CompanyOfficerFixtures.generateCompanyOfficerLinks(OFFICER_ID));
        final CompanyOfficersResponse response = new CompanyOfficersResponse();
        response.setItems(List.of(officer));
        stubFor(get(urlPathEqualTo(OFFICERS_URI)).willReturn(okJson(toJson(response))));
    }

    private static Transaction transaction() {
        return TransactionTestDataBuilder.aTransaction()
                .withStatus(TransactionStatus.OPEN)
                .withCompanyNumber(COMPANY_NUMBER)
                .withResources(TransactionFixtures.generateTransactionResource(FILING_KIND_DS01, COMPANY_NUMBER))
                .build();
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
                .headers(h -> h.addAll(ericUserHeaders()));
    }

    private RestTestClient.RequestBodySpec authorisedPatch() {
        return client.patch().uri(TransactionPaymentIT.APPROVE_PATH, COMPANY_NUMBER, TRANSACTION_ID)
                .headers(h -> h.addAll(ericUserHeaders()));
    }

    /**
     * Headers for a signed-in user authorised to dissolve the company, as provided by the ERIC gateway.
     */
    private static HttpHeaders ericUserHeaders() {
        final HttpHeaders headers = new HttpHeaders();
        headers.add(EricConstants.ERIC_IDENTITY, ERIC_IDENTITY_VALUE);
        headers.add("ERIC-Authorised-User", ERIC_EMAIL);
        headers.add(HEADER_ERIC_REQUEST_ID, ERIC_REQUEST_ID);
        headers.add(EricConstants.ERIC_AUTHORISED_TOKEN_PERMISSIONS, String.format(
                "%s=%s %s=%s",
                Permission.Key.COMPANY_NUMBER, COMPANY_NUMBER,
                Permission.Key.COMPANY_STATUS, Permission.Value.UPDATE));
        headers.add("ERIC-Access-Token", ERIC_ACCESS_TOKEN);
        return headers;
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
