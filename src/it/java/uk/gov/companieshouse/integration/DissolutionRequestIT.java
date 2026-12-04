package uk.gov.companieshouse.integration;

import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.verify;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static uk.gov.companieshouse.model.Constants.HEADER_ERIC_REQUEST_ID;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.client.RestTestClient;
import uk.gov.companieshouse.api.model.company.CompanyProfileApi;
import uk.gov.companieshouse.api.util.security.EricConstants;
import uk.gov.companieshouse.api.util.security.Permission;
import uk.gov.companieshouse.api.util.security.SecurityConstants;
import uk.gov.companieshouse.fixtures.CompanyOfficerFixtures;
import uk.gov.companieshouse.fixtures.CompanyProfileApiFixtures;
import uk.gov.companieshouse.fixtures.CreatedByTestDataBuilder;
import uk.gov.companieshouse.fixtures.DirectorApprovalTestDataBuilder;
import uk.gov.companieshouse.fixtures.DissolutionDirectorTestDataBuilder;
import uk.gov.companieshouse.fixtures.DissolutionTestDataBuilder;
import uk.gov.companieshouse.model.db.dissolution.Dissolution;
import uk.gov.companieshouse.model.db.dissolution.DissolutionDirector;
import uk.gov.companieshouse.model.dto.companyofficers.CompanyOfficer;
import uk.gov.companieshouse.model.dto.companyofficers.CompanyOfficersResponse;
import uk.gov.companieshouse.model.enums.ApplicationStatus;
import uk.gov.companieshouse.model.enums.CompanyStatus;
import uk.gov.companieshouse.model.dto.barcode.BarcodeResponse;
import uk.gov.companieshouse.model.enums.DissolutionStatus;

class DissolutionRequestIT extends AbstractIntegrationTest {

    private static final String COMPANY_NUMBER = "10001";
    private static final String UNKNOWN_OFFICER_ID = "unknown999";
    private static final String OFFICER_ID_ONE = "03333333";
    private static final String OFFICER_ONE_EMAIL = "john@doe.com";
    private static final String OFFICER_ID_TWO = "06666666";
    private static final String OFFICER_TWO_EMAIL = "fred@mercure.com";
    private static final String NEW_SIGNATORY_EMAIL = "jane.doe@mail.com";
    private static final String ERIC_IDENTITY_VALUE = "user123";
    private static final String ERIC_EMAIL = "user@mail.com";
    private static final String OTHER_EMAIL = "someone.else@mail.com";
    private static final String ERIC_REQUEST_ID = "XaBcDeF12345";
    private static final String ERIC_ACCESS_TOKEN = "{\"token_type\":\"Bearer\",\"access_token\":\"test-token\",\"expires_in\":3600}";
    private static final String IDENTITY_HEADER_VALUE = "internal-user";

    private static final String BASE_PATH = "/dissolution-request/{companyNumber}";
    private static final String RESEND_EMAIL_PATH = BASE_PATH + "/resend-email/{emailAddress}";
    private static final String DIRECTOR_PATH = BASE_PATH + "/directors/{directorId}";

    private static final String COMPANY_PROFILE_URI = "/company/" + COMPANY_NUMBER;
    private static final String OFFICERS_URI = "/company/" + COMPANY_NUMBER + "/officers";
    private static final String SEND_EMAIL_URI = "/send-email";

    @BeforeEach
    void stubEmailApi() {
        stubFor(post(SEND_EMAIL_URI).willReturn(aResponse().withStatus(200)));
    }

    @BeforeEach
    void stubBarcodeGenerator() {
        final BarcodeResponse barcode = new BarcodeResponse();
        barcode.setBarcode("BARCODE123");
        stubFor(post(urlEqualTo("/")).willReturn(okJson(toJson(barcode))));
    }

    @Nested
    @DisplayName("POST " + BASE_PATH)
    class CreateDissolutionRequest {

