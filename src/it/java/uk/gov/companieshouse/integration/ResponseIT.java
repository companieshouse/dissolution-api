package uk.gov.companieshouse.integration;


import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.findAll;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.verify;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import static org.assertj.core.api.Assertions.assertThat;
import static uk.gov.companieshouse.fixtures.DissolutionTestDataBuilder.aDissolution;

import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import tools.jackson.databind.JsonNode;
import uk.gov.companieshouse.api.util.security.EricConstants;
import uk.gov.companieshouse.api.util.security.SecurityConstants;
import uk.gov.companieshouse.fixtures.ChipsFixtures;
import uk.gov.companieshouse.model.db.dissolution.Dissolution;
import uk.gov.companieshouse.model.db.payment.PaymentInformation;
import uk.gov.companieshouse.model.dto.chips.ChipsResponseCreateRequest;
import uk.gov.companieshouse.model.dto.chips.RejectReason;
import uk.gov.companieshouse.model.dto.email.MessageType;
import uk.gov.companieshouse.model.enums.PaymentMethod;
import uk.gov.companieshouse.model.enums.VerdictResult;

class ResponseIT extends AbstractIntegrationTest {

    private static final String SUBMISSION_REFERENCE = "XYZ456";
    private static final String APPLICANT_EMAIL = "applicant@example.com";
    private static final String FINANCE_EMAIL = "finance@example.com";
    private static final String PAYMENT_REFERENCE = "ABCDEFGH1234567";
    private static final String RESPONSE_PATH = "/dissolution-request/response";
    private static final String REFUND_PATH = "/payments/" + PAYMENT_REFERENCE + "/refunds";
    private static final String SEND_EMAIL_URI = "/send-email";
    private static final String IDENTITY_HEADER_VALUE = "internal-user";
    private static final String REFUND_JSON = """
            {"refund_id":"REF123","created_date_time":"2025-01-01T10:00:00","amount":1300}
            """;

    @BeforeEach
    void stubDependencies() {
        stubFor(post(urlEqualTo(SEND_EMAIL_URI)).willReturn(aResponse().withStatus(200)));
    }

    @Test
    void postResponse_acceptedVerdict_returnsOkAndStoresVerdictAndSendsAcceptedEmail() {
        mongoTemplate.insert(aDissolution()
            .withApplicationReference(SUBMISSION_REFERENCE)
            .withCreatedByEmail(APPLICANT_EMAIL)
            .build());

        ChipsResponseCreateRequest request = ChipsFixtures.generateChipsResponseCreateRequest();
        request.setStatus(VerdictResult.ACCEPTED);

        HttpStatusCode status = postResponse(ericApiKeyHeaders(), request);

        assertThat(status).isEqualTo(HttpStatus.OK);

        Dissolution stored = findStoredDissolution();
        assertThat(stored.getActive()).isFalse();
        assertThat(stored.getVerdict().getResult()).isEqualTo(VerdictResult.ACCEPTED);
        assertThat(stored.getVerdict().getDateTime()).isNotNull();

        List<JsonNode> sent = sentEmails();
        assertThat(sent).hasSize(1);
        assertThat(sent.getFirst().get("email_address").asString()).isEqualTo(APPLICANT_EMAIL);
        assertThat(sent.getFirst().get("message_type").asString()).isEqualTo(MessageType.APPLICATION_ACCEPTED.getValue());
    }

    @Test
    void postResponse_rejectedCreditCardVerdict_refundsPaymentStoresRefundAndSendsRejectedEmail() {
        mongoTemplate.insert(aDissolution()
            .withApplicationReference(SUBMISSION_REFERENCE)
            .withCreatedByEmail(APPLICANT_EMAIL)
            .withPaymentInformation(creditCardPayment())
            .build());
        stubRefund(200, REFUND_JSON);

        HttpStatusCode status = postResponse(ericApiKeyHeaders(), rejectedRequest());

        assertThat(status).isEqualTo(HttpStatus.OK);

        List<LoggedRequest> refundRequests =
            findAll(postRequestedFor(urlEqualTo(REFUND_PATH)));
        assertThat(refundRequests).hasSize(1);
        assertThat(refundRequests.getFirst().getBodyAsString()).contains("\"amount\":1300");

        Dissolution stored = findStoredDissolution();
        assertThat(stored.getActive()).isFalse();
        assertThat(stored.getVerdict().getResult()).isEqualTo(VerdictResult.REJECTED);
        assertThat(stored.getVerdict().getRejectReasons()).hasSize(1);
        assertThat(stored.getVerdict().getRejectReasons().getFirst().getTextEnglish()).isEqualTo("some reject reason");
        assertThat(stored.getPaymentInformation().getRefund().getRefundId()).isEqualTo("REF123");
        assertThat(stored.getPaymentInformation().getRefund().getAmount()).isEqualTo(1300);

        List<JsonNode> sent = sentEmails();
        assertThat(sent)
            .extracting(email -> email.get("email_address").asString())
            .containsExactly(APPLICANT_EMAIL);
        assertThat(sent.getFirst().get("message_type").asString()).isEqualTo(MessageType.APPLICATION_REJECTED.getValue());
    }

