package uk.gov.companieshouse.service.dissolution;

import org.springframework.stereotype.Service;
import uk.gov.companieshouse.client.OracleQueryClient;

@Service
public class DissolutionActiveService {

    private final OracleQueryClient oracleQueryClient;

    public DissolutionActiveService(OracleQueryClient oracleQueryClient) {
        this.oracleQueryClient = oracleQueryClient;
    }

    public boolean isDissolutionActive(final String companyNumber) {
        return oracleQueryClient.isDissolutionActive(companyNumber);
    }
}
