package uk.gov.companieshouse.integration;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.noContent;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.patch;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.boot.test.context.SpringBootTest.WebEnvironment.RANDOM_PORT;
import static uk.gov.companieshouse.model.Constants.FILING_KIND_DS01;
import static uk.gov.companieshouse.model.Constants.HEADER_ERIC_REQUEST_ID;

import com.google.api.client.auth.oauth2.TokenResponse;
import java.io.IOException;
import java.util.Arrays;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.testcontainers.mongodb.MongoDBContainer;
import org.wiremock.spring.ConfigureWireMock;
import org.wiremock.spring.EnableWireMock;
import tools.jackson.databind.json.JsonMapper;
import uk.gov.companieshouse.api.ApiClient;
import uk.gov.companieshouse.api.InternalApiClient;
import uk.gov.companieshouse.api.http.ApiKeyHttpClient;
import uk.gov.companieshouse.api.http.HttpClient;
import uk.gov.companieshouse.api.http.OAuthHttpClient;
import uk.gov.companieshouse.api.model.transaction.Transaction;
import uk.gov.companieshouse.api.model.transaction.TransactionStatus;
import uk.gov.companieshouse.api.sdk.ApiClientService;
import uk.gov.companieshouse.api.util.security.EricConstants;
import uk.gov.companieshouse.api.util.security.Permission;
import uk.gov.companieshouse.api.util.security.SecurityConstants;
import uk.gov.companieshouse.config.AbstractMongoConfig;
import uk.gov.companieshouse.api.model.common.DateOfBirth;
import uk.gov.companieshouse.fixtures.CompanyOfficerFixtures;
import uk.gov.companieshouse.fixtures.DissolutionDirectorTestDataBuilder;
import uk.gov.companieshouse.fixtures.TransactionFixtures;
import uk.gov.companieshouse.fixtures.TransactionTestDataBuilder;
import uk.gov.companieshouse.model.dto.companyofficers.CompanyOfficer;
import uk.gov.companieshouse.model.dto.companyofficers.CompanyOfficersResponse;

/**
 * Base class for integration tests. Runs the full application on a random port against a shared
 * MongoDB Testcontainer, with every outbound HTTP dependency pointed at WireMock on a random port.
 *
 * <p>Keep all {@code @MockitoBean}s here: declaring one in a subclass changes the context cache key,
 * starting another Spring context (and WireMock server) for that class.
 */
@SpringBootTest(webEnvironment = RANDOM_PORT)
@ActiveProfiles("it")
@AutoConfigureRestTestClient
// Setting baseUrlProperties replaces the default, so wiremock.server.baseUrl must be listed explicitly.
@EnableWireMock(@ConfigureWireMock(baseUrlProperties = {
        "wiremock.server.baseUrl",
        "api.url",
        "barcodeGenerator.host",
        "cdn.host",
        "chips.host",
        "companyProfile.host",
        "documentRender.host",
        "kafka.api.url",
        "payments.url"
}))
public abstract class AbstractIntegrationTest {

    private static final String TEST_API_KEY = "test-api-key";

    protected static final String IDENTITY_HEADER_VALUE = "internal-user";
    protected static final String ERIC_IDENTITY_VALUE = "user123";
    protected static final String ERIC_EMAIL = "user@mail.com";
    protected static final String ERIC_REQUEST_ID = "XaBcDeF12345";
    protected static final String ERIC_ACCESS_TOKEN = "{\"token_type\":\"Bearer\",\"access_token\":\"test-token\",\"expires_in\":3600}";

    protected static final String TRANSACTION_ID = TransactionFixtures.TRANSACTION_ID;
    protected static final String TRANSACTION_URI = "/transactions/" + TRANSACTION_ID;
    protected static final String PRIVATE_TRANSACTION_URI = "/private/transactions/" + TRANSACTION_ID;
    protected static final String SEND_EMAIL_URI = "/send-email";
    protected static final String DISSOLUTION_PATH = "/company/{companyNumber}/transactions/{transactionId}/dissolution";
    protected static final String INITIATION_PATH = DISSOLUTION_PATH + "/initiation";
    protected static final String APPROVE_PATH = DISSOLUTION_PATH + "/approve";
    protected static final String PAYMENT_PATH = DISSOLUTION_PATH + "/payment";

    @ServiceConnection
    static final MongoDBContainer mongoDBContainer = new MongoDBContainer(AbstractMongoConfig.MONGO_IMAGE).withReplicaSet();

    static {
        mongoDBContainer.start();
    }

    @Autowired
    protected RestTestClient client;

    @Autowired
    protected MongoTemplate mongoTemplate;

    @Autowired
    protected JsonMapper jsonMapper;

    // The real ApiClientService builds SDK clients from API_URL etc. environment variables, which
    // can't be changed at runtime. Mocking it lets the SDK target WireMock's random port instead,
    // while still authenticating with whatever pass-through token the application hands it.
    @MockitoBean
    protected ApiClientService apiClientService;

    @Value("${wiremock.server.baseUrl}")
    private String wireMockBaseUrl;

    @BeforeEach
    void resetState() throws IOException {
        mongoTemplate.getDb().drop();
        stubSdkClients();
    }

