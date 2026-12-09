package uk.gov.companieshouse.integration;

import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static uk.gov.companieshouse.model.Constants.FILING_KIND_DS01;
import static uk.gov.companieshouse.model.Constants.HEADER_ERIC_REQUEST_ID;

import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.client.RestTestClient;
import uk.gov.companieshouse.api.model.transaction.Transaction;
import uk.gov.companieshouse.api.model.transaction.TransactionStatus;
import uk.gov.companieshouse.api.util.security.EricConstants;
import uk.gov.companieshouse.api.util.security.Permission;
import uk.gov.companieshouse.api.util.security.SecurityConstants;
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

class FilingIT extends AbstractIntegrationTest {

    private static final String COMPANY_NUMBER = "10001";
    private static final String TRANSACTION_ID = TransactionFixtures.TRANSACTION_ID;
    private static final String ACCOUNT_NUMBER = "ACC123";
    private static final String CERTIFICATE_BUCKET = "certificates-bucket";
    private static final String CERTIFICATE_KEY = "certificate-key.pdf";
    private static final String OFFICER_ONE = "abc123";
    private static final String OFFICER_TWO = "def456";

    private static final String FILINGS_PATH = "/private/company/{companyNumber}/transactions/{transactionId}/dissolution/filings";
    private static final String VALIDATION_STATUS_PATH = "/company/{companyNumber}/transactions/{transactionId}/dissolution/validation-status";
    private static final String TRANSACTION_URI = "/transactions/" + TRANSACTION_ID;

    private static final String IDENTITY_HEADER_VALUE = "internal-user";
    private static final String USER_ID = "user123";

    private static final String ERIC_REQUEST_ID = "XaBcDeF12345";
    private static final String ERIC_EMAIL = "user@mail.com";
    private static final String ERIC_ACCESS_TOKEN = "{\"token_type\":\"Bearer\",\"access_token\":\"test-token\",\"expires_in\":3600}";

    @BeforeEach
    void stubTransactionApi() {
        stubTransaction(transaction(TransactionStatus.CLOSED));
    }

    @Nested
    class GetFilings {

        @Test
        void getFilingsReturnsOkWithFilingForClosedLinkedDissolution() {
            insertDissolution(DissolutionStatus.SUBMITTED, accountPaymentInformation());

            client.get().uri(FILINGS_PATH, COMPANY_NUMBER, TRANSACTION_ID)
                    .headers(h -> h.addAll(apiKeyHeaders()))
                    .exchange()
                    .expectStatus().isOk()
                    .expectBody()
                    .jsonPath("$.length()").isEqualTo(1)
                    .jsonPath("$[0].kind").exists()
                    .jsonPath("$[0].description").exists()
                    .jsonPath("$[0].cost").doesNotExist();
        }

        @Test
        void getFilingsReturnsConflictWhenTransactionIsNotClosed() {
            insertDissolution(DissolutionStatus.SUBMITTED, accountPaymentInformation());
            stubTransaction(transaction(TransactionStatus.OPEN));

            client.get().uri(FILINGS_PATH, COMPANY_NUMBER, TRANSACTION_ID)
                    .headers(h -> h.addAll(apiKeyHeaders()))
                    .exchange()
                    .expectStatus().isEqualTo(409);
        }

        @Test
        void getFilingsReturnsBadRequestWhenTransactionIsNotLinkedToDissolution() {
            insertDissolution(DissolutionStatus.SUBMITTED, accountPaymentInformation());
            stubTransaction(unlinkedTransaction(TransactionStatus.CLOSED));

            client.get().uri(FILINGS_PATH, COMPANY_NUMBER, TRANSACTION_ID)
                    .headers(h -> h.addAll(apiKeyHeaders()))
                    .exchange()
                    .expectStatus().isBadRequest();
        }

        @Test
        void getFilingsReturnsNotFoundWhenNoDissolutionExistsForTransaction() {
            client.get().uri(FILINGS_PATH, COMPANY_NUMBER, TRANSACTION_ID)
                    .headers(h -> h.addAll(apiKeyHeaders()))
                    .exchange()
                    .expectStatus().isNotFound();
        }

        @Test
        void getFilingsReturnsUnauthorisedWhenEricIdentityIsMissing() {
            insertDissolution(DissolutionStatus.SUBMITTED, accountPaymentInformation());
            final HttpHeaders headers = apiKeyHeaders();
            headers.remove(EricConstants.ERIC_IDENTITY);

            client.get().uri(FILINGS_PATH, COMPANY_NUMBER, TRANSACTION_ID)
                    .headers(h -> h.addAll(headers))
                    .exchange()
                    .expectStatus().isUnauthorized();
        }

