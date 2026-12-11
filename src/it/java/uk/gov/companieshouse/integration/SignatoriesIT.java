package uk.gov.companieshouse.integration;

import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.verify;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.client.RestTestClient;
import uk.gov.companieshouse.api.model.transaction.Transaction;
import uk.gov.companieshouse.api.model.transaction.TransactionStatus;
import uk.gov.companieshouse.fixtures.CreatedByTestDataBuilder;
import uk.gov.companieshouse.fixtures.DirectorApprovalTestDataBuilder;
import uk.gov.companieshouse.fixtures.DissolutionDirectorTestDataBuilder;
import uk.gov.companieshouse.fixtures.DissolutionTestDataBuilder;
import uk.gov.companieshouse.model.db.dissolution.Dissolution;
import uk.gov.companieshouse.model.db.dissolution.DissolutionDirector;
import uk.gov.companieshouse.model.enums.DissolutionStatus;

/**
 * Tests for the transaction-scoped PATCH signatory endpoint.
 *
 * <p>Only the applicant (ERIC identity matching {@code createdBy.userId}) may update a signatory; any other caller
 * receives 400 and the stored details are left unchanged. A changed email or on-behalf name sends a signatory email,
 * whereas unchanged details do not. Unknown companies give 404, while transactions that are not open, belong to
 * another company give 409, and unlinked transactions give 400.
 */
class SignatoriesIT extends AbstractIntegrationTest {

    private static final String COMPANY_NUMBER = "12345678";
    private static final String OFFICER_ID = "abc123";
    private static final String OFFICER_EMAIL = "john@doe.com";
    private static final String APPLICANT_USER_ID = "user123";
    private static final String OTHER_USER_ID = "someone-else";
    private static final String SIGNATORY_NAME = "Jane Doe";
    private static final String SIGNATORY_EMAIL = "new.signatory@example.com";
    private static final String UNKNOWN_OFFICER_ID = "unknown-officer";
    private static final String OTHER_COMPANY_NUMBER = "99999";

    private static final String SIGNATORY_PATH = "/company/{companyNumber}/transactions/{transactionId}/dissolution/signatories/{officerId}";

    @BeforeEach
    void stubDependencies() {
        stubTransaction(openTransaction());
    }

    @Test
    void patchSignatoryUpdatesDetailsAndSendsSignatoryEmail() {
        stubEmailApi();
        insertDissolution(aDissolution().withOnlyDirector(signatory().withEmail(OFFICER_EMAIL)));

        authorisedPatch(COMPANY_NUMBER, OFFICER_ID, Map.of("email", SIGNATORY_EMAIL, "on_behalf_name", SIGNATORY_NAME))
                .exchange()
                .expectStatus().isOk();

        final DissolutionDirector saved = findOnlyDirector();
        assertThat(saved.getEmail()).isEqualTo(SIGNATORY_EMAIL);
        assertThat(saved.getOnBehalfName()).isEqualTo(SIGNATORY_NAME);

        verify(1, postRequestedFor(urlEqualTo(SEND_EMAIL_URI)));
    }

    @Test
    void patchSignatoryWithUnchangedDetailsReturnsOkWithoutSendingEmail() {
        insertDissolution(aDissolution().withOnlyDirector(signatory()
                .withEmail(OFFICER_EMAIL)
                .withOnBehalfName(SIGNATORY_NAME)));

        authorisedPatch(COMPANY_NUMBER, OFFICER_ID, Map.of("email", OFFICER_EMAIL, "on_behalf_name", SIGNATORY_NAME))
                .exchange()
                .expectStatus().isOk();

        verify(0, postRequestedFor(urlEqualTo(SEND_EMAIL_URI)));
    }

    @Test
    void patchSignatoryForUnknownOfficerReturnsBadRequest() {
        insertDissolution(aDissolution().withOnlyDirector(signatory()));

        authorisedPatch(COMPANY_NUMBER, UNKNOWN_OFFICER_ID, Map.of("email", SIGNATORY_EMAIL))
                .exchange()
                .expectStatus().isBadRequest();

        verify(0, postRequestedFor(urlEqualTo(SEND_EMAIL_URI)));
    }

    @Test
    void patchSignatoryForUnknownCompanyReturnsNotFound() {
        insertDissolution(aDissolution().withOnlyDirector(signatory()));

        authorisedPatch(OTHER_COMPANY_NUMBER, OFFICER_ID, Map.of("email", SIGNATORY_EMAIL))
                .exchange()
                .expectStatus().isNotFound();

        verify(0, postRequestedFor(urlEqualTo(SEND_EMAIL_URI)));
    }

    @Test
    void patchSignatoryAlreadyApprovedReturnsBadRequestAndKeepsDetails() {
        insertDissolution(aDissolution().withOnlyDirector(signatory()
                .withEmail(OFFICER_EMAIL)
                .withDirectorApproval(DirectorApprovalTestDataBuilder.aDirectorApproval())));

        authorisedPatch(COMPANY_NUMBER, OFFICER_ID, Map.of("email", SIGNATORY_EMAIL))
                .exchange()
                .expectStatus().isBadRequest();

        assertThat(findOnlyDirector().getEmail()).isEqualTo(OFFICER_EMAIL);
        verify(0, postRequestedFor(urlEqualTo(SEND_EMAIL_URI)));
    }