        @Test
        @DisplayName("returns 201, persists a draft dissolution and notifies the signatories")
        void returns201AndPersistsDraftDissolution() {
            stubCompanyProfile(CompanyProfileApiFixtures.generateCompanyProfileApi());
            stubOfficers();

            ericPost()
                    .body(createBody(OFFICER_ID_ONE))
                    .exchange()
                    .expectStatus().isCreated()
                    .expectBody()
                    .jsonPath("$.application_reference_number").isNotEmpty();

            assertThat(mongoTemplate.findAll(Dissolution.class)).singleElement().satisfies(dissolution -> {
                assertThat(dissolution.getData().getApplication().getStatus())
                        .isEqualTo(ApplicationStatus.PENDING_APPROVAL);
                assertThat(dissolution.getCompany().getNumber()).isEqualTo(COMPANY_NUMBER);
                assertThat(dissolution.getCreatedBy().getUserId()).isEqualTo(ERIC_IDENTITY_VALUE);
                assertThat(dissolution.getCreatedBy().getEmail()).isEqualTo(ERIC_EMAIL);
            });
            verify(2, postRequestedFor(urlEqualTo(SEND_EMAIL_URI)));
        }

        @Test
        @DisplayName("returns 409 when a dissolution already exists for the company")
        void returns409WhenDissolutionExists() {
            insertDissolution(aDissolution());
            stubCompanyProfile(CompanyProfileApiFixtures.generateCompanyProfileApi());
            stubOfficers();

            ericPost()
                    .body(createBody(OFFICER_ID_ONE))
                    .exchange()
                    .expectStatus().isEqualTo(409);

            assertThat(mongoTemplate.findAll(Dissolution.class)).hasSize(1);
        }

        @Test
        @DisplayName("returns 400 when the company is not closable")
        void returns400WhenCompanyNotClosable() {
            final CompanyProfileApi dissolvedCompany = CompanyProfileApiFixtures.generateCompanyProfileApi();
            dissolvedCompany.setCompanyStatus(CompanyStatus.DISSOLVED.getValue());
            stubCompanyProfile(dissolvedCompany);
            stubOfficers();

            ericPost()
                    .body(createBody(OFFICER_ID_ONE))
                    .exchange()
                    .expectStatus().isBadRequest();

            assertThat(mongoTemplate.findAll(Dissolution.class)).isEmpty();
        }

        @Test
        @DisplayName("returns 400 when a selected director is not an active director of the company")
        void returns400WhenSelectedDirectorIsUnknown() {
            stubCompanyProfile(CompanyProfileApiFixtures.generateCompanyProfileApi());
            stubOfficers();

            ericPost()
                    .body(createBody(UNKNOWN_OFFICER_ID))
                    .exchange()
                    .expectStatus().isBadRequest();

            assertThat(mongoTemplate.findAll(Dissolution.class)).isEmpty();
        }

        @Test
        @DisplayName("returns 422 when no directors are provided")
        void returns422WhenNoDirectorsProvided() {
            ericPost()
                    .body(Map.of("directors", List.of()))
                    .exchange()
                    .expectStatus().isEqualTo(422);

            assertThat(mongoTemplate.findAll(Dissolution.class)).isEmpty();
        }

        @Test
        @DisplayName("returns 401 when ERIC headers are missing")
        void returns401WithoutEricHeaders() {
            client.post().uri(BASE_PATH, COMPANY_NUMBER)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(createBody(OFFICER_ID_ONE))
                    .exchange()
                    .expectStatus().isUnauthorized();

            verify(0, anyRequestedFor(anyUrl()));
        }
    }

    @Nested
    @DisplayName("GET " + BASE_PATH)
    class GetDissolutionApplication {