    @Test
    void postResponse_rejectedCreditCardVerdictWhenRefundFails_sendsRejectionEmailToFinance() {
        mongoTemplate.insert(aDissolution()
            .withApplicationReference(SUBMISSION_REFERENCE)
            .withCreatedByEmail(APPLICANT_EMAIL)
            .withPaymentInformation(creditCardPayment())
            .build());
        stubRefund(500, "");

        HttpStatusCode status = postResponse(ericApiKeyHeaders(), rejectedRequest());

        assertThat(status).isEqualTo(HttpStatus.OK);

        Dissolution stored = findStoredDissolution();
        assertThat(stored.getActive()).isFalse();
        assertThat(stored.getVerdict().getResult()).isEqualTo(VerdictResult.REJECTED);
        assertThat(stored.getPaymentInformation().getRefund()).isNull();

        assertThat(sentEmails())
            .extracting(email -> email.get("email_address").asString())
            .contains(FINANCE_EMAIL);
    }

    @Test
    void postResponse_unknownSubmissionReference_returnsNotFoundAndStoresNothing() {
        mongoTemplate.insert(aDissolution()
            .withApplicationReference("OTHER999")
            .withCreatedByEmail(APPLICANT_EMAIL)
            .build());

        HttpStatusCode status = postResponse(ericApiKeyHeaders(), rejectedRequest());

        assertThat(status).isEqualTo(HttpStatus.NOT_FOUND);

        Dissolution unchanged = mongoTemplate.findOne(
            Query.query(Criteria.where("data.application.reference").is("OTHER999")), Dissolution.class);
        assertThat(unchanged).isNotNull();
        assertThat(unchanged.getActive()).isTrue();
        assertThat(unchanged.getVerdict().getResult()).isNull();
        verify(0, postRequestedFor(urlEqualTo(SEND_EMAIL_URI)));
    }

    @Test
    void postResponse_withoutEricIdentity_returnsUnauthorised() {
        HttpHeaders headers = ericApiKeyHeaders();
        headers.remove(EricConstants.ERIC_IDENTITY);

        HttpStatusCode status = postResponse(headers, ChipsFixtures.generateChipsResponseCreateRequest());

        assertThat(status).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void postResponse_withWrongIdentityType_returnsForbidden() {
        HttpHeaders headers = ericApiKeyHeaders();
        headers.set(EricConstants.ERIC_IDENTITY_TYPE, "oauth2");

        HttpStatusCode status = postResponse(headers, ChipsFixtures.generateChipsResponseCreateRequest());

        assertThat(status).isEqualTo(HttpStatus.FORBIDDEN);
    }

    private HttpStatusCode postResponse(HttpHeaders headers, ChipsResponseCreateRequest body) {
        return client.post().uri(RESPONSE_PATH)
            .headers(h -> h.addAll(headers))
            .contentType(MediaType.APPLICATION_JSON)
            .body(toJson(body))
            .exchange()
            .returnResult(Void.class)
            .getStatus();
    }

    private List<JsonNode> sentEmails() {
        return findAll(postRequestedFor(urlEqualTo(SEND_EMAIL_URI)))
            .stream()
            .map(request -> jsonMapper.readTree(request.getBodyAsString()))
            .toList();
    }

    private void stubRefund(int status, String body) {
        stubFor(post(urlEqualTo(REFUND_PATH)).willReturn(aResponse()
            .withStatus(status)
            .withHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
            .withBody(body)));
    }

    private ChipsResponseCreateRequest rejectedRequest() {
        ChipsResponseCreateRequest request = ChipsFixtures.generateChipsResponseCreateRequest();
        request.setStatus(VerdictResult.REJECTED);
        request.setRejectReasons(new RejectReason[]{ChipsFixtures.generateChipsRejectReason()});
        return request;
    }

    private PaymentInformation creditCardPayment() {
        PaymentInformation paymentInformation = new PaymentInformation();
        paymentInformation.setMethod(PaymentMethod.CREDIT_CARD);
        paymentInformation.setReference(PAYMENT_REFERENCE);
        paymentInformation.setDateTime(LocalDateTime.now());
        return paymentInformation;
    }

    private Dissolution findStoredDissolution() {
        Dissolution stored = mongoTemplate.findOne(
            Query.query(Criteria.where("data.application.reference").is(SUBMISSION_REFERENCE)), Dissolution.class);
        assertThat(stored).isNotNull();
        return stored;
    }

    /**
     * Headers for an internal API-key caller, as used by the response endpoint.
     */
    private static HttpHeaders ericApiKeyHeaders() {
        final HttpHeaders headers = new HttpHeaders();
        headers.add(EricConstants.ERIC_IDENTITY, IDENTITY_HEADER_VALUE);
        headers.add(EricConstants.ERIC_IDENTITY_TYPE, SecurityConstants.API_KEY_IDENTITY_TYPE);
        headers.add(EricConstants.ERIC_AUTHORISED_KEY_ROLES, SecurityConstants.INTERNAL_USER_ROLE);
        return headers;
    }
}