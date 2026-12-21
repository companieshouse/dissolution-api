package uk.gov.companieshouse.controller;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayNameGeneration;
import org.junit.jupiter.api.DisplayNameGenerator;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;
import uk.gov.companieshouse.api.model.transaction.Transaction;
import uk.gov.companieshouse.api.model.transaction.TransactionStatus;
import uk.gov.companieshouse.api.util.security.EricConstants;
import uk.gov.companieshouse.api.util.security.Permission;
import uk.gov.companieshouse.exception.DissolutionDirectorApprovalException;
import uk.gov.companieshouse.exception.DissolutionNotFoundException;
import uk.gov.companieshouse.exception.TransactionNotFoundException;
import uk.gov.companieshouse.fixtures.PaymentFixtures;
import uk.gov.companieshouse.fixtures.TransactionTestDataBuilder;
import uk.gov.companieshouse.mapper.DissolutionInitiationMapper;
import uk.gov.companieshouse.model.domain.DissolutionDirectorApprovalCommand;
import uk.gov.companieshouse.model.domain.UpdateSignatoryDetailsCommand;
import uk.gov.companieshouse.model.dto.dissolution.DissolutionDirectorPatchRequest;
import uk.gov.companieshouse.model.dto.dissolution.DissolutionPatchRequest;
import uk.gov.companieshouse.model.dto.dissolution.PayByAccountRequest;
import uk.gov.companieshouse.service.CompanyProfileService;
import uk.gov.companieshouse.service.TransactionService;
import uk.gov.companieshouse.service.dissolution.DissolutionService;
import uk.gov.companieshouse.service.dissolution.validator.PaymentValidator;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static uk.gov.companieshouse.fixtures.DissolutionDirectorPatchRequestTestDataBuilder.aDissolutionDirectorPatchRequest;
import static uk.gov.companieshouse.fixtures.DissolutionFixtures.generateDissolutionPatchRequest;
import static uk.gov.companieshouse.fixtures.TransactionFixtures.TRANSACTION_ID;
import static uk.gov.companieshouse.model.Constants.HEADER_ERIC_REQUEST_ID;
import static uk.gov.companieshouse.model.Constants.TRANSACTION_KEY;

@WebMvcTest(TransactionsDissolutionController.class)
@Import(DissolutionInitiationMapper.class)
class TransactionsDissolutionControllerTest {

    private static final String DISSOLUTION_URI = "/company/{company-number}/transactions/{transaction_id}/dissolution";
    private static final String DISSOLUTION_APPROVAL_URI = DISSOLUTION_URI + "/approve";
    private static final String DISSOLUTION_SIGNATORY_DETAILS_URI = DISSOLUTION_URI + "/signatories/{officer_id}";
    private static final String DISSOLUTION_PAYMENT_URI = DISSOLUTION_URI + "/payment";
    private static final String COMPANY_NUMBER = "12345678";
    private static final String OFFICER_ID = "abc123";
    private static final String USER_ID = "1234";
    private static final String EMAIL = "user@example.com";
    private static final String OFFICER_EMAIL = "officer@example.com";
    private static final String ERIC_REQUEST_ID = "XaBcDeF12345";
    private static final String PASSTHROUGH_HEADER = "passthrough";
    private static final String AUTHORISED_USER_HEADER = "ERIC-Authorised-User";
    private static final String ERIC_ACCESS_TOKEN_HEADER = "ERIC-Access-Token";

    @MockitoBean
    private TransactionService transactionService;

    @MockitoBean
    private DissolutionService dissolutionService;

    @MockitoBean
    private CompanyProfileService companyProfileService;

    @MockitoBean
    private PaymentValidator paymentValidator;

    @Autowired
    private MockMvc mockMvc;

    private final ObjectMapper mapper = new ObjectMapper();

    private Transaction transaction;

    @BeforeEach
    void setup() {
        transaction = TransactionTestDataBuilder.aTransaction().withStatus(TransactionStatus.OPEN).withCompanyNumber(COMPANY_NUMBER).build();
        when(transactionService.getTransaction(TRANSACTION_ID)).thenReturn(transaction);
    }

    @Nested
    @DisplayNameGeneration(DisplayNameGenerator.ReplaceUnderscores.class)
    class patchDirectorApproval {

        @Test
        void when_transaction_does_not_exist_then_return_not_found() throws Exception {
            when(transactionService.getTransaction(TRANSACTION_ID)).thenThrow(TransactionNotFoundException.class);

            mockMvc
                    .perform(patch(DISSOLUTION_APPROVAL_URI, COMPANY_NUMBER, TRANSACTION_ID)
                            .headers(createHttpHeaders())
                            .requestAttr(TRANSACTION_KEY, transaction))
                    .andExpect(status().isNotFound());

            verify(dissolutionService, never()).addDirectorApproval(any(), any(), any());
        }

        @Test
        void when_director_is_not_pending_approval_then_return_bad_request() throws Exception {
            final DissolutionPatchRequest body = generateDissolutionPatchRequest();
            body.setOfficerId(OFFICER_ID);
            final var command = new DissolutionDirectorApprovalCommand(USER_ID, body.getOfficerId(), body.getIpAddress(), body.getHasApproved());

            doThrow(new DissolutionDirectorApprovalException("Director not pending approval"))
                    .when(dissolutionService).addDirectorApproval(COMPANY_NUMBER, transaction, command);

            mockMvc
                    .perform(
                            patch(DISSOLUTION_APPROVAL_URI, COMPANY_NUMBER, TRANSACTION_ID)
                                    .contentType(MediaType.APPLICATION_JSON_VALUE)
                                    .headers(createHttpHeaders())
                                    .requestAttr(TRANSACTION_KEY, transaction)
                                    .content(asJsonString(body)))
                    .andExpect(status().isBadRequest());
        }
    }

