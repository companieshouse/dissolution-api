package uk.gov.companieshouse.integration;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.findAll;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.verify;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import tools.jackson.databind.JsonNode;
import uk.gov.companieshouse.api.util.security.EricConstants;
import uk.gov.companieshouse.api.util.security.Permission;
import uk.gov.companieshouse.api.util.security.SecurityConstants;
import uk.gov.companieshouse.fixtures.DissolutionTestDataBuilder;
import uk.gov.companieshouse.model.db.dissolution.Dissolution;
import uk.gov.companieshouse.model.dto.email.MessageType;

class ResendEmailIT extends AbstractIntegrationTest {

    private static final String COMPANY_NUMBER = "12345678";
    private static final String SIGNATORY_EMAIL = "signatory@mail.com";
    private static final String SEND_EMAIL_URI = "/send-email";
    private static final String RESEND_EMAIL_PATH = "/dissolution-request/{companyNumber}/resend-email/{emailAddress}";
    private static final String IDENTITY_HEADER_VALUE = "internal-user";
    private static final String USER_ID = "user123";
    private static final String USER_EMAIL = "user@mail.com";
    private static final String ERIC_REQUEST_ID = "XaBcDeF12345";
    private static final String ERIC_ACCESS_TOKEN = "{\"token_type\":\"Bearer\",\"access_token\":\"test-token\",\"expires_in\":3600}";

    @BeforeEach
    void stubEmailApi() {
        stubFor(post(SEND_EMAIL_URI).willReturn(aResponse().withStatus(200)));
    }

    @Test
    void resendEmailSendsSignatoryEmailForActiveDissolution() {
        aDissolution(true);

        final HttpStatusCode status = postResendEmail(ericApiKeyHeaders());

        assertThat(status).isEqualTo(HttpStatus.OK);

        final JsonNode sent = sentEmailBody();
        assertThat(sent.get("email_address").asString()).isEqualTo(SIGNATORY_EMAIL);
        assertThat(sent.get("message_type").asString()).isEqualTo(MessageType.SIGNATORY_TO_SIGN.getValue());

        final JsonNode data = jsonMapper.readTree(sent.get("json_data").asString());
        assertThat(data.get("companyNumber").asString()).isEqualTo(COMPANY_NUMBER);
        assertThat(data.get("dissolutionReferenceNumber").asString()).isEqualTo("ABC123");

        final List<Dissolution> stored = mongoTemplate.findAll(Dissolution.class);
        assertThat(stored).hasSize(1);
        assertThat(stored.getFirst().getActive()).isTrue();
        assertThat(stored.getFirst().getCompany().getNumber()).isEqualTo(COMPANY_NUMBER);
    }

    @Test
    void resendEmailReturnsNotFoundWhenNoDissolutionExists() {
        final HttpStatusCode status = postResendEmail(ericApiKeyHeaders());

        assertThat(status).isEqualTo(HttpStatus.NOT_FOUND);
        assertNoEmailSent();
    }

    @Test
    void resendEmailReturnsNotFoundWhenDissolutionIsInactive() {
        aDissolution(false);

        final HttpStatusCode status = postResendEmail(ericApiKeyHeaders());

        assertThat(status).isEqualTo(HttpStatus.NOT_FOUND);
        assertNoEmailSent();
    }

    @Test
    void resendEmailReturnsUnauthorisedWhenNoIdentityHeaders() {
        aDissolution(true);

        final HttpStatusCode status = postResendEmail(new HttpHeaders());

        assertThat(status).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertNoEmailSent();
    }

    @Test
    void resendEmailReturnsForbiddenForUserIdentity() {
        aDissolution(true);

        final HttpStatusCode status = postResendEmail(ericUserHeaders());

        assertThat(status).isEqualTo(HttpStatus.FORBIDDEN);
        assertNoEmailSent();
    }

    @Test
    void resendEmailReturnsForbiddenForApiKeyWithoutInternalRole() {
        aDissolution(true);
        final HttpHeaders headers = ericApiKeyHeaders();
        headers.remove(EricConstants.ERIC_AUTHORISED_KEY_ROLES);

        final HttpStatusCode status = postResendEmail(headers);

        assertThat(status).isEqualTo(HttpStatus.FORBIDDEN);
        assertNoEmailSent();
    }

    @Test
    void resendEmailReturnsNotFoundWhenEmailSendFails() {
        aDissolution(true);
        stubFor(post(SEND_EMAIL_URI).willReturn(aResponse().withStatus(500)));

        // The controller converts any failure, including email send errors, into a 404.
        final HttpStatusCode status = postResendEmail(ericApiKeyHeaders());

        assertThat(status).isEqualTo(HttpStatus.NOT_FOUND);
    }

    private JsonNode sentEmailBody() {
        final List<LoggedRequest> requests = findAll(postRequestedFor(urlEqualTo(SEND_EMAIL_URI)));
        assertThat(requests).hasSize(1);
        return jsonMapper.readTree(requests.getFirst().getBodyAsString());
    }

    private void assertNoEmailSent() {
        verify(0, postRequestedFor(urlEqualTo(SEND_EMAIL_URI)));
    }

    private void aDissolution(boolean active) {
        final Dissolution dissolution = DissolutionTestDataBuilder.aDissolution()
            .withCompanyNumber(COMPANY_NUMBER)
            .withActive(active)
            .build();
        mongoTemplate.insert(dissolution);
    }

    private HttpStatusCode postResendEmail(HttpHeaders headers) {
        return client.post()
            .uri(RESEND_EMAIL_PATH, COMPANY_NUMBER, SIGNATORY_EMAIL)
            .headers(h -> h.addAll(headers))
            .exchange()
            .returnResult(Void.class)
            .getStatus();
    }

    /**
     * Headers for an internal API-key caller with the internal user role.
     */
    private static HttpHeaders ericApiKeyHeaders() {
        final HttpHeaders headers = new HttpHeaders();
        headers.add(EricConstants.ERIC_IDENTITY, IDENTITY_HEADER_VALUE);
        headers.add(EricConstants.ERIC_IDENTITY_TYPE, SecurityConstants.API_KEY_IDENTITY_TYPE);
        headers.add(EricConstants.ERIC_AUTHORISED_KEY_ROLES, SecurityConstants.INTERNAL_USER_ROLE);
        return headers;
    }

    /**
     * Headers for a signed-in user authorised to dissolve the given company, as provided by the ERIC gateway.
     */
    private static HttpHeaders ericUserHeaders() {
        final HttpHeaders headers = new HttpHeaders();
        headers.add(EricConstants.ERIC_IDENTITY, USER_ID);
        headers.add("ERIC-Authorised-User", USER_EMAIL);
        headers.add("X-Request-Id", ERIC_REQUEST_ID);
        headers.add(EricConstants.ERIC_AUTHORISED_TOKEN_PERMISSIONS, String.format(
                "%s=%s %s=%s",
                Permission.Key.COMPANY_NUMBER, ResendEmailIT.COMPANY_NUMBER,
                Permission.Key.COMPANY_STATUS, Permission.Value.UPDATE
        ));
        headers.add("ERIC-Access-Token", ERIC_ACCESS_TOKEN);
        return headers;
    }
}