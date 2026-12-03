package uk.gov.companieshouse.integration;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.moreThanOrExactly;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.verify;
import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.client.RestTestClient;
import uk.gov.companieshouse.api.util.security.EricConstants;
import uk.gov.companieshouse.api.util.security.SecurityConstants;
import uk.gov.companieshouse.fixtures.DissolutionTestDataBuilder;
import uk.gov.companieshouse.model.db.dissolution.Dissolution;
import uk.gov.companieshouse.model.enums.ApplicationStatus;
import uk.gov.companieshouse.model.enums.PaymentMethod;
import uk.gov.companieshouse.model.enums.SubmissionStatus;

class PaymentIT extends AbstractIntegrationTest {

    private static final String PAYMENT_PATH = "/dissolution-request/{application-reference}/payment";
    private static final String SEND_EMAIL_URI = "/send-email";
    private static final String APPLICATION_REFERENCE = "PAYREF000001";
    private static final String COMPANY_NUMBER = "12345678";
    private static final String PAYMENT_REFERENCE = "ABCDEFGH1234567";
    private static final String IDENTITY_HEADER_VALUE = "internal-user";

    @BeforeEach
    void stubDependencies() {
        stubFor(post(SEND_EMAIL_URI).willReturn(aResponse().withStatus(200)));
    }

    @Test
    void getPayment_returnsOk_withPaymentDetails() {
        insertDissolution(ApplicationStatus.PENDING_PAYMENT);

        client.get().uri(PAYMENT_PATH, APPLICATION_REFERENCE)
                .headers(h -> h.addAll(apiKeyHeaders()))
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.company_number").isEqualTo(COMPANY_NUMBER)
                .jsonPath("$.links.self").isEqualTo("/dissolution-request/" + APPLICATION_REFERENCE + "/payment")
                .jsonPath("$.items.length()").isEqualTo(1)
                .jsonPath("$.items[0].amount").isNotEmpty();
    }

    @Test
    void getPayment_returnsNotFound_whenApplicationDoesNotExist() {
        client.get().uri(PAYMENT_PATH, "UNKNOWNREF0001")
                .headers(h -> h.addAll(apiKeyHeaders()))
                .exchange()
                .expectStatus().isNotFound();
    }

    @Test
    void getPayment_returnsUnauthorised_whenEricIdentityIsMissing() {
        insertDissolution(ApplicationStatus.PENDING_PAYMENT);
        final HttpHeaders headers = apiKeyHeaders();
        headers.remove(EricConstants.ERIC_IDENTITY);

        client.get().uri(PAYMENT_PATH, APPLICATION_REFERENCE)
                .headers(h -> h.addAll(headers))
                .exchange()
                .expectStatus().isUnauthorized();
    }

    @Test
    void patchPayment_paid_returnsNoContent_updatesDocumentAndSendsEmails() {
        insertDissolution(ApplicationStatus.PENDING_PAYMENT);

        patchPayment(APPLICATION_REFERENCE, paidBody())
                .expectStatus().isNoContent();

        final Dissolution dissolution = findDissolution();
        assertThat(dissolution.getData().getApplication().getStatus()).isEqualTo(ApplicationStatus.PAID);
        assertThat(dissolution.getPaymentInformation().getReference()).isEqualTo(PAYMENT_REFERENCE);
        assertThat(dissolution.getPaymentInformation().getMethod()).isEqualTo(PaymentMethod.CREDIT_CARD);
        assertThat(dissolution.getPaymentInformation().getDateTime()).isNotNull();
        assertThat(dissolution.getSubmission()).isNotNull();
        assertThat(dissolution.getSubmission().getStatus()).isEqualTo(SubmissionStatus.PENDING);
        assertThat(dissolution.getSubmission().getRetryCounter()).isZero();
        assertThat(dissolution.getSubmission().getDateTime()).isNull();

        verify(moreThanOrExactly(1), postRequestedFor(urlEqualTo(SEND_EMAIL_URI)));
    }

