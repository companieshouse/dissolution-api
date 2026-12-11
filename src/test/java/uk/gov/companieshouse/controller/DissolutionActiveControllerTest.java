package uk.gov.companieshouse.controller;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import uk.gov.companieshouse.api.util.security.EricConstants;
import uk.gov.companieshouse.api.util.security.Permission;
import uk.gov.companieshouse.exception.ServiceUnavailableException;
import uk.gov.companieshouse.service.TransactionService;
import uk.gov.companieshouse.service.dissolution.DissolutionActiveService;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SuppressWarnings("UastIncorrectHttpHeaderInspection")
@WebMvcTest(DissolutionActiveController.class)
class DissolutionActiveControllerTest {

    private static final String DISSOLUTION_ACTIVE_URI = "/dissolution-request/{company-number}/dissolution-active";
    private static final String COMPANY_NUMBER = "12345678";
    private static final String USER_ID = "1234";

    @MockitoBean
    private DissolutionActiveService service;

    @MockitoBean
    private TransactionService transactionService;

    @Autowired
    private MockMvc mockMvc;

    @Test
    void isDissolutionActiveReturnsUnauthorisedIfNoCredentialsAreProvided() throws Exception {
        mockMvc.perform(get(DISSOLUTION_ACTIVE_URI, COMPANY_NUMBER))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(service);
    }

    @Test
    void isDissolutionActiveReturnsUnauthorisedIfNoTokenPermissionsAreProvided() throws Exception {
        final HttpHeaders headers = new HttpHeaders();
        headers.add(EricConstants.ERIC_IDENTITY, USER_ID);

        mockMvc.perform(get(DISSOLUTION_ACTIVE_URI, COMPANY_NUMBER).headers(headers))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(service);
    }

    @Test
    void isDissolutionActiveReturnsUnauthorisedIfCompanyNumberTokenPermissionDoesNotMatchUri() throws Exception {
        final HttpHeaders headers = createHttpHeaders("00000000");

        mockMvc.perform(get(DISSOLUTION_ACTIVE_URI, COMPANY_NUMBER).headers(headers))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(service);
    }

    @Test
    void isDissolutionActiveReturnsTrueIfDissolutionIsAlreadyActive() throws Exception {
        when(service.isDissolutionActive(COMPANY_NUMBER)).thenReturn(true);

        mockMvc.perform(get(DISSOLUTION_ACTIVE_URI, COMPANY_NUMBER).headers(createHttpHeaders(COMPANY_NUMBER)))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"is_dissolution_active\":true}"));
    }

    @Test
    void isDissolutionActiveReturnsFalseIfDissolutionIsNotActive() throws Exception {
        when(service.isDissolutionActive(COMPANY_NUMBER)).thenReturn(false);

        mockMvc.perform(get(DISSOLUTION_ACTIVE_URI, COMPANY_NUMBER).headers(createHttpHeaders(COMPANY_NUMBER)))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"is_dissolution_active\":false}"));
    }

    @Test
    void isDissolutionActiveReturnsServiceUnavailableIfOracleQueryApiIsUnavailable() throws Exception {
        when(service.isDissolutionActive(COMPANY_NUMBER)).thenThrow(new ServiceUnavailableException());

        mockMvc.perform(get(DISSOLUTION_ACTIVE_URI, COMPANY_NUMBER).headers(createHttpHeaders(COMPANY_NUMBER)))
                .andExpect(status().isServiceUnavailable());
    }

    private HttpHeaders createHttpHeaders(final String companyNumber) {
        final HttpHeaders httpHeaders = new HttpHeaders();
        httpHeaders.add(EricConstants.ERIC_IDENTITY, USER_ID);
        httpHeaders.add(EricConstants.ERIC_AUTHORISED_TOKEN_PERMISSIONS, String.format(
                "%s=%s %s=%s",
                Permission.Key.COMPANY_NUMBER, companyNumber,
                Permission.Key.COMPANY_STATUS, Permission.Value.UPDATE
        ));

        return httpHeaders;
    }
}
