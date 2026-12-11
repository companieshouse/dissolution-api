package uk.gov.companieshouse.integration;

import static com.github.tomakehurst.wiremock.client.WireMock.findAll;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.verify;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import java.util.List;
import java.util.Map;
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

/**
 * Tests for the transaction-scoped signature-notification endpoint, which resends the signing email to a signatory.
 *
 * <p>Status codes: 400 when the caller is not the applicant, the officer is not a signatory or the transaction is not
 * linked to the dissolution; 404 when there is no pending dissolution; 409 when the transaction is not open or belongs
 * to another company.
 */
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

    @Test
    void resendEmailSendsSigningEmailToTheSignatoryOnTheTransaction() {
        stubEmailApi();
        insertDissolution(DissolutionStatus.PENDING);
        stubTransaction(openTransaction());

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
        stubEmailApi();
        insertDissolution(DissolutionStatus.PENDING);
        stubTransaction(openTransaction());

        final HttpStatusCode status = postResendEmail(OTHER_OFFICER_ID);

        assertThat(status).isEqualTo(HttpStatus.OK);
        assertThat(sentEmailBody().get("email_address").asString()).isEqualTo(OTHER_OFFICER_EMAIL);
    }

    @Test
    void resendEmailIsNotSentWhenUserIsNotTheApplicant() {
        insertDissolution(DissolutionStatus.PENDING);
        stubTransaction(openTransaction());

        assertThat(postResendEmail(OTHER_USER_ID, OFFICER_ID)).isEqualTo(HttpStatus.BAD_REQUEST);

        verify(0, postRequestedFor(urlEqualTo(SEND_EMAIL_URI)));
    }

    @Test
    void resendEmailIsNotSentWhenOfficerIsNotASignatory() {
        insertDissolution(DissolutionStatus.PENDING);
        stubTransaction(openTransaction());

        assertThat(postResendEmail(UNKNOWN_OFFICER_ID)).isEqualTo(HttpStatus.BAD_REQUEST);

        verify(0, postRequestedFor(urlEqualTo(SEND_EMAIL_URI)));
    }

    @Test
    void resendEmailReturnsNotFoundWhenThereIsNoPendingDissolution() {
        insertDissolution(DissolutionStatus.DRAFT);
        stubTransaction(openTransaction());

        assertThat(postResendEmail(OFFICER_ID)).isEqualTo(HttpStatus.NOT_FOUND);

        verify(0, postRequestedFor(urlEqualTo(SEND_EMAIL_URI)));
    }

    @Test
    void resendEmailIsNotSentWhenTransactionIsNotOpen() {
        insertDissolution(DissolutionStatus.PENDING);
        stubTransaction(transaction(TransactionStatus.CLOSED, COMPANY_NUMBER));

        assertThat(postResendEmail(OFFICER_ID)).isEqualTo(HttpStatus.CONFLICT);

        verify(0, postRequestedFor(urlEqualTo(SEND_EMAIL_URI)));
    }

    @Test
    void resendEmailIsNotSentWhenTransactionBelongsToDifferentCompany() {
        insertDissolution(DissolutionStatus.PENDING);
        stubTransaction(transaction(TransactionStatus.OPEN, OTHER_COMPANY_NUMBER));

        assertThat(postResendEmail(OFFICER_ID)).isEqualTo(HttpStatus.CONFLICT);

        verify(0, postRequestedFor(urlEqualTo(SEND_EMAIL_URI)));
    }

    @Test
    void resendEmailIsNotSentWhenTransactionIsNotLinkedToDissolution() {
        insertDissolution(DissolutionStatus.PENDING);
        stubTransaction(unlinkedOpenTransaction());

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