        @Test
        @DisplayName("returns 200 with the dissolution application for the company")
        void returns200WithApplication() {
            insertDissolution(aDissolution());

            ericGet()
                    .exchange()
                    .expectStatus().isOk()
                    .expectBody()
                    .jsonPath("$.company_number").isEqualTo(COMPANY_NUMBER)
                    .jsonPath("$.dissolution_status").isEqualTo(DissolutionStatus.PENDING.toString().toLowerCase());
        }

        @Test
        @DisplayName("returns 404 when no dissolution exists for the company")
        void returns404WhenNoDissolutionExists() {
            ericGet()
                    .exchange()
                    .expectStatus().isNotFound();
        }

        @Test
        @DisplayName("returns 401 when ERIC headers are missing")
        void returns401WithoutEricHeaders() {
            insertDissolution(aDissolution());

            client.get().uri(BASE_PATH, COMPANY_NUMBER)
                    .exchange()
                    .expectStatus().isUnauthorized();
        }
    }

    @Nested
    @DisplayName("PATCH " + BASE_PATH)
    class PatchDissolutionApplication {

        @Test
        @DisplayName("returns 200 and records the director's approval")
        void returns200AndRecordsApproval() {
            insertDissolution(aDissolution());

            ericPatch(BASE_PATH, COMPANY_NUMBER)
                    .body(approvalBody(OFFICER_ID_ONE))
                    .exchange()
                    .expectStatus().isOk();

            final Dissolution stored = findOnlyDissolution();
            assertThat(findDirector(stored, OFFICER_ID_ONE).hasDirectorApproval()).isTrue();
            assertThat(findDirector(stored, OFFICER_ID_TWO).hasDirectorApproval()).isFalse();
        }

        @Test
        @DisplayName("returns 400 when the director is not a signatory")
        void returns400WhenNotSignatory() {
            insertDissolution(aDissolution());

            ericPatch(BASE_PATH, COMPANY_NUMBER)
                    .body(approvalBody(UNKNOWN_OFFICER_ID))
                    .exchange()
                    .expectStatus().isBadRequest();

            assertNoApprovals();
        }

        @Test
        @DisplayName("returns 400 when the director has already approved")
        void returns400WhenAlreadyApproved() {
            insertDissolution(aDissolution()
                    .withDirectors(approvedSignatory(), signatory(OFFICER_ID_TWO, OFFICER_TWO_EMAIL)));

            ericPatch(BASE_PATH, COMPANY_NUMBER)
                    .body(approvalBody(OFFICER_ID_ONE))
                    .exchange()
                    .expectStatus().isBadRequest();
        }

        @Test
        @DisplayName("returns 404 when no dissolution exists for the company")
        void returns404WhenNoDissolutionExists() {
            ericPatch(BASE_PATH, COMPANY_NUMBER)
                    .body(approvalBody(OFFICER_ID_ONE))
                    .exchange()
                    .expectStatus().isNotFound();
        }

        @Test
        @DisplayName("returns 422 when has_approved is false")
        void returns422WhenNotApproved() {
            insertDissolution(aDissolution());

            ericPatch(BASE_PATH, COMPANY_NUMBER)
                    .body(Map.of("officer_id", OFFICER_ID_ONE, "has_approved", false, "ip_address", "127.0.0.1"))
                    .exchange()
                    .expectStatus().isEqualTo(422);

            assertNoApprovals();
        }
    }

    @Nested
    @DisplayName("POST " + RESEND_EMAIL_PATH)
    class ResendEmail {

        @Test
        @DisplayName("returns 200 and sends the signing email to the given address")
        void returns200AndSendsEmail() {
            insertDissolution(aDissolution());

            client.post().uri(RESEND_EMAIL_PATH, COMPANY_NUMBER, OFFICER_ONE_EMAIL)
                    .headers(h -> h.addAll(apiKeyHeaders()))
                    .exchange()
                    .expectStatus().isOk();

            verify(1, postRequestedFor(urlEqualTo(SEND_EMAIL_URI))
                    .withRequestBody(matchingJsonPath("$.email_address", equalTo(OFFICER_ONE_EMAIL))));
        }

