package uk.gov.companieshouse.client;

import com.google.api.client.http.HttpHeaders;
import com.google.api.client.http.HttpResponseException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import uk.gov.companieshouse.api.InternalApiClient;
import uk.gov.companieshouse.api.error.ApiErrorResponseException;
import uk.gov.companieshouse.api.handler.company.PrivateCompanyResourceHandler;
import uk.gov.companieshouse.api.handler.company.request.PrivateCompanyDissolutionActiveGet;
import uk.gov.companieshouse.api.handler.exception.URIValidationException;
import uk.gov.companieshouse.api.model.ApiResponse;
import uk.gov.companieshouse.api.model.company.DissolutionActiveJson;
import uk.gov.companieshouse.api.sdk.ApiClientService;
import uk.gov.companieshouse.exception.ServiceException;
import uk.gov.companieshouse.exception.ServiceUnavailableException;
import uk.gov.companieshouse.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OracleQueryClientTest {

    private static final String COMPANY_NUMBER = "12345678";
    private static final String URI = "/company/" + COMPANY_NUMBER + "/dissolution-active";

    @Mock
    private ApiClientService apiClientService;
    @Mock
    private InternalApiClient internalApiClient;
    @Mock
    private PrivateCompanyResourceHandler privateCompanyResourceHandler;
    @Mock
    private PrivateCompanyDissolutionActiveGet dissolutionActiveGet;
    @Mock
    private ApiResponse<DissolutionActiveJson> apiResponse;
    @Mock
    private Logger logger;

    private OracleQueryClient client;

    @BeforeEach
    void setUp() {
        client = new OracleQueryClient(apiClientService, logger);

        when(apiClientService.getInternalApiClient()).thenReturn(internalApiClient);
        when(internalApiClient.privateCompanyResourceHandler()).thenReturn(privateCompanyResourceHandler);
        when(privateCompanyResourceHandler.getDissolutionActive(URI)).thenReturn(dissolutionActiveGet);
    }

    @Test
    void isDissolutionActiveReturnsTrueWhenOracleQueryApiReportsDissolutionActive() throws Exception {
        when(dissolutionActiveGet.execute()).thenReturn(apiResponse);
        when(apiResponse.getData()).thenReturn(buildResponse(true));

        assertTrue(client.isDissolutionActive(COMPANY_NUMBER));
        verify(privateCompanyResourceHandler).getDissolutionActive(URI);
    }

    @Test
    void isDissolutionActiveReturnsFalseWhenOracleQueryApiReportsNoDissolutionActive() throws Exception {
        when(dissolutionActiveGet.execute()).thenReturn(apiResponse);
        when(apiResponse.getData()).thenReturn(buildResponse(false));

        assertFalse(client.isDissolutionActive(COMPANY_NUMBER));
    }

    @Test
    void isDissolutionActiveThrowsServiceExceptionWhenResponseIsEmpty() throws Exception {
        when(dissolutionActiveGet.execute()).thenReturn(apiResponse);
        when(apiResponse.getData()).thenReturn(null);

        assertThrows(ServiceException.class, () -> client.isDissolutionActive(COMPANY_NUMBER));
    }

    @Test
    void isDissolutionActiveThrowsServiceUnavailableExceptionWhenOracleQueryApiReturnsAnError() throws Exception {
        when(dissolutionActiveGet.execute()).thenThrow(
                new ApiErrorResponseException(new HttpResponseException.Builder(500, "error", new HttpHeaders())));

        assertThrows(ServiceUnavailableException.class, () -> client.isDissolutionActive(COMPANY_NUMBER));
    }

    @Test
    void isDissolutionActiveThrowsServiceExceptionWhenUriIsInvalid() throws Exception {
        when(dissolutionActiveGet.execute()).thenThrow(URIValidationException.class);

        assertThrows(ServiceException.class, () -> client.isDissolutionActive(COMPANY_NUMBER));
    }

    private DissolutionActiveJson buildResponse(boolean dissolutionActive) {
        final DissolutionActiveJson json = new DissolutionActiveJson();
        json.setDissolutionActive(dissolutionActive);
        return json;
    }
}