    @Test
    void patchSignatoryByNonApplicantReturnsBadRequestAndKeepsDetails() {
        insertDissolution(aDissolution().withOnlyDirector(signatory().withEmail(OFFICER_EMAIL)));

        patchAs(OTHER_USER_ID, COMPANY_NUMBER, OFFICER_ID, Map.of("email", SIGNATORY_EMAIL))
                .exchange()
                .expectStatus().isBadRequest();

        assertThat(findOnlyDirector().getEmail()).isEqualTo(OFFICER_EMAIL);
        verify(0, postRequestedFor(urlEqualTo(SEND_EMAIL_URI)));
    }

    @Test
    void patchSignatoryWithInvalidEmailReturnsUnprocessableEntityAndKeepsDetails() {
        insertDissolution(aDissolution().withOnlyDirector(signatory().withEmail(OFFICER_EMAIL)));

        authorisedPatch(COMPANY_NUMBER, OFFICER_ID, Map.of("email", "not-an-email"))
                .exchange()
                .expectStatus().isEqualTo(422)
                .expectBody()
                .jsonPath("$.email").exists();

        assertThat(findOnlyDirector().getEmail()).isEqualTo(OFFICER_EMAIL);
        verify(0, postRequestedFor(urlEqualTo(SEND_EMAIL_URI)));
    }

    @Test
    void patchSignatoryWhenTransactionNotOpenReturnsConflictAndKeepsDetails() {
        insertDissolution(aDissolution().withOnlyDirector(signatory().withEmail(OFFICER_EMAIL)));
        stubTransaction(transaction(TransactionStatus.CLOSED, COMPANY_NUMBER));

        authorisedPatch(COMPANY_NUMBER, OFFICER_ID, Map.of("email", SIGNATORY_EMAIL))
                .exchange()
                .expectStatus().isEqualTo(409);

        assertThat(findOnlyDirector().getEmail()).isEqualTo(OFFICER_EMAIL);
        verify(0, postRequestedFor(urlEqualTo(SEND_EMAIL_URI)));
    }

    @Test
    void patchSignatoryWhenTransactionBelongsToDifferentCompanyReturnsConflictAndKeepsDetails() {
        insertDissolution(aDissolution().withOnlyDirector(signatory().withEmail(OFFICER_EMAIL)));
        stubTransaction(transaction(TransactionStatus.OPEN, OTHER_COMPANY_NUMBER));

        authorisedPatch(COMPANY_NUMBER, OFFICER_ID, Map.of("email", SIGNATORY_EMAIL))
                .exchange()
                .expectStatus().isEqualTo(409);

        assertThat(findOnlyDirector().getEmail()).isEqualTo(OFFICER_EMAIL);
        verify(0, postRequestedFor(urlEqualTo(SEND_EMAIL_URI)));
    }

    @Test
    void patchSignatoryWhenTransactionNotLinkedReturnsBadRequestAndKeepsDetails() {
        insertDissolution(aDissolution().withOnlyDirector(signatory().withEmail(OFFICER_EMAIL)));
        stubTransaction(unlinkedOpenTransaction());

        authorisedPatch(COMPANY_NUMBER, OFFICER_ID, Map.of("email", SIGNATORY_EMAIL))
                .exchange()
                .expectStatus().isBadRequest();

        assertThat(findOnlyDirector().getEmail()).isEqualTo(OFFICER_EMAIL);
        verify(0, postRequestedFor(urlEqualTo(SEND_EMAIL_URI)));
    }

    private RestTestClient.RequestHeadersSpec<?> authorisedPatch(String companyNumber, String officerId,
                                                                 Map<String, String> body) {
        return patchAs(APPLICANT_USER_ID, companyNumber, officerId, body);
    }

    private RestTestClient.RequestHeadersSpec<?> patchAs(String userId, String companyNumber, String officerId,
                                                         Map<String, String> body) {
        return client.patch().uri(SIGNATORY_PATH, companyNumber, TRANSACTION_ID, officerId)
                .headers(h -> h.addAll(ericUserHeaders(userId, companyNumber)))
                .contentType(MediaType.APPLICATION_JSON)
                .body(body);
    }

    private static Transaction openTransaction() {
        return transaction(TransactionStatus.OPEN, COMPANY_NUMBER);
    }

    private static Transaction unlinkedOpenTransaction() {
        return unlinkedTransaction(TransactionStatus.OPEN, COMPANY_NUMBER);
    }

    private static DissolutionTestDataBuilder aDissolution() {
        return DissolutionTestDataBuilder.aDissolution()
                .withCompanyNumber(COMPANY_NUMBER)
                .withTransactionId(TRANSACTION_ID)
                .withCreatedBy(CreatedByTestDataBuilder.aCreatedBy()
                        .withUserId(APPLICANT_USER_ID)
                        .withEmail(ERIC_EMAIL))
                .withStatus(DissolutionStatus.PENDING)
                .withActive(false);
    }

    private static DissolutionDirectorTestDataBuilder signatory() {
        return DissolutionDirectorTestDataBuilder.aDissolutionDirector().withOfficerId(OFFICER_ID);
    }

    private void insertDissolution(DissolutionTestDataBuilder builder) {
        mongoTemplate.insert(builder.build());
    }

    private DissolutionDirector findOnlyDirector() {
        final Dissolution saved = mongoTemplate.findOne(
                Query.query(Criteria.where("company.number").is(COMPANY_NUMBER)), Dissolution.class);
        assertThat(saved).isNotNull();
        assertThat(saved.getData().getDirectors()).hasSize(1);
        return saved.getData().getDirectors().getFirst();
    }
}