        @Test
        @DisplayName("returns 404 when no dissolution exists for the company")
        void returns404WhenNoDissolutionExists() {
            client.post().uri(RESEND_EMAIL_PATH, COMPANY_NUMBER, OFFICER_ONE_EMAIL)
                    .headers(h -> h.addAll(apiKeyHeaders()))
                    .exchange()
                    .expectStatus().isNotFound();

            verify(0, postRequestedFor(urlEqualTo(SEND_EMAIL_URI)));
        }
    }

    @Nested
    @DisplayName("PATCH " + DIRECTOR_PATH)
    class PatchDissolutionDirector {

        @Test
        @DisplayName("returns 200, updates the signatory and sends the signing email when details change")
        void returns200AndUpdatesSignatory() {
            insertDissolution(aDissolution());

            ericPatch(DIRECTOR_PATH, COMPANY_NUMBER, OFFICER_ID_ONE)
                    .body(Map.of("email", NEW_SIGNATORY_EMAIL, "on_behalf_name", "Jane Doe"))
                    .exchange()
                    .expectStatus().isOk();

            final DissolutionDirector updated = findDirector(findOnlyDissolution(), OFFICER_ID_ONE);
            assertThat(updated.getEmail()).isEqualTo(NEW_SIGNATORY_EMAIL);
            assertThat(updated.getOnBehalfName()).isEqualTo("Jane Doe");
            verify(1, postRequestedFor(urlEqualTo(SEND_EMAIL_URI))
                    .withRequestBody(matchingJsonPath("$.email_address", equalTo(NEW_SIGNATORY_EMAIL))));
        }

        @Test
        @DisplayName("returns 200 without saving or emailing when details are unchanged")
        void returns200WithoutEmailWhenUnchanged() {
            insertDissolution(aDissolution());

            ericPatch(DIRECTOR_PATH, COMPANY_NUMBER, OFFICER_ID_ONE)
                    .body(Map.of("email", OFFICER_ONE_EMAIL))
                    .exchange()
                    .expectStatus().isOk();

            assertThat(findDirector(findOnlyDissolution(), OFFICER_ID_ONE).getEmail()).isEqualTo(OFFICER_ONE_EMAIL);
            verify(0, postRequestedFor(urlEqualTo(SEND_EMAIL_URI)));
        }

        @Test
        @DisplayName("returns 404 when the director is not a signatory of the dissolution")
        void returns404WhenDirectorUnknown() {
            insertDissolution(aDissolution());

            ericPatch(DIRECTOR_PATH, COMPANY_NUMBER, UNKNOWN_OFFICER_ID)
                    .body(Map.of("email", NEW_SIGNATORY_EMAIL))
                    .exchange()
                    .expectStatus().isNotFound();

            assertThat(findOnlyDissolution().getData().getDirectors())
                    .extracting(DissolutionDirector::getEmail)
                    .containsExactlyInAnyOrder(OFFICER_ONE_EMAIL, OFFICER_TWO_EMAIL);
        }

        @Test
        @DisplayName("returns 400 when the director has already approved")
        void returns400WhenDirectorAlreadyApproved() {
            insertDissolution(aDissolution()
                    .withDirectors(approvedSignatory(), signatory(OFFICER_ID_TWO, OFFICER_TWO_EMAIL)));

            ericPatch(DIRECTOR_PATH, COMPANY_NUMBER, OFFICER_ID_ONE)
                    .body(Map.of("email", NEW_SIGNATORY_EMAIL))
                    .exchange()
                    .expectStatus().isBadRequest();

            assertThat(findDirector(findOnlyDissolution(), OFFICER_ID_ONE).getEmail()).isEqualTo(OFFICER_ONE_EMAIL);
        }

