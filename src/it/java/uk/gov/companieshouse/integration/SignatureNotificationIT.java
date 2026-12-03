package uk.gov.companieshouse.integration;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.findAll;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static uk.gov.companieshouse.model.Constants.FILING_KIND_DS01;
import static uk.gov.companieshouse.model.Constants.HEADER_ERIC_REQUEST_ID;

import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import tools.jackson.databind.JsonNode;
import uk.gov.companieshouse.api.model.transaction.Transaction;
import uk.gov.companieshouse.api.model.transaction.TransactionStatus;
import uk.gov.companieshouse.api.util.security.EricConstants;
import uk.gov.companieshouse.api.util.security.Permission;
import uk.gov.companieshouse.fixtures.CreatedByTestDataBuilder;
import uk.gov.companieshouse.fixtures.DissolutionDirectorTestDataBuilder;
import uk.gov.companieshouse.fixtures.DissolutionTestDataBuilder;
import uk.gov.companieshouse.fixtures.TransactionFixtures;
import uk.gov.companieshouse.fixtures.TransactionTestDataBuilder;
import uk.gov.companieshouse.model.dto.email.MessageType;
import uk.gov.companieshouse.model.enums.DissolutionStatus;

class SignatureNotificationIT extends AbstractIntegrationTest {

    private static final String COMPANY_NUMBER = "12345678";
    private static final String TRANSACTION_ID = TransactionFixtures.TRANSACTION_ID;
    private static final String SIGNATURE_NOTIFICATION =
            "/company/{companyNumber}/transactions/{transactionId}/dissolution/signatories/{officerId}/signature-notification";
    private static final String TRANSACTION_URI = "/transactions/" + TRANSACTION_ID;
    private static final String SEND_EMAIL_URI = "/send-email";
    private static final String OFFICER_ID = "abc123";
    private static final String SIGNATORY_EMAIL = "signatory@mail.com";
    private static final String OTHER_OFFICER_ID = "def456";
    private static final String OTHER_OFFICER_EMAIL = "other@mail.com";
    private static final String ERIC_IDENTITY_VALUE = "user123";
    private static final String ERIC_EMAIL = "user@mail.com";
    private static final String ERIC_REQUEST_ID = "XaBcDeF12345";
    private static final String ERIC_ACCESS_TOKEN = "{\"token_type\":\"Bearer\",\"access_token\":\"test-token\",\"expires_in\":3600}";

    @BeforeEach
    void stubEmailApi() {
        stubFor(post(SEND_EMAIL_URI).willReturn(aResponse().withStatus(200)));
    }

    @Test
    void resendEmailSendsSigningEmailToTheSignatoryOnTheTransaction() {
        insertDissolution();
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
        insertDissolution();
        stubFor(get(TRANSACTION_URI).willReturn(okJson(toJson(openTransaction()))));

        final HttpStatusCode status = postResendEmail(OTHER_OFFICER_ID);

        assertThat(status).isEqualTo(HttpStatus.OK);
        assertThat(sentEmailBody().get("email_address").asString()).isEqualTo(OTHER_OFFICER_EMAIL);
    }

    private JsonNode sentEmailBody() {
        final List<LoggedRequest> requests = findAll(postRequestedFor(urlEqualTo(SEND_EMAIL_URI)));
        assertThat(requests).hasSize(1);
        return jsonMapper.readTree(requests.getFirst().getBodyAsString());
    }

    private void insertDissolution() {
        mongoTemplate.insert(DissolutionTestDataBuilder.aDissolution()
                .withCompanyNumber(COMPANY_NUMBER)
                .withTransactionId(TRANSACTION_ID)
                .withCreatedBy(CreatedByTestDataBuilder.aCreatedBy().withUserId(ERIC_IDENTITY_VALUE).withEmail(ERIC_EMAIL))
                .withDirectors(
                        DissolutionDirectorTestDataBuilder.aDissolutionDirector().withOfficerId(OFFICER_ID).withEmail(SIGNATORY_EMAIL),
                        DissolutionDirectorTestDataBuilder.aDissolutionDirector().withOfficerId(OTHER_OFFICER_ID).withEmail(OTHER_OFFICER_EMAIL))
                .withActive(false)
                .withStatus(DissolutionStatus.PENDING)
                .build());
    }

    private static Transaction openTransaction() {
        return TransactionTestDataBuilder.aTransaction()
                .withStatus(TransactionStatus.OPEN)
                .withCompanyNumber(COMPANY_NUMBER)
                .withResources(TransactionFixtures.generateTransactionResource(FILING_KIND_DS01, COMPANY_NUMBER))
                .build();
    }

    private HttpStatusCode postResendEmail(String officerId) {
        return client.post()
                .uri(SIGNATURE_NOTIFICATION, Map.of("companyNumber", COMPANY_NUMBER,
                        "transactionId", TRANSACTION_ID, "officerId", officerId))
                .headers(h -> h.addAll(ericUserHeaders()))
                .exchange()
                .returnResult(Void.class)
                .getStatus();
    }

    /**
     * Headers for a signed-in user, as provided by the ERIC gateway. The authorised user's email must match the
     * dissolution's createdBy email for the applicant check to pass.
     */
    private static HttpHeaders ericUserHeaders() {
        final HttpHeaders headers = new HttpHeaders();
        headers.add(EricConstants.ERIC_IDENTITY, ERIC_IDENTITY_VALUE);
        headers.add("ERIC-Authorised-User", ERIC_EMAIL);
        headers.add(HEADER_ERIC_REQUEST_ID, ERIC_REQUEST_ID);
        headers.add(EricConstants.ERIC_AUTHORISED_TOKEN_PERMISSIONS, String.format(
                "%s=%s %s=%s",
                Permission.Key.COMPANY_NUMBER, COMPANY_NUMBER,
                Permission.Key.COMPANY_STATUS, Permission.Value.UPDATE
        ));
        headers.add("ERIC-Access-Token", ERIC_ACCESS_TOKEN);
        return headers;
    }
}