    @Nested
    @DisplayNameGeneration(DisplayNameGenerator.ReplaceUnderscores.class)
    class updateSignatoryDetails {

        @Test
        void when_no_email_provided_then_return_unprocessable_entity() throws Exception {
            final DissolutionDirectorPatchRequest body = aDissolutionDirectorPatchRequest().withEmail("").build();

            mockMvc
                    .perform(patch(DISSOLUTION_SIGNATORY_DETAILS_URI, COMPANY_NUMBER, TRANSACTION_ID, OFFICER_ID)
                            .contentType(MediaType.APPLICATION_JSON_VALUE)
                            .headers(createHttpHeaders())
                            .requestAttr(TRANSACTION_KEY, transaction)
                            .content(asJsonString(body)))
                    .andExpect(status().is(HttpStatus.UNPROCESSABLE_CONTENT.value()))
                    .andExpect(content().json("{'email':'must not be blank'}"));
        }

        @Test
        void when_invalid_on_behalf_name_provided_then_return_unprocessable_entity() throws Exception {
            final DissolutionDirectorPatchRequest body = aDissolutionDirectorPatchRequest()
                    .withEmail(OFFICER_EMAIL)
                    .withOnBehalfName("")
                    .build();

            mockMvc
                    .perform(patch(DISSOLUTION_SIGNATORY_DETAILS_URI, COMPANY_NUMBER, TRANSACTION_ID, OFFICER_ID)
                            .contentType(MediaType.APPLICATION_JSON_VALUE)
                            .headers(createHttpHeaders())
                            .requestAttr(TRANSACTION_KEY, transaction)
                            .content(asJsonString(body)))
                    .andExpect(status().is(HttpStatus.UNPROCESSABLE_CONTENT.value()))
                    .andExpect(content().json("{'onBehalfName':'size must be between 1 and 250'}"));
        }

        @Test
        void when_dissolution_does_not_exist_then_return_not_found() throws Exception {
            final DissolutionDirectorPatchRequest body = aDissolutionDirectorPatchRequest().build();
            final var command = new UpdateSignatoryDetailsCommand(transaction, COMPANY_NUMBER, USER_ID, OFFICER_ID, body.getEmail(), body.getOnBehalfName());

            doThrow(new DissolutionNotFoundException("Dissolution not found"))
                    .when(dissolutionService).findAndUpdateSignatory(command);

            mockMvc
                    .perform(patch(DISSOLUTION_SIGNATORY_DETAILS_URI, COMPANY_NUMBER, TRANSACTION_ID, OFFICER_ID)
                            .contentType(MediaType.APPLICATION_JSON_VALUE)
                            .headers(createHttpHeaders())
                            .requestAttr(TRANSACTION_KEY, transaction)
                            .content(asJsonString(body)))
                    .andExpect(status().isNotFound());
        }

        @Test
        void when_transaction_does_not_exist_then_return_not_found() throws Exception {
            when(transactionService.getTransaction(TRANSACTION_ID)).thenThrow(TransactionNotFoundException.class);

            mockMvc
                    .perform(patch(DISSOLUTION_SIGNATORY_DETAILS_URI, COMPANY_NUMBER, TRANSACTION_ID, OFFICER_ID)
                            .headers(createHttpHeaders())
                            .requestAttr(TRANSACTION_KEY, transaction))
                    .andExpect(status().isNotFound());

            verify(dissolutionService, never()).findAndUpdateSignatory(any());
        }
    }

    @Nested
    @DisplayNameGeneration(DisplayNameGenerator.ReplaceUnderscores.class)
    class patchTransactionWhenPayByAccount {
        private PayByAccountRequest patchRequest;

        @BeforeEach
        void setUp() {
            patchRequest = PaymentFixtures.generatePayByAccountRequest();
        }

        @Test
        void when_no_transactions_is_not_found_then_patch_transaction_payment_throws_notFound() throws Exception {
            doThrow(new TransactionNotFoundException("Transaction not found"))
                    .when(transactionService).getTransaction(any());
            mockMvc
                    .perform(patch(DISSOLUTION_PAYMENT_URI, COMPANY_NUMBER, TRANSACTION_ID)
                            .contentType(MediaType.APPLICATION_JSON_VALUE)
                            .headers(createHttpHeaders())
                            .requestAttr(TRANSACTION_KEY, transaction)
                            .content(asJsonString(patchRequest)))
                    .andExpect(status().isNotFound());
        }
    }

    private HttpHeaders createHttpHeaders() {
        HttpHeaders headers = new HttpHeaders();

        headers.add(EricConstants.ERIC_IDENTITY, USER_ID);
        headers.add(AUTHORISED_USER_HEADER, EMAIL);
        headers.add(EricConstants.ERIC_AUTHORISED_TOKEN_PERMISSIONS, String.format(
                "%s=%s %s=%s",
                Permission.Key.COMPANY_NUMBER, COMPANY_NUMBER,
                Permission.Key.COMPANY_STATUS, Permission.Value.UPDATE
        ));
        headers.add(ERIC_ACCESS_TOKEN_HEADER, PASSTHROUGH_HEADER);
        headers.add(HEADER_ERIC_REQUEST_ID, ERIC_REQUEST_ID);

        return headers;
    }

    private <T> String asJsonString(T body) {
        try {
            return mapper.writeValueAsString(body);
        } catch (final Exception e) {
            throw new RuntimeException(e);
        }
    }
}