        @Test
        @DisplayName("returns 400 when the user is not the applicant")
        void returns400WhenNotApplicant() {
            insertDissolution(aDissolution());

            client.patch().uri(DIRECTOR_PATH, COMPANY_NUMBER, OFFICER_ID_ONE)
                    .headers(h -> h.addAll(ericUserHeaders(OTHER_EMAIL)))
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("email", NEW_SIGNATORY_EMAIL))
                    .exchange()
                    .expectStatus().isBadRequest();

            assertThat(findDirector(findOnlyDissolution(), OFFICER_ID_ONE).getEmail()).isEqualTo(OFFICER_ONE_EMAIL);
        }

        @Test
        @DisplayName("returns 422 when the email address is invalid")
        void returns422WhenEmailInvalid() {
            insertDissolution(aDissolution());

            ericPatch(DIRECTOR_PATH, COMPANY_NUMBER, OFFICER_ID_ONE)
                    .body(Map.of("email", "not-an-email"))
                    .exchange()
                    .expectStatus().isEqualTo(422);

            assertThat(findDirector(findOnlyDissolution(), OFFICER_ID_ONE).getEmail()).isEqualTo(OFFICER_ONE_EMAIL);
        }

        @Test
        @DisplayName("returns 401 when ERIC headers are missing")
        void returns401WithoutEricHeaders() {
            insertDissolution(aDissolution());

            client.patch().uri(DIRECTOR_PATH, COMPANY_NUMBER, OFFICER_ID_ONE)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("email", NEW_SIGNATORY_EMAIL))
                    .exchange()
                    .expectStatus().isUnauthorized();

