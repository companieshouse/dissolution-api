package uk.gov.companieshouse.integration;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.findAll;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.verify;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import tools.jackson.databind.JsonNode;
import uk.gov.companieshouse.api.model.transaction.Transaction;
import uk.gov.companieshouse.api.model.transaction.TransactionStatus;
import uk.gov.companieshouse.fixtures.CreatedByTestDataBuilder;
import uk.gov.companieshouse.fixtures.DissolutionDirectorTestDataBuilder;
import uk.gov.companieshouse.fixtures.DissolutionTestDataBuilder;
import uk.gov.companieshouse.model.dto.email.MessageType;
import uk.gov.companieshouse.model.enums.DissolutionStatus;

class SignatureNotificationIT extends AbstractIntegrationTest {

    private static final String COMPANY_NUMBER = "12345678";
    private static final String SIGNATURE_NOTIFICATION =
            "/company/{companyNumber}/transactions/{transactionId}/dissolution/signatories/{officerId}/signature-notification";
    private static final String OFFICER_ID = "abc123";
    private static final String SIGNATORY_EMAIL = "signatory@mail.com";
    private static final String OTHER_OFFICER_ID = "def456";
    private static final String OTHER_OFFICER_EMAIL = "other@mail.com";
    private static final String UNKNOWN_OFFICER_ID = "unknown-officer";
    private static final String OTHER_COMPANY_NUMBER = "99999";
    private static final String OTHER_USER_ID = "someone-else";

    @BeforeEach
    void stubEmailApi() {
        stubFor(post(SEND_EMAIL_URI).willReturn(aResponse().withStatus(200)));
    }

    @Test
    void resendEmailSendsSigningEmailToTheSignatoryOnTheTransaction() {
        insertDissolution(DissolutionStatus.PENDING);
        stubFor(get(TRANSACTION_URI).willReturn(okJson(toJson(openTransaction()))));

        final HttpStatusCode status = postResendEmail(OFFICER_ID);

        assertThat(status).isEqualTo(HttpStatus.OK);

        final JsonNode sent = sentEmailBody();
        assertThat(sent.get("email_address").asString()).isEqualTo(SIGNATORY_EMAIL);
        assertThat(sent.get("message_type").asString()).isEqualTo(MessageType.SIGNATORY_TO_SIGN.getValue());

        final JsonNode data = jsonMapper.readTree(sent.get("json_data").asString());
        assertThat(data.get("companyNumber").asString()).isEqualTo(COMPANY_NUMBER);
        assertThat(data.get("dissolutionReferenceNumber").asString()).isEqualTo(TRANSACTION_ID);
    }

    @Test
    void resendEmailUsesTheRequestedSignatoryEmailAddress() {
        insertDissolution(DissolutionStatus.PENDING);
        stubFor(get(TRANSACTION_URI).willReturn(okJson(toJson(openTransaction()))));

        final HttpStatusCode status = postResendEmail(OTHER_OFFICER_ID);

        assertThat(status).isEqualTo(HttpStatus.OK);
        assertThat(sentEmailBody().get("email_address").asString()).isEqualTo(OTHER_OFFICER_EMAIL);
    }

    @Test
    void resendEmailIsNotSentWhenUserIsNotTheApplicant() {
        insertDissolution(DissolutionStatus.PENDING);
        stubFor(get(TRANSACTION_URI).willReturn(okJson(toJson(openTransaction()))));

        assertThat(postResendEmail(OTHER_USER_ID, OFFICER_ID)).isEqualTo(HttpStatus.BAD_REQUEST);

        verify(0, postRequestedFor(urlEqualTo(SEND_EMAIL_URI)));
    }

    @Test
    void resendEmailIsNotSentWhenOfficerIsNotASignatory() {
        insertDissolution(DissolutionStatus.PENDING);
        stubFor(get(TRANSACTION_URI).willReturn(okJson(toJson(openTransaction()))));

        assertThat(postResendEmail(UNKNOWN_OFFICER_ID)).isEqualTo(HttpStatus.BAD_REQUEST);

        verify(0, postRequestedFor(urlEqualTo(SEND_EMAIL_URI)));
    }

