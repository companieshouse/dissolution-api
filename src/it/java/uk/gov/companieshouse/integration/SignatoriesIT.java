package uk.gov.companieshouse.integration;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.verify;
import static org.assertj.core.api.Assertions.assertThat;
import static uk.gov.companieshouse.model.Constants.FILING_KIND_DS01;
import static uk.gov.companieshouse.model.Constants.HEADER_ERIC_REQUEST_ID;

import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.client.RestTestClient;
import uk.gov.companieshouse.api.model.transaction.Transaction;
import uk.gov.companieshouse.api.model.transaction.TransactionStatus;
import uk.gov.companieshouse.api.util.security.EricConstants;
import uk.gov.companieshouse.api.util.security.Permission;
import uk.gov.companieshouse.fixtures.CreatedByTestDataBuilder;
import uk.gov.companieshouse.fixtures.DirectorApprovalTestDataBuilder;
import uk.gov.companieshouse.fixtures.DissolutionDirectorTestDataBuilder;
import uk.gov.companieshouse.fixtures.DissolutionTestDataBuilder;
import uk.gov.companieshouse.fixtures.TransactionFixtures;
import uk.gov.companieshouse.fixtures.TransactionTestDataBuilder;
import uk.gov.companieshouse.model.db.dissolution.Dissolution;
import uk.gov.companieshouse.model.db.dissolution.DissolutionDirector;
import uk.gov.companieshouse.model.enums.DissolutionStatus;

class SignatoriesIT extends AbstractIntegrationTest {

    private static final String COMPANY_NUMBER = "12345678";
    private static final String TRANSACTION_ID = TransactionFixtures.TRANSACTION_ID;
    private static final String OFFICER_ID = "abc123";
    private static final String OFFICER_EMAIL = "john@doe.com";
    private static final String APPLICANT_USER_ID = "user123";
    private static final String OTHER_USER_ID = "someone-else";
    private static final String SIGNATORY_NAME = "Jane Doe";
    private static final String SIGNATORY_EMAIL = "new.signatory@example.com";
    private static final String UNKNOWN_OFFICER_ID = "unknown-officer";
    private static final String OTHER_COMPANY_NUMBER = "99999";

    private static final String SIGNATORY_PATH = "/company/{companyNumber}/transactions/{transactionId}/dissolution/signatories/{officerId}";
    private static final String TRANSACTION_URI = "/transactions/" + TRANSACTION_ID;
    private static final String SEND_EMAIL_URI = "/send-email";

    private static final String ERIC_REQUEST_ID = "XaBcDeF12345";
    private static final String ERIC_EMAIL = "user@mail.com";
    private static final String ERIC_ACCESS_TOKEN = "{\"token_type\":\"Bearer\",\"access_token\":\"test-token\",\"expires_in\":3600}";

    @BeforeEach
    void stubDependencies() {
        stubFor(post(SEND_EMAIL_URI).willReturn(aResponse().withStatus(200)));
        stubFor(get(TRANSACTION_URI).willReturn(okJson(toJson(openTransaction()))));
    }

    @Test
    void patchSignatoryUpdatesDetailsAndSendsSignatoryEmail() {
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

    private static Transaction transaction(TransactionStatus status, String companyNumber) {
        return TransactionTestDataBuilder.aTransaction()
                .withStatus(status)
                .withCompanyNumber(companyNumber)
                .withResources(TransactionFixtures.generateTransactionResource(FILING_KIND_DS01, companyNumber))
                .build();
    }

    private static Transaction unlinkedOpenTransaction() {
        return TransactionTestDataBuilder.aTransaction()
                .withStatus(TransactionStatus.OPEN)
                .withCompanyNumber(COMPANY_NUMBER)
                .withResources(Map.of())
                .build();
    }

    private void stubTransaction(Transaction transaction) {
        stubFor(get(TRANSACTION_URI).willReturn(okJson(toJson(transaction))));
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

    /**
     * Headers for a signed-in user authorised to dissolve the given company, as provided by the ERIC gateway.
     */
    private static HttpHeaders ericUserHeaders(String userId, String companyNumber) {
        final HttpHeaders headers = new HttpHeaders();
        headers.add(EricConstants.ERIC_IDENTITY, userId);
        headers.add("ERIC-Authorised-User", ERIC_EMAIL);
        headers.add(HEADER_ERIC_REQUEST_ID, ERIC_REQUEST_ID);
        headers.add(EricConstants.ERIC_AUTHORISED_TOKEN_PERMISSIONS, String.format(
                "%s=%s %s=%s",
                Permission.Key.COMPANY_NUMBER, companyNumber,
                Permission.Key.COMPANY_STATUS, Permission.Value.UPDATE
        ));
        headers.add("ERIC-Access-Token", ERIC_ACCESS_TOKEN);
        return headers;
    }
}
