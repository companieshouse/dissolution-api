package uk.gov.companieshouse.controller;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import uk.gov.companieshouse.api.model.transaction.Transaction;
import uk.gov.companieshouse.api.model.transaction.TransactionStatus;
import uk.gov.companieshouse.api.util.security.EricConstants;
import uk.gov.companieshouse.api.util.security.Permission;
import uk.gov.companieshouse.api.util.security.SecurityConstants;
import uk.gov.companieshouse.exception.TransactionNotFoundException;
import uk.gov.companieshouse.fixtures.TransactionFixtures;
import uk.gov.companieshouse.fixtures.TransactionTestDataBuilder;
import uk.gov.companieshouse.mapper.CostMapper;
import uk.gov.companieshouse.mapper.ValidationStatusResponseMapper;
import uk.gov.companieshouse.model.domain.GenerateFilingCommand;
import uk.gov.companieshouse.model.domain.GetDissolutionCostsCommand;
import uk.gov.companieshouse.model.domain.ValidateFilingCommand;
import uk.gov.companieshouse.service.TransactionService;
import uk.gov.companieshouse.service.cost.CostService;
import uk.gov.companieshouse.service.transaction.FilingService;

import static org.mockito.Mockito.isA;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static uk.gov.companieshouse.fixtures.TransactionFixtures.TRANSACTION_ID;
import static uk.gov.companieshouse.model.Constants.FILING_KIND_DS01;
import static uk.gov.companieshouse.model.Constants.HEADER_ERIC_REQUEST_ID;
import static uk.gov.companieshouse.model.Constants.TRANSACTION_KEY;

@WebMvcTest(FilingController.class)
@Import({ValidationStatusResponseMapper.class, CostMapper.class})
class FilingControllerTest {

    private static final String FILING_URI = "/private/company/{company-number}/transactions/{transaction_id}/dissolution/filings";
    private static final String VALIDATION_STATUS_URI = "/company/{company-number}/transactions/{transaction_id}/dissolution/validation-status";
    private static final String COST_URI = "/company/{company-number}/transactions/{transaction_id}/dissolution/costs";
    private static final String COMPANY_NUMBER = "12345678";
    private static final String ERIC_REQUEST_ID = "XaBcDeF12345";
    private static final String PASS_THROUGH_HEADER = "545345345";
    private static final String ERIC_ACCESS_TOKEN_HEADER = "ERIC-Access-Token";
    private static final String IDENTITY_HEADER_VALUE = "identity";
    private static final String AUTHORISED_USER_HEADER = "ERIC-Authorised-User";
    private static final String USER_ID = "1234";
    private static final String EMAIL = "user@mail.com";

    @MockitoBean
    private TransactionService transactionService;

    @MockitoBean
    private FilingService filingService;

    @MockitoBean
    private CostService costService;

    @Autowired
    private MockMvc mockMvc;

    private Transaction transaction;

    @BeforeEach
    void setup() {
        transaction = TransactionTestDataBuilder.aTransaction()
                .withId(TRANSACTION_ID)
                .withStatus(TransactionStatus.CLOSED)
                .withResources(TransactionFixtures.generateTransactionResource(FILING_KIND_DS01, COMPANY_NUMBER))
                .build();
        when(transactionService.getTransaction(TRANSACTION_ID)).thenReturn(transaction);
    }

    @Nested
    class GetFiling {

        @Test
        void getFiling_returnsNotFound_ifTransactionNotFound() throws Exception {
            when(transactionService.getTransaction(TRANSACTION_ID)).thenThrow(TransactionNotFoundException.class);

            mockMvc
                    .perform(
                            get(FILING_URI, COMPANY_NUMBER, TRANSACTION_ID)
                                    .headers(createApiKeyHttpHeaders())
                    )
                    .andExpect(status().isNotFound());

            verify(filingService, never()).generateDissolutionFiling(isA(GenerateFilingCommand.class));
        }

        @Test
        void getFiling_returnsInternalServerError_ifExceptionOccursWhenGeneratingFiling() throws Exception {
            when(filingService.generateDissolutionFiling(isA(GenerateFilingCommand.class)))
                    .thenThrow(new RuntimeException("Some error occurred while generating dissolution filing"));

            mockMvc
                    .perform(
                            get(FILING_URI, COMPANY_NUMBER, TRANSACTION_ID)
                                    .headers(createApiKeyHttpHeaders())
                                    .requestAttr(TRANSACTION_KEY, transaction)
                    )
                    .andExpect(status().isInternalServerError());

            verify(filingService).generateDissolutionFiling(isA(GenerateFilingCommand.class));
        }
    }

    @Nested
    class GetValidationStatus {

        @Test
        void when_unexpected_exception_occurs_then_INTERNAL_SERVER_ERROR_returned() throws Exception {
            when(filingService.validateForFiling(isA(ValidateFilingCommand.class)))
                    .thenThrow(new RuntimeException("Some error occurred while validating dissolution"));

            mockMvc
                    .perform(
                            get(VALIDATION_STATUS_URI, COMPANY_NUMBER, TRANSACTION_ID)
                                    .headers(createUserTokenHttpHeaders())
                                    .requestAttr(TRANSACTION_KEY, transaction)
                    )
                    .andExpect(status().isInternalServerError());

            verify(filingService).validateForFiling(isA(ValidateFilingCommand.class));
        }

    }

    @Nested
    class GetCosts {

        @Test
        void when_unexpected_exception_occurs_then_INTERNAL_SERVER_ERROR_returned() throws Exception {
            when(costService.getCosts(isA(GetDissolutionCostsCommand.class))).thenThrow(new RuntimeException("Server down"));

            mockMvc
                    .perform(
                            get(COST_URI, COMPANY_NUMBER, TRANSACTION_ID)
                                    .headers(createApiKeyHttpHeaders())
                                    .requestAttr(TRANSACTION_KEY, transaction)
                    )
                    .andExpect(status().isInternalServerError());
        }
    }

    private HttpHeaders createApiKeyHttpHeaders() {
        HttpHeaders headers = new HttpHeaders();

        headers.add(EricConstants.ERIC_IDENTITY, IDENTITY_HEADER_VALUE);
        headers.add(EricConstants.ERIC_IDENTITY_TYPE, SecurityConstants.API_KEY_IDENTITY_TYPE);
        headers.add(EricConstants.ERIC_AUTHORISED_KEY_ROLES, SecurityConstants.INTERNAL_USER_ROLE);
        headers.add(ERIC_ACCESS_TOKEN_HEADER, PASS_THROUGH_HEADER);
        headers.add(HEADER_ERIC_REQUEST_ID, ERIC_REQUEST_ID);

        return headers;
    }

    private HttpHeaders createUserTokenHttpHeaders() {
        HttpHeaders headers = new HttpHeaders();

        headers.add(EricConstants.ERIC_IDENTITY, USER_ID);
        headers.add(AUTHORISED_USER_HEADER, EMAIL);
        headers.add(HEADER_ERIC_REQUEST_ID, ERIC_REQUEST_ID);
        headers.add(EricConstants.ERIC_AUTHORISED_TOKEN_PERMISSIONS, String.format(
                "%s=%s %s=%s",
                Permission.Key.COMPANY_NUMBER, COMPANY_NUMBER,
                Permission.Key.COMPANY_STATUS, Permission.Value.UPDATE
        ));

        return headers;
    }

}
