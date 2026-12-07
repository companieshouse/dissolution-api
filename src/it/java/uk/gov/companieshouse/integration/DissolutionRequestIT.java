package uk.gov.companieshouse.integration;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static uk.gov.companieshouse.model.Constants.HEADER_ERIC_REQUEST_ID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.client.RestTestClient;
import uk.gov.companieshouse.api.util.security.EricConstants;
import uk.gov.companieshouse.api.util.security.Permission;
import uk.gov.companieshouse.fixtures.CreatedByTestDataBuilder;
import uk.gov.companieshouse.fixtures.DissolutionDirectorTestDataBuilder;
import uk.gov.companieshouse.fixtures.DissolutionTestDataBuilder;
import uk.gov.companieshouse.model.dto.barcode.BarcodeResponse;
import uk.gov.companieshouse.model.enums.DissolutionStatus;

class DissolutionRequestIT extends AbstractIntegrationTest {

    private static final String COMPANY_NUMBER = "10001";
    private static final String OFFICER_ID_ONE = "03333333";
    private static final String OFFICER_ONE_EMAIL = "john@doe.com";
    private static final String OFFICER_ID_TWO = "06666666";
    private static final String OFFICER_TWO_EMAIL = "fred@mercure.com";
    private static final String ERIC_IDENTITY_VALUE = "user123";
    private static final String ERIC_EMAIL = "user@mail.com";
    private static final String ERIC_REQUEST_ID = "XaBcDeF12345";
    private static final String ERIC_ACCESS_TOKEN = "{\"token_type\":\"Bearer\",\"access_token\":\"test-token\",\"expires_in\":3600}";

    private static final String BASE_PATH = "/dissolution-request/{companyNumber}";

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

    /**
     * Tests for the GET /dissolution-request/{companyNumber} endpoint, which retrieves the dissolution application for a company.
     * This is the only legacy endpoint still used after migration to the transaction model.
     */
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

    private void insertDissolution(DissolutionTestDataBuilder builder) {
        mongoTemplate.insert(builder.withStatus(DissolutionStatus.PENDING).build());
    }

    private RestTestClient.RequestHeadersSpec<?> ericGet() {
        return client.get().uri(DissolutionRequestIT.BASE_PATH, DissolutionRequestIT.COMPANY_NUMBER)
                .headers(h -> h.addAll(ericUserHeaders()));
    }

    /**
     * Headers for a signed-in user with UPDATE permission on the company, as provided by the ERIC gateway.
     */
    private static HttpHeaders ericUserHeaders() {
        final HttpHeaders headers = new HttpHeaders();
        headers.add(EricConstants.ERIC_IDENTITY, ERIC_IDENTITY_VALUE);
        headers.add("ERIC-Authorised-User", DissolutionRequestIT.ERIC_EMAIL);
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