    @Test
    void patchPayment_notPaid_returnsNoContent_storesReferenceOnly() {
        insertDissolution(ApplicationStatus.PENDING_PAYMENT);

        patchPayment(APPLICATION_REFERENCE, "{\"status\":\"failed\",\"payment_reference\":\"FAILREF0000001\"}")
                .expectStatus().isNoContent();

        final Dissolution dissolution = findDissolution();
        assertThat(dissolution.getPaymentInformation().getReference()).isEqualTo("FAILREF0000001");
        assertThat(dissolution.getData().getApplication().getStatus()).isEqualTo(ApplicationStatus.PENDING_PAYMENT);

        verify(0, postRequestedFor(urlEqualTo(SEND_EMAIL_URI)));
    }

    @Test
    void patchPayment_returnsBadRequest_whenApplicationIsNotPendingPayment() {
        insertDissolution(ApplicationStatus.PENDING_APPROVAL);

        patchPayment(APPLICATION_REFERENCE, paidBody())
                .expectStatus().isBadRequest();

        final Dissolution dissolution = findDissolution();
        assertThat(dissolution.getData().getApplication().getStatus()).isEqualTo(ApplicationStatus.PENDING_APPROVAL);
        assertThat(dissolution.getPaymentInformation().getReference()).isNull();

        verify(0, postRequestedFor(urlEqualTo(SEND_EMAIL_URI)));
    }

    @Test
    void patchPayment_returnsBadRequest_whenReferenceAndAccountNumberBothProvided() {
        insertDissolution(ApplicationStatus.PENDING_PAYMENT);

        patchPayment(APPLICATION_REFERENCE,
                "{\"status\":\"paid\",\"payment_reference\":\"" + PAYMENT_REFERENCE + "\","
                        + "\"paid_at\":" + System.currentTimeMillis() + ","
                        + "\"payment_method\":\"account\",\"account_number\":\"ACC12345\"}")
                .expectStatus().isBadRequest();

        final Dissolution dissolution = findDissolution();
        assertThat(dissolution.getData().getApplication().getStatus()).isEqualTo(ApplicationStatus.PENDING_PAYMENT);

        verify(0, postRequestedFor(urlEqualTo(SEND_EMAIL_URI)));
    }

    @Test
    void patchPayment_returnsNotFound_whenApplicationDoesNotExist() {
        patchPayment("UNKNOWNREF0001", paidBody())
                .expectStatus().isNotFound();

        verify(0, postRequestedFor(urlEqualTo(SEND_EMAIL_URI)));
    }

    private void insertDissolution(ApplicationStatus status) {
        mongoTemplate.insert(DissolutionTestDataBuilder.aDissolution()
            .withApplicationReference(APPLICATION_REFERENCE)
            .withApplicationStatus(status)
            .withCompanyNumber(COMPANY_NUMBER)
            .withCompanyName("Companies House")
            .withCreatedByEmail("user@mail.com")
            .build());
    }

    private Dissolution findDissolution() {
        return mongoTemplate.findOne(
            Query.query(Criteria.where("data.application.reference").is(APPLICATION_REFERENCE)),
            Dissolution.class);
    }

    private String paidBody() {
        return "{\"status\":\"paid\",\"payment_reference\":\"" + PAYMENT_REFERENCE + "\","
            + "\"paid_at\":" + System.currentTimeMillis() + ","
            + "\"payment_method\":\"credit-card\"}";
    }

    private RestTestClient.ResponseSpec patchPayment(String reference, String jsonBody) {
        return client.patch().uri(PAYMENT_PATH, reference)
                .headers(h -> h.addAll(apiKeyHeaders()))
                .contentType(MediaType.APPLICATION_JSON)
                .body(jsonBody)
                .exchange();
    }

    /**
     * Headers for an internal API-key caller, as used by the payment endpoints.
     */
    private static HttpHeaders apiKeyHeaders() {
        final HttpHeaders headers = new HttpHeaders();
        headers.add(EricConstants.ERIC_IDENTITY, IDENTITY_HEADER_VALUE);
        headers.add(EricConstants.ERIC_IDENTITY_TYPE, SecurityConstants.API_KEY_IDENTITY_TYPE);
        headers.add(EricConstants.ERIC_AUTHORISED_KEY_ROLES, SecurityConstants.INTERNAL_USER_ROLE);
        return headers;
    }
}