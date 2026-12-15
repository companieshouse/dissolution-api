package uk.gov.companieshouse.integration;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.client.RestTestClient;
import uk.gov.companieshouse.api.model.transaction.Transaction;
import uk.gov.companieshouse.api.model.transaction.TransactionStatus;
import uk.gov.companieshouse.api.util.security.EricConstants;
import uk.gov.companieshouse.api.util.security.Permission;
import uk.gov.companieshouse.fixtures.DirectorApprovalTestDataBuilder;
import uk.gov.companieshouse.fixtures.DissolutionDirectorTestDataBuilder;
import uk.gov.companieshouse.fixtures.DissolutionTestDataBuilder;
import uk.gov.companieshouse.model.db.dissolution.Dissolution;
import uk.gov.companieshouse.model.db.dissolution.DissolutionCertificate;
import uk.gov.companieshouse.model.db.payment.PaymentInformation;
import uk.gov.companieshouse.model.enums.DissolutionStatus;
import uk.gov.companieshouse.model.enums.PaymentMethod;

/**
 * Tests for the private filings endpoint and the validation-status endpoint.
 *
 * <p>Filings are only returned for a closed, linked transaction, and the filing cost is never included in the response.
 * The filings endpoint requires an internal API key with the internal user role, whereas validation status requires a
 * signed-in user with UPDATE on the company status permission. The nested classes group tests by endpoint.
 */
class FilingIT extends AbstractIntegrationTest {

    private static final String COMPANY_NUMBER = "10001";
    private static final String ACCOUNT_NUMBER = "ACC123";
    private static final String CERTIFICATE_BUCKET = "certificates-bucket";
    private static final String CERTIFICATE_KEY = "certificate-key.pdf";
    private static final String OFFICER_ONE = "abc123";
    private static final String OFFICER_TWO = "def456";

    private static final String FILINGS_PATH = "/private/company/{companyNumber}/transactions/{transactionId}/dissolution/filings";
    private static final String VALIDATION_STATUS_PATH = "/company/{companyNumber}/transactions/{transactionId}/dissolution/validation-status";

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
        return transaction(status, COMPANY_NUMBER);
    }

    private static Transaction unlinkedTransaction(TransactionStatus status) {
        return unlinkedTransaction(status, COMPANY_NUMBER);
    }

    /**
     * Headers for a signed-in user with the given company-status permission on the company, as provided by the ERIC gateway.
     */
    private static HttpHeaders userHeaders(String companyNumber, String companyStatusPermission) {
        return ericUserHeaders(ERIC_IDENTITY_VALUE, companyNumber, companyStatusPermission);
    }
}
