package uk.gov.companieshouse.service.dissolution;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import uk.gov.companieshouse.client.OracleQueryClient;
import uk.gov.companieshouse.exception.ServiceUnavailableException;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DissolutionActiveServiceTest {

    private static final String COMPANY_NUMBER = "12345678";

    @Mock
    private OracleQueryClient oracleQueryClient;

    @InjectMocks
    private DissolutionActiveService service;

    @Test
    void isDissolutionActiveReturnsTrueWhenClientReportsDissolutionActive() {
        when(oracleQueryClient.isDissolutionActive(COMPANY_NUMBER)).thenReturn(true);

        assertTrue(service.isDissolutionActive(COMPANY_NUMBER));
    }

    @Test
    void isDissolutionActiveReturnsFalseWhenClientReportsNoDissolutionActive() {
        when(oracleQueryClient.isDissolutionActive(COMPANY_NUMBER)).thenReturn(false);

        assertFalse(service.isDissolutionActive(COMPANY_NUMBER));
    }

    @Test
    void isDissolutionActivePropagatesClientException() {
        when(oracleQueryClient.isDissolutionActive(COMPANY_NUMBER)).thenThrow(new ServiceUnavailableException());

        assertThrows(ServiceUnavailableException.class, () -> service.isDissolutionActive(COMPANY_NUMBER));
    }
}