    @Test
    void resendEmailReturnsNotFoundWhenThereIsNoPendingDissolution() {
        insertDissolution(DissolutionStatus.DRAFT);
        stubFor(get(TRANSACTION_URI).willReturn(okJson(toJson(openTransaction()))));

        assertThat(postResendEmail(OFFICER_ID)).isEqualTo(HttpStatus.NOT_FOUND);

        verify(0, postRequestedFor(urlEqualTo(SEND_EMAIL_URI)));
    }

    @Test
    void resendEmailIsNotSentWhenTransactionIsNotOpen() {
        insertDissolution(DissolutionStatus.PENDING);
        stubFor(get(TRANSACTION_URI).willReturn(okJson(toJson(transaction(TransactionStatus.CLOSED, COMPANY_NUMBER)))));

        assertThat(postResendEmail(OFFICER_ID)).isEqualTo(HttpStatus.CONFLICT);

        verify(0, postRequestedFor(urlEqualTo(SEND_EMAIL_URI)));
    }

    @Test
    void resendEmailIsNotSentWhenTransactionBelongsToDifferentCompany() {
        insertDissolution(DissolutionStatus.PENDING);
        stubFor(get(TRANSACTION_URI).willReturn(okJson(toJson(transaction(TransactionStatus.OPEN, OTHER_COMPANY_NUMBER)))));

        assertThat(postResendEmail(OFFICER_ID)).isEqualTo(HttpStatus.CONFLICT);

        verify(0, postRequestedFor(urlEqualTo(SEND_EMAIL_URI)));
    }

    @Test
    void resendEmailIsNotSentWhenTransactionIsNotLinkedToDissolution() {
        insertDissolution(DissolutionStatus.PENDING);
        stubFor(get(TRANSACTION_URI).willReturn(okJson(toJson(unlinkedOpenTransaction()))));

        assertThat(postResendEmail(OFFICER_ID)).isEqualTo(HttpStatus.BAD_REQUEST);

        verify(0, postRequestedFor(urlEqualTo(SEND_EMAIL_URI)));
    }

    private JsonNode sentEmailBody() {
        final List<LoggedRequest> requests = findAll(postRequestedFor(urlEqualTo(SEND_EMAIL_URI)));
        assertThat(requests).hasSize(1);
        return jsonMapper.readTree(requests.getFirst().getBodyAsString());
    }

    private void insertDissolution(DissolutionStatus status) {
        mongoTemplate.insert(DissolutionTestDataBuilder.aDissolution()
                .withCompanyNumber(COMPANY_NUMBER)
                .withTransactionId(TRANSACTION_ID)
                .withCreatedBy(CreatedByTestDataBuilder.aCreatedBy().withUserId(ERIC_IDENTITY_VALUE).withEmail(ERIC_EMAIL))
                .withDirectors(
                        DissolutionDirectorTestDataBuilder.aDissolutionDirector().withOfficerId(OFFICER_ID).withEmail(SIGNATORY_EMAIL),
                        DissolutionDirectorTestDataBuilder.aDissolutionDirector().withOfficerId(OTHER_OFFICER_ID).withEmail(OTHER_OFFICER_EMAIL))
                .withActive(false)
                .withStatus(status)
                .build());
    }

    private static Transaction openTransaction() {
        return transaction(TransactionStatus.OPEN, COMPANY_NUMBER);
    }

    private static Transaction unlinkedOpenTransaction() {
        return unlinkedTransaction(TransactionStatus.OPEN, COMPANY_NUMBER);
    }

    private HttpStatusCode postResendEmail(String officerId) {
        return postResendEmail(ERIC_IDENTITY_VALUE, officerId);
    }

    private HttpStatusCode postResendEmail(String userId, String officerId) {
        return client.post()
                .uri(SIGNATURE_NOTIFICATION, Map.of("companyNumber", COMPANY_NUMBER,
                        "transactionId", TRANSACTION_ID, "officerId", officerId))
                .headers(h -> h.addAll(ericUserHeaders(userId, COMPANY_NUMBER)))
                .exchange()
                .returnResult(Void.class)
                .getStatus();
    }
}