        @Test
        void getFilingsReturnsForbiddenWhenCallerIsUserTokenInsteadOfApiKey() {
            insertDissolution(DissolutionStatus.SUBMITTED, accountPaymentInformation());

            client.get().uri(FILINGS_PATH, COMPANY_NUMBER, TRANSACTION_ID)
                    .headers(h -> h.addAll(userHeaders(COMPANY_NUMBER, Permission.Value.UPDATE)))
                    .exchange()
                    .expectStatus().isForbidden();
        }

        @Test
        void getFilingsReturnsForbiddenWhenApiKeyLacksInternalUserRole() {
            insertDissolution(DissolutionStatus.SUBMITTED, accountPaymentInformation());
            final HttpHeaders headers = apiKeyHeaders();
            headers.set(EricConstants.ERIC_AUTHORISED_KEY_ROLES, "some-incorrect-role");

            client.get().uri(FILINGS_PATH, COMPANY_NUMBER, TRANSACTION_ID)
                    .headers(h -> h.addAll(headers))
                    .exchange()
                    .expectStatus().isForbidden();
        }
    }

    @Nested
    class GetValidationStatus {

        @Test
        void getValidationStatusReturnsValidWhenDissolutionIsSubmittedAndAllSignatoriesApproved() {
            insertDissolution(DissolutionStatus.SUBMITTED, null, approvedDirector(OFFICER_ONE), approvedDirector(OFFICER_TWO));

            authorisedGet()
                    .exchange()
                    .expectStatus().isOk()
                    .expectBody()
                    .jsonPath("$.is_valid").isEqualTo(true)
                    .jsonPath("$.errors.length()").isEqualTo(0);
        }

        @Test
        void getValidationStatusReturnsErrorsWhenDissolutionIsNotSubmitted() {
            insertDissolution(DissolutionStatus.PENDING, null, approvedDirector(OFFICER_ONE), approvedDirector(OFFICER_TWO));

            authorisedGet()
                    .exchange()
                    .expectStatus().isOk()
                    .expectBody()
                    .jsonPath("$.is_valid").isEqualTo(false)
                    .jsonPath("$.errors[0].error").isEqualTo("Dissolution status is PENDING, expected SUBMITTED");
        }

        @Test
        void getValidationStatusReturnsErrorsWhenSignatoriesHaveNotApproved() {
            insertDissolution(DissolutionStatus.SUBMITTED, null,
                    approvedDirector(OFFICER_ONE), DissolutionDirectorTestDataBuilder.aDissolutionDirector().withOfficerId(OFFICER_TWO));

            authorisedGet()
                    .exchange()
                    .expectStatus().isOk()
                    .expectBody()
                    .jsonPath("$.is_valid").isEqualTo(false)
                    .jsonPath("$.errors[0].error").isEqualTo("Not all signatories have signed");
        }

        @Test
        void getValidationStatusReturnsNotFoundWhenNoDissolutionExistsForTransaction() {
            authorisedGet()
                    .exchange()
                    .expectStatus().isNotFound();
        }

        @Test
        void getValidationStatusReturnsBadRequestWhenTransactionIsNotLinkedToDissolution() {
            insertDissolution(DissolutionStatus.SUBMITTED, null, approvedDirector(OFFICER_ONE));
            stubTransaction(unlinkedTransaction(TransactionStatus.OPEN));

            authorisedGet()
                    .exchange()
                    .expectStatus().isBadRequest();
        }

        @Test
        void getValidationStatusReturnsUnauthorisedWhenEricHeadersAreMissing() {
            insertDissolution(DissolutionStatus.SUBMITTED, null, approvedDirector(OFFICER_ONE));

            client.get().uri(VALIDATION_STATUS_PATH, COMPANY_NUMBER, TRANSACTION_ID)
                    .exchange()
                    .expectStatus().isUnauthorized();
        }

        @Test
        void getValidationStatusReturnsUnauthorisedWhenCompanyStatusPermissionIsReadOnly() {
            insertDissolution(DissolutionStatus.SUBMITTED, null, approvedDirector(OFFICER_ONE));

            client.get().uri(VALIDATION_STATUS_PATH, COMPANY_NUMBER, TRANSACTION_ID)
                    .headers(h -> h.addAll(userHeaders(COMPANY_NUMBER, Permission.Value.READ)))
                    .exchange()
                    .expectStatus().isUnauthorized();
        }

