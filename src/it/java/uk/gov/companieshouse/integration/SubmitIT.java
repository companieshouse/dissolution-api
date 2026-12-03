package uk.gov.companieshouse.integration;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.findAll;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.verify;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static uk.gov.companieshouse.fixtures.DirectorApprovalTestDataBuilder.aDirectorApproval;
import static uk.gov.companieshouse.fixtures.DissolutionDirectorTestDataBuilder.aDissolutionDirector;
import static uk.gov.companieshouse.fixtures.DissolutionTestDataBuilder.aDissolution;
import static uk.gov.companieshouse.util.DateTimeGenerator.generateCurrentDateTime;

import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.http.AbortableInputStream;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import uk.gov.companieshouse.api.util.security.EricConstants;
import uk.gov.companieshouse.api.util.security.SecurityConstants;
import uk.gov.companieshouse.fixtures.DissolutionFixtures;
import uk.gov.companieshouse.model.db.dissolution.Dissolution;
import uk.gov.companieshouse.model.db.dissolution.DissolutionData;
import uk.gov.companieshouse.model.db.dissolution.DissolutionSubmission;
import uk.gov.companieshouse.model.db.payment.PaymentInformation;
import uk.gov.companieshouse.model.enums.PaymentMethod;
import uk.gov.companieshouse.model.enums.SubmissionStatus;

class SubmitIT extends AbstractIntegrationTest {

    private static final String SUBMIT_PATH = "/dissolution-request/submit";
    private static final String HEALTHCHECK_PATH = "/healthcheck/status";
    private static final String POST_FORM_PATH = "/efilingEnablement/postForm";
    private static final String DISSOLUTION_ID = "dissolution-1";
    private static final String SEND_EMAIL_URI = "/send-email";
    private static final String IDENTITY_HEADER_VALUE = "internal-user";

    @MockitoBean
    private S3Client s3Client;

    @BeforeEach
    void stubEmailService() {
        stubFor(post(urlEqualTo(SEND_EMAIL_URI)).willReturn(aResponse().withStatus(200)));
    }