    protected void stubEmailApi() {
        stubFor(post(SEND_EMAIL_URI).willReturn(aResponse().withStatus(200)));
    }

    private void stubSdkClients() throws IOException {
        when(apiClientService.getApiClient()).thenAnswer(inv -> configureWireMock(new ApiClient(httpClientFor(null))));
        when(apiClientService.getInternalApiClient()).thenAnswer(inv -> configureWireMock(new InternalApiClient(httpClientFor(null))));
        // any() rather than anyString(): the pass-through header is null when no ERIC-Access-Token is sent.
        when(apiClientService.getApiClient(any())).thenAnswer(inv -> configureWireMock(new ApiClient(httpClientFor(inv.getArgument(0)))));
        when(apiClientService.getInternalApiClient(any())).thenAnswer(inv -> configureWireMock(new InternalApiClient(httpClientFor(inv.getArgument(0)))));
    }

    /**
     * Mirrors {@code ApiSdkManager.getSDK(passthroughHeader)}: a Bearer pass-through token becomes an
     * {@link OAuthHttpClient}, so tests can verify the caller's token reaches downstream APIs.
     */
    private HttpClient httpClientFor(String passthroughHeader) {
        if (passthroughHeader == null || passthroughHeader.isEmpty()) {
            return new ApiKeyHttpClient(TEST_API_KEY);
        }
        final String accessToken = jsonMapper.readTree(passthroughHeader).get("access_token").asString();
        return new OAuthHttpClient(new TokenResponse().setAccessToken(accessToken));
    }

    private <T extends ApiClient> T configureWireMock(T apiClient) {
        apiClient.setBasePath(wireMockBaseUrl);
        apiClient.setBasePaymentsPath(wireMockBaseUrl);
        apiClient.setBaseDocumentAPIPath(wireMockBaseUrl);
        apiClient.setBaseOracleQueryApiPath(wireMockBaseUrl);
        if (apiClient instanceof InternalApiClient internalApiClient) {
            internalApiClient.setInternalBasePath(wireMockBaseUrl);
        }
        return apiClient;
    }

    protected String toJson(Object body) {
        return jsonMapper.writeValueAsString(body);
    }

    protected void stubTransaction(Transaction transaction) {
        stubFor(get(TRANSACTION_URI).willReturn(okJson(toJson(transaction))));
    }

    protected void stubPrivateTransactionUpdate() {
        stubFor(patch(PRIVATE_TRANSACTION_URI).willReturn(noContent()));
    }

    protected static Transaction transaction(TransactionStatus status, String companyNumber) {
        return TransactionTestDataBuilder.aTransaction()
                .withStatus(status)
                .withCompanyNumber(companyNumber)
                .withResources(TransactionFixtures.generateTransactionResource(FILING_KIND_DS01, companyNumber))
                .build();
    }

    protected static Transaction unlinkedTransaction(TransactionStatus status, String companyNumber) {
        return TransactionTestDataBuilder.aTransaction()
                .withStatus(status)
                .withCompanyNumber(companyNumber)
                .withResources(Map.of())
                .build();
    }

    protected static DissolutionDirectorTestDataBuilder signatory(String officerId, String email) {
        return DissolutionDirectorTestDataBuilder.aDissolutionDirector().withOfficerId(officerId).withEmail(email);
    }

    protected static CompanyOfficer officer(String officerId) {
        final CompanyOfficer officer = CompanyOfficerFixtures.generateCompanyOfficer();
        officer.setLinks(CompanyOfficerFixtures.generateCompanyOfficerLinks(officerId));
        return officer;
    }

    /**
     * Builds an officer with a specific month/year date of birth, as returned by the public officers API.
     */
    protected static CompanyOfficer officer(String officerId, long dobMonth, long dobYear) {
        final CompanyOfficer officer = officer(officerId);
        final DateOfBirth dateOfBirth = new DateOfBirth();
        dateOfBirth.setMonth(dobMonth);
        dateOfBirth.setYear(dobYear);
        officer.setDateOfBirth(dateOfBirth);
        return officer;
    }

    protected static CompanyOfficersResponse officersResponse(String... officerIds) {
        final CompanyOfficersResponse response = new CompanyOfficersResponse();
        response.setItems(Arrays.stream(officerIds).map(AbstractIntegrationTest::officer).toList());
        return response;
    }

    protected static CompanyOfficersResponse officersResponse(CompanyOfficer... officers) {
        final CompanyOfficersResponse response = new CompanyOfficersResponse();
        response.setItems(Arrays.asList(officers));
        return response;
    }

    /**
     * Headers for an internal API-key caller, as provided by the API gateway.
     */
    protected static HttpHeaders apiKeyHeaders() {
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
    protected static HttpHeaders ericUserHeaders(String userId, String companyNumber, String companyStatusPermission) {
        final HttpHeaders headers = new HttpHeaders();
        headers.add(EricConstants.ERIC_IDENTITY, userId);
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

    protected static HttpHeaders ericUserHeaders(String userId, String companyNumber) {
        return ericUserHeaders(userId, companyNumber, Permission.Value.UPDATE);
    }
}