        @Test
        void getValidationStatusReturnsUnauthorisedWhenUserNotAuthorisedForCompany() {
            insertDissolution(DissolutionStatus.SUBMITTED, null, approvedDirector(OFFICER_ONE));

            client.get().uri(VALIDATION_STATUS_PATH, COMPANY_NUMBER, TRANSACTION_ID)
                    .headers(h -> h.addAll(userHeaders("99999", Permission.Value.UPDATE)))
                    .exchange()
                    .expectStatus().isUnauthorized();
        }

        @Test
        void getValidationStatusReturnsUnauthorisedWhenCallerIsApiKeyWithoutUserPermissions() {
            insertDissolution(DissolutionStatus.SUBMITTED, null, approvedDirector(OFFICER_ONE));

            client.get().uri(VALIDATION_STATUS_PATH, COMPANY_NUMBER, TRANSACTION_ID)
                    .headers(h -> h.addAll(apiKeyHeaders()))
                    .exchange()
                    .expectStatus().isUnauthorized();
        }
    }

    private RestTestClient.RequestHeadersSpec<?> authorisedGet() {
        return client.get().uri(FilingIT.VALIDATION_STATUS_PATH, COMPANY_NUMBER, TRANSACTION_ID)
                .headers(h -> h.addAll(userHeaders(COMPANY_NUMBER, Permission.Value.UPDATE)));
    }

    private void insertDissolution(DissolutionStatus status, PaymentInformation paymentInformation,
                                   DissolutionDirectorTestDataBuilder... directors) {
        final DissolutionTestDataBuilder builder = DissolutionTestDataBuilder.aDissolution()
                .withCompanyNumber(COMPANY_NUMBER)
                .withTransactionId(TRANSACTION_ID)
                .withStatus(status)
                .withActive(false)
                .withDirectors(directors);
        if (paymentInformation != null) {
            builder.withPaymentInformation(paymentInformation);
        }
        final Dissolution dissolution = builder.build();
        dissolution.setCertificate(certificate());
        mongoTemplate.insert(dissolution);
    }

    private static DissolutionCertificate certificate() {
        final DissolutionCertificate certificate = new DissolutionCertificate();
        certificate.setBucket(CERTIFICATE_BUCKET);
        certificate.setKey(CERTIFICATE_KEY);
        return certificate;
    }

    private static PaymentInformation accountPaymentInformation() {
        final PaymentInformation paymentInformation = new PaymentInformation();
        paymentInformation.setMethod(PaymentMethod.ACCOUNT);
        paymentInformation.setAccountNumber(ACCOUNT_NUMBER);
        return paymentInformation;
    }

    private static DissolutionDirectorTestDataBuilder approvedDirector(String officerId) {
        return DissolutionDirectorTestDataBuilder.aDissolutionDirector()
                .withOfficerId(officerId)
                .withDirectorApproval(DirectorApprovalTestDataBuilder.aDirectorApproval());
    }

    private static Transaction transaction(TransactionStatus status) {
        return TransactionTestDataBuilder.aTransaction()
                .withStatus(status)
                .withCompanyNumber(COMPANY_NUMBER)
                .withResources(TransactionFixtures.generateTransactionResource(FILING_KIND_DS01, COMPANY_NUMBER))
                .build();
    }

    private static Transaction unlinkedTransaction(TransactionStatus status) {
        return TransactionTestDataBuilder.aTransaction()
                .withStatus(status)
                .withCompanyNumber(COMPANY_NUMBER)
                .withResources(Map.of())
                .build();
    }

    private void stubTransaction(Transaction transaction) {
        stubFor(get(TRANSACTION_URI).willReturn(okJson(toJson(transaction))));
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

    /**
     * Headers for a signed-in user with the given company-status permission on the company, as provided by the ERIC gateway.
     */
    private static HttpHeaders userHeaders(String companyNumber, String companyStatusPermission) {
        final HttpHeaders headers = new HttpHeaders();
        headers.add(EricConstants.ERIC_IDENTITY, USER_ID);
        headers.add("ERIC-Authorised-User", ERIC_EMAIL);
        headers.add(HEADER_ERIC_REQUEST_ID, ERIC_REQUEST_ID);
        headers.add(EricConstants.ERIC_AUTHORISED_TOKEN_PERMISSIONS, String.format(
                "%s=%s %s=%s",
                Permission.Key.COMPANY_NUMBER, companyNumber,
                Permission.Key.COMPANY_STATUS, companyStatusPermission
        ));
        headers.add("ERIC-Access-Token", ERIC_ACCESS_TOKEN);
        return headers;
    }
}