    @Test
    void submitWithoutEricIdentityReturns401() {
        HttpHeaders headers = ericApiKeyHeaders();
        headers.remove(EricConstants.ERIC_IDENTITY);

        HttpStatusCode status = postSubmit(headers);

        assertThat(status).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void submitWithIncorrectIdentityTypeReturns403() {
        HttpHeaders headers = ericApiKeyHeaders();
        headers.set(EricConstants.ERIC_IDENTITY_TYPE, "some-incorrect-identity-type");

        HttpStatusCode status = postSubmit(headers);

        assertThat(status).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void submitReturns503WhenChipsIsUnavailableAndLeavesDissolutionPending() {
        stubChips(404, 200);
        mongoTemplate.insert(pendingDissolution(null, 0));

        HttpStatusCode status = postSubmit(ericApiKeyHeaders());

        assertThat(status).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(findPostForms()).isEmpty();
        assertThat(storedSubmission().getStatus()).isEqualTo(SubmissionStatus.PENDING);
    }

    @Test
    void submitSendsPendingDissolutionToChipsAndMarksItSent() {
        stubChips(200, 200);
        stubCertificate();
        mongoTemplate.insert(pendingDissolution(null, 0));

        HttpStatusCode status = postSubmit(ericApiKeyHeaders());

        assertThat(status).isEqualTo(HttpStatus.OK);

        List<LoggedRequest> postForms = findPostForms();
        assertThat(postForms).hasSize(1);
        assertThat(postForms.getFirst().getBodyAsString()).contains("BARCODE123");

        DissolutionSubmission submission = storedSubmission();
        assertThat(submission.getStatus()).isEqualTo(SubmissionStatus.SENT);
        assertThat(submission.getDateTime()).isNotNull();
        assertThat(submission.getRetryCounter()).isZero();
    }

    @Test
    void failedChipsSubmissionAtRetryLimitMarksDissolutionFailedAndSendsEmail() {
        stubChips(200, 500);
        stubCertificate();
        mongoTemplate.insert(pendingDissolution(generateCurrentDateTime().minusHours(1), 1));

        HttpStatusCode status = postSubmit(ericApiKeyHeaders());

        assertThat(status).isEqualTo(HttpStatus.OK);
        assertThat(findPostForms()).hasSize(1);

        DissolutionSubmission submission = storedSubmission();
        assertThat(submission.getStatus()).isEqualTo(SubmissionStatus.FAILED);
        assertThat(submission.getRetryCounter()).isEqualTo(2);
        verify(1, postRequestedFor(urlEqualTo(SEND_EMAIL_URI)));
    }

    @Test
    void failedChipsSubmissionBelowRetryLimitKeepsDissolutionPendingWithoutEmail() {
        stubChips(200, 500);
        stubCertificate();
        mongoTemplate.insert(pendingDissolution(generateCurrentDateTime().minusHours(1), 0));

        HttpStatusCode status = postSubmit(ericApiKeyHeaders());

        assertThat(status).isEqualTo(HttpStatus.OK);

        DissolutionSubmission submission = storedSubmission();
        assertThat(submission.getStatus()).isEqualTo(SubmissionStatus.PENDING);
        assertThat(submission.getRetryCounter()).isEqualTo(1);
        verify(0, postRequestedFor(urlEqualTo(SEND_EMAIL_URI)));
    }

    @Test
    void recentlyAttemptedDissolutionIsNotResubmittedUntilRetryDelayElapses() {
        LocalDateTime attemptedAt = generateCurrentDateTime().minusMinutes(5);
        stubChips(200, 200);
        mongoTemplate.insert(pendingDissolution(attemptedAt, 1));

        HttpStatusCode status = postSubmit(ericApiKeyHeaders());

        assertThat(status).isEqualTo(HttpStatus.OK);
        assertThat(findPostForms()).isEmpty();

        DissolutionSubmission submission = storedSubmission();
        assertThat(submission.getStatus()).isEqualTo(SubmissionStatus.PENDING);
        assertThat(submission.getRetryCounter()).isEqualTo(1);
    }

    private HttpStatusCode postSubmit(HttpHeaders headers) {
        return client.post()
            .uri(SUBMIT_PATH)
            .headers(h -> h.addAll(headers))
            .exchange()
            .returnResult(Void.class)
            .getStatus();
    }

    private void stubChips(int healthcheckStatus, int postFormStatus) {
        stubFor(get(urlEqualTo(HEALTHCHECK_PATH)).willReturn(aResponse().withStatus(healthcheckStatus)));
        stubFor(post(urlEqualTo(POST_FORM_PATH)).willReturn(aResponse().withStatus(postFormStatus)));
    }

    private void stubCertificate() {
        byte[] pdf = "%PDF-1.4 test".getBytes(StandardCharsets.UTF_8);
        when(s3Client.getObject(any(GetObjectRequest.class))).thenReturn(new ResponseInputStream<>(
            GetObjectResponse.builder().build(),
            AbortableInputStream.create(new ByteArrayInputStream(pdf))));
    }

    private List<LoggedRequest> findPostForms() {
        return findAll(postRequestedFor(urlEqualTo(POST_FORM_PATH)));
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

    private DissolutionSubmission storedSubmission() {
        return Objects.requireNonNull(mongoTemplate.findById(DISSOLUTION_ID, Dissolution.class)).getSubmission();
    }

    private Dissolution pendingDissolution(LocalDateTime submissionDateTime, int retryCounter) {
        DissolutionSubmission submission = new DissolutionSubmission();
        submission.setStatus(SubmissionStatus.PENDING);
        submission.setRetryCounter(retryCounter);
        submission.setDateTime(submissionDateTime);

        PaymentInformation paymentInformation = new PaymentInformation();
        paymentInformation.setMethod(PaymentMethod.CREDIT_CARD);
        paymentInformation.setReference("PAYMENT-REF");
        paymentInformation.setDateTime(LocalDateTime.now().minusDays(1));

        DissolutionData data = DissolutionFixtures.generateDissolutionData();
        data.getApplication().setBarcode("BARCODE123");
        data.setDirectors(List.of(aDissolutionDirector()
            .withDirectorApproval(aDirectorApproval())
            .build()));

        Dissolution dissolution = aDissolution()
            .withId(DISSOLUTION_ID)
            .withData(data)
            .withSubmission(submission)
            .withPaymentInformation(paymentInformation)
            .build();
        dissolution.setCertificate(DissolutionFixtures.generateDissolutionCertificate());
        return dissolution;
    }
}