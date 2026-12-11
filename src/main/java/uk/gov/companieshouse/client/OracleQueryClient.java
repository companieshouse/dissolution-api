package uk.gov.companieshouse.client;

import org.springframework.stereotype.Service;
import uk.gov.companieshouse.api.error.ApiErrorResponseException;
import uk.gov.companieshouse.api.handler.exception.URIValidationException;
import uk.gov.companieshouse.api.model.company.DissolutionActiveJson;
import uk.gov.companieshouse.api.sdk.ApiClientService;
import uk.gov.companieshouse.exception.ServiceException;
import uk.gov.companieshouse.exception.ServiceUnavailableException;
import uk.gov.companieshouse.logging.Logger;

@Service
public class OracleQueryClient {

    private static final String DISSOLUTION_ACTIVE_URI = "/company/%s/dissolution-active";

    private final ApiClientService apiClientService;
    private final Logger logger;

    public OracleQueryClient(ApiClientService apiClientService, Logger logger) {
        this.apiClientService = apiClientService;
        this.logger = logger;
    }

    /**
     * Ask oracle-query-api whether a dissolution is already active for a company in CHIPS.
     * The call is service-to-service, so it is made with the internal API key rather than the user's token.
     *
     * @param companyNumber the Company Number
     * @return true if a dissolution is already active, otherwise false
     * @throws ServiceUnavailableException if oracle-query-api is unavailable or returns an error
     * @throws ServiceException if the request is invalid or the response is empty
     */
    public boolean isDissolutionActive(final String companyNumber) {
        try {
            final DissolutionActiveJson response = apiClientService.getInternalApiClient()
                    .privateCompanyResourceHandler()
                    .getDissolutionActive(String.format(DISSOLUTION_ACTIVE_URI, companyNumber))
                    .execute()
                    .getData();

            if (response == null) {
                throw new ServiceException("Empty dissolution active response for company " + companyNumber);
            }

            logger.info("Retrieved dissolution active status for company: " + companyNumber);
            return response.isDissolutionActive();
        } catch (final ApiErrorResponseException e) {
            throw new ServiceUnavailableException("The oracle query service is unavailable. Try again later", e);
        } catch (final URIValidationException e) {
            throw new ServiceException("Error retrieving dissolution active status for company " + companyNumber, e);
        }
    }
}
