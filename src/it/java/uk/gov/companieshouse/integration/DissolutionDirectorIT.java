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
import uk.gov.companieshouse.fixtures.DissolutionDirectorPatchRequestTestDataBuilder;
import uk.gov.companieshouse.fixtures.DissolutionDirectorTestDataBuilder;
import uk.gov.companieshouse.fixtures.DissolutionTestDataBuilder;
import uk.gov.companieshouse.fixtures.TransactionFixtures;
import uk.gov.companieshouse.fixtures.TransactionTestDataBuilder;
import uk.gov.companieshouse.model.db.dissolution.Dissolution;
import uk.gov.companieshouse.model.db.dissolution.DissolutionDirector;
import uk.gov.companieshouse.model.enums.DissolutionStatus;
import uk.gov.companieshouse.model.dto.dissolution.DissolutionDirectorPatchRequest;

class DissolutionDirectorIT extends AbstractIntegrationTest {

    private static final String COMPANY_NUMBER = "12345678";
    private static final String TRANSACTION_ID = TransactionFixtures.TRANSACTION_ID;
    private static final String OFFICER_ID = "abc123";
    private static final String OFFICER_EMAIL = "john@doe.com";
    private static final String APPLICANT_USER_ID = "user123";
    private static final String DIRECTOR_PATH = "/dissolution-request/{companyNumber}/directors/{directorId}";
    private static final String SIGNATORY_NAME = "Jane Doe";
    private static final String SIGNATORY_EMAIL = "new.signatory@example.com";
    private static final String UNKNOWN_EMAIL = "unknown@new.com";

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
    void patchDirectorUpdatesDetailsAndSendsSignatoryEmail() {
        insertDissolution(aDissolution().withOnlyDirector(signatory().withEmail("john@doe.com")));

        authorisedPatch(COMPANY_NUMBER, OFFICER_ID, aDissolutionDirectorPatchRequest()
                .withEmail(SIGNATORY_EMAIL)
                .withOnBehalfName(SIGNATORY_NAME)
                .build())
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.links.self").isEqualTo("/dissolution-request/" + COMPANY_NUMBER);

        final DissolutionDirector saved = findOnlyDirector();
        assertThat(saved.getEmail()).isEqualTo(SIGNATORY_EMAIL);
        assertThat(saved.getOnBehalfName()).isEqualTo(SIGNATORY_NAME);

        verify(1, postRequestedFor(urlEqualTo(SEND_EMAIL_URI)));
    }

    @Test
    void patchDirectorWithUnchangedDetailsReturnsOkWithoutSendingEmail() {
        insertDissolution(aDissolution().withOnlyDirector(signatory()
                .withEmail(OFFICER_EMAIL)
                .withOnBehalfName(SIGNATORY_NAME)));

        authorisedPatch(COMPANY_NUMBER, OFFICER_ID, aDissolutionDirectorPatchRequest()
                .withEmail(OFFICER_EMAIL)
                .withOnBehalfName(SIGNATORY_NAME)
                .build())
                .exchange()
                .expectStatus().isOk();

        verify(0, postRequestedFor(urlEqualTo(SEND_EMAIL_URI)));
    }

    @Test
    void patchDirectorForUnknownDirectorReturnsNotFound() {
        insertDissolution(aDissolution().withDirector(signatory()));

        authorisedPatch(COMPANY_NUMBER, "unknown-officer", aDissolutionDirectorPatchRequest()
                .withEmail(UNKNOWN_EMAIL)
                .build())
                .exchange()
                .expectStatus().isNotFound();
    }

    @Test
    void patchDirectorForUnknownCompanyReturnsNotFound() {
        authorisedPatch("99999999", OFFICER_ID, aDissolutionDirectorPatchRequest()
                .withEmail(UNKNOWN_EMAIL)
                .build())
                .exchange()
                .expectStatus().isNotFound();
    }

    private RestTestClient.RequestHeadersSpec<?> authorisedPatch(String companyNumber, String directorId,
                                                                 DissolutionDirectorPatchRequest body) {
        return client.patch().uri(DIRECTOR_PATH, companyNumber, directorId)
                .headers(h -> h.addAll(ericUserHeaders(companyNumber)))
                .contentType(MediaType.APPLICATION_JSON)
                .body(body);
    }

    private static Transaction openTransaction() {
        return TransactionTestDataBuilder.aTransaction()
                .withStatus(TransactionStatus.OPEN)
                .withCompanyNumber(COMPANY_NUMBER)
                .withResources(TransactionFixtures.generateTransactionResource(FILING_KIND_DS01, COMPANY_NUMBER))
                .build();
    }

    private static DissolutionTestDataBuilder aDissolution() {
        return DissolutionTestDataBuilder.aDissolution()
                .withCompanyNumber(COMPANY_NUMBER)
                .withTransactionId(TRANSACTION_ID)
                .withCreatedBy(CreatedByTestDataBuilder.aCreatedBy()
                        .withUserId(APPLICANT_USER_ID)
                        .withEmail(ERIC_EMAIL));
    }

    private static DissolutionDirectorTestDataBuilder signatory() {
        return DissolutionDirectorTestDataBuilder.aDissolutionDirector().withOfficerId(OFFICER_ID);
    }

    private static DissolutionDirectorPatchRequestTestDataBuilder aDissolutionDirectorPatchRequest() {
        return DissolutionDirectorPatchRequestTestDataBuilder.aDissolutionDirectorPatchRequest();
    }

    private void insertDissolution(DissolutionTestDataBuilder builder) {
        mongoTemplate.insert(builder.withStatus(DissolutionStatus.PENDING).build());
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
    private static HttpHeaders ericUserHeaders(String companyNumber) {
        final HttpHeaders headers = new HttpHeaders();
        headers.add(EricConstants.ERIC_IDENTITY, APPLICANT_USER_ID);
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