            assertThat(findDirector(findOnlyDissolution(), OFFICER_ID_ONE).getEmail()).isEqualTo(OFFICER_ONE_EMAIL);
        }
    }

    private void stubCompanyProfile(CompanyProfileApi companyProfile) {
        stubFor(get(COMPANY_PROFILE_URI).willReturn(okJson(toJson(companyProfile))));
    }

    private void stubOfficers() {
        final List<CompanyOfficer> officers = Arrays.stream(new String[]{OFFICER_ID_ONE, OFFICER_ID_TWO}).map(officerId -> {
            final CompanyOfficer officer = CompanyOfficerFixtures.generateCompanyOfficer();
            officer.setLinks(CompanyOfficerFixtures.generateCompanyOfficerLinks(officerId));
            return officer;
        }).toList();
        final CompanyOfficersResponse response = new CompanyOfficersResponse();
        response.setItems(officers);
        stubFor(get(urlPathEqualTo(OFFICERS_URI)).willReturn(okJson(toJson(response))));
    }

    private static DissolutionTestDataBuilder aDissolution() {
        return DissolutionTestDataBuilder.aDissolution()
                .withCompanyNumber(COMPANY_NUMBER)
                .withCreatedBy(CreatedByTestDataBuilder.aCreatedBy().withUserId(ERIC_IDENTITY_VALUE).withEmail(ERIC_EMAIL))
                .withDirectors(signatory(OFFICER_ID_ONE, OFFICER_ONE_EMAIL), signatory(OFFICER_ID_TWO, OFFICER_TWO_EMAIL))
                .withActive(true);
    }

    private static DissolutionDirectorTestDataBuilder signatory(String officerId, String email) {
        return DissolutionDirectorTestDataBuilder.aDissolutionDirector().withOfficerId(officerId).withEmail(email);
    }

    private static DissolutionDirectorTestDataBuilder approvedSignatory() {
        return signatory(DissolutionRequestIT.OFFICER_ID_ONE, DissolutionRequestIT.OFFICER_ONE_EMAIL).withDirectorApproval(
                DirectorApprovalTestDataBuilder.aDirectorApproval());
    }

    private void insertDissolution(DissolutionTestDataBuilder builder) {
        mongoTemplate.insert(builder.withStatus(DissolutionStatus.PENDING).build());
    }

    private Dissolution findOnlyDissolution() {
        final List<Dissolution> stored = mongoTemplate.findAll(Dissolution.class);
        assertThat(stored).hasSize(1);
        return stored.getFirst();
    }

    private static DissolutionDirector findDirector(Dissolution dissolution, String officerId) {
        return dissolution.findSignatory(officerId).orElseThrow();
    }

    private void assertNoApprovals() {
        assertThat(findOnlyDissolution().getData().getDirectors())
                .extracting(DissolutionDirector::getOfficerId, DissolutionDirector::hasDirectorApproval)
                .containsExactlyInAnyOrder(tuple(OFFICER_ID_ONE, false), tuple(OFFICER_ID_TWO, false));
    }

    private static Map<String, Object> createBody(String officerOne) {
        return Map.of("directors", List.of(
                Map.of("officer_id", officerOne, "email", DissolutionRequestIT.OFFICER_ONE_EMAIL),
                Map.of("officer_id", DissolutionRequestIT.OFFICER_ID_TWO, "email", DissolutionRequestIT.OFFICER_TWO_EMAIL)));
    }

    private static Map<String, Object> approvalBody(String officerId) {
        return Map.of("officer_id", officerId, "has_approved", true, "ip_address", "127.0.0.1");
    }

    private RestTestClient.RequestBodySpec ericPost() {
        return client.post().uri(DissolutionRequestIT.BASE_PATH, DissolutionRequestIT.COMPANY_NUMBER)
                .headers(h -> h.addAll(ericUserHeaders(ERIC_EMAIL)))
                .contentType(MediaType.APPLICATION_JSON);
    }

    private RestTestClient.RequestBodySpec ericPatch(String path, Object... uriVars) {
        return client.patch().uri(path, uriVars)
                .headers(h -> h.addAll(ericUserHeaders(ERIC_EMAIL)))
                .contentType(MediaType.APPLICATION_JSON);
    }

    private RestTestClient.RequestHeadersSpec<?> ericGet() {
        return client.get().uri(DissolutionRequestIT.BASE_PATH, DissolutionRequestIT.COMPANY_NUMBER)
                .headers(h -> h.addAll(ericUserHeaders(ERIC_EMAIL)));
    }

    /**
     * Headers for a signed-in user with UPDATE permission on the company, as provided by the ERIC gateway.
     */
    private static HttpHeaders ericUserHeaders(String authorisedEmail) {
        final HttpHeaders headers = new HttpHeaders();
        headers.add(EricConstants.ERIC_IDENTITY, ERIC_IDENTITY_VALUE);
        headers.add("ERIC-Authorised-User", authorisedEmail);
        headers.add(HEADER_ERIC_REQUEST_ID, ERIC_REQUEST_ID);
        headers.add(EricConstants.ERIC_AUTHORISED_TOKEN_PERMISSIONS, String.format(
                "%s=%s %s=%s",
                Permission.Key.COMPANY_NUMBER, COMPANY_NUMBER,
                Permission.Key.COMPANY_STATUS, Permission.Value.UPDATE
        ));
        headers.add("ERIC-Access-Token", ERIC_ACCESS_TOKEN);
        return headers;
    }

    /**
     * Headers for an internal API-key caller, as used by the resend-email endpoint.
     */
    private static HttpHeaders apiKeyHeaders() {
        final HttpHeaders headers = new HttpHeaders();
        headers.add(EricConstants.ERIC_IDENTITY, IDENTITY_HEADER_VALUE);
        headers.add(EricConstants.ERIC_IDENTITY_TYPE, SecurityConstants.API_KEY_IDENTITY_TYPE);
        headers.add(EricConstants.ERIC_AUTHORISED_KEY_ROLES, SecurityConstants.INTERNAL_USER_ROLE);
        headers.add(HEADER_ERIC_REQUEST_ID, ERIC_REQUEST_ID);
        return headers;
    }
}
