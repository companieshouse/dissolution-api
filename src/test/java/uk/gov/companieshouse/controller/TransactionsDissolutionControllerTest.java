package uk.gov.companieshouse.controller;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayNameGeneration;
import org.junit.jupiter.api.DisplayNameGenerator;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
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
import uk.gov.companieshouse.exception.ConflictException;
import uk.gov.companieshouse.exception.DissolutionDirectorApprovalException;
import uk.gov.companieshouse.exception.DissolutionInvalidSignatoriesException;
import uk.gov.companieshouse.exception.DissolutionNotFoundException;
import uk.gov.companieshouse.exception.DissolutionNotLinkedToTransactionException;
import uk.gov.companieshouse.exception.DissolutionSignatoryNotFoundException;
import uk.gov.companieshouse.exception.DissolutionUpdateSignatoryException;
import uk.gov.companieshouse.exception.InvalidTransactionStateException;
import uk.gov.companieshouse.exception.NotDissolutionApplicantException;
import uk.gov.companieshouse.exception.NotFoundException;
import uk.gov.companieshouse.exception.ServiceException;
import uk.gov.companieshouse.exception.TransactionNotFoundException;
import uk.gov.companieshouse.fixtures.PaymentFixtures;
import uk.gov.companieshouse.fixtures.TransactionTestDataBuilder;
import uk.gov.companieshouse.mapper.DissolutionInitiationMapper;
import uk.gov.companieshouse.model.domain.CreateDraftDissolutionCommand;
import uk.gov.companieshouse.model.domain.DeleteDissolutionAccountCommand;
import uk.gov.companieshouse.model.domain.DissolutionDirectorApprovalCommand;
import uk.gov.companieshouse.model.domain.PayByAccountCommand;
import uk.gov.companieshouse.model.domain.ResendSignatoryNotificationCommand;
import uk.gov.companieshouse.model.domain.UpdateSignatoryDetailsCommand;
import uk.gov.companieshouse.model.dto.companyprofile.CompanyProfile;
import uk.gov.companieshouse.model.dto.dissolution.DissolutionCreateDraftResponse;
import uk.gov.companieshouse.model.dto.dissolution.DissolutionDirectorPatchRequest;
import uk.gov.companieshouse.model.dto.dissolution.DissolutionInitiationRequest;
import uk.gov.companieshouse.model.dto.dissolution.DissolutionLinks;
import uk.gov.companieshouse.model.dto.dissolution.DissolutionPatchRequest;
import uk.gov.companieshouse.model.dto.dissolution.PayByAccountRequest;
import uk.gov.companieshouse.service.CompanyProfileService;
import uk.gov.companieshouse.service.TransactionService;
import uk.gov.companieshouse.service.dissolution.DissolutionService;
import uk.gov.companieshouse.service.dissolution.validator.PaymentValidator;

import java.util.Arrays;
import java.util.Collections;
import java.util.stream.Stream;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static uk.gov.companieshouse.fixtures.CompanyProfileFixtures.generateCompanyProfile;
import static uk.gov.companieshouse.fixtures.DirectorRequestTestDataBuilder.aDirectorRequest;
import static uk.gov.companieshouse.fixtures.DissolutionDirectorPatchRequestTestDataBuilder.aDissolutionDirectorPatchRequest;
import static uk.gov.companieshouse.fixtures.DissolutionFixtures.generateDissolutionPatchRequest;
import static uk.gov.companieshouse.fixtures.DissolutionInitiationRequestTestDataBuilder.aDissolutionInitiationRequest;
import static uk.gov.companieshouse.fixtures.TransactionFixtures.TRANSACTION_ID;
import static uk.gov.companieshouse.model.Constants.HEADER_ERIC_REQUEST_ID;
import static uk.gov.companieshouse.model.Constants.TRANSACTION_KEY;

@WebMvcTest(TransactionsDissolutionController.class)
@Import(DissolutionInitiationMapper.class)
class TransactionsDissolutionControllerTest {

    private static final String DISSOLUTION_URI = "/company/{company-number}/transactions/{transaction_id}/dissolution";
    private static final String DISSOLUTION_APPROVAL_URI = DISSOLUTION_URI + "/approve";
    private static final String DISSOLUTION_INITIATION_URI = DISSOLUTION_URI + "/initiation";
    private static final String DISSOLUTION_SIGNATORY_DETAILS_URI = DISSOLUTION_URI + "/signatories/{officer_id}";
    private static final String DISSOLUTION_SIGNATORY_NOTIFICATION_URI = DISSOLUTION_SIGNATORY_DETAILS_URI + "/signature-notification";
    private static final String DISSOLUTION_PAYMENT_URI = DISSOLUTION_URI + "/payment";
    private static final String COMPANY_NUMBER = "12345678";
    private static final String OFFICER_ID = "abc123";
    private static final String USER_ID = "1234";
    private static final String EMAIL = "user@example.com";
    private static final String OFFICER_EMAIL = "officer@example.com";
    private static final String IP_ADDRESS = "127.0.0.1";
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

    static Stream<Arguments> invalidDirectorsRequests() {
        return Stream.of(
                Arguments.of(
                        "directors is null",
                        aDissolutionInitiationRequest().withDirectors(null).build()),
                Arguments.of(
                        "directors is empty",
                        aDissolutionInitiationRequest().withDirectors(Collections.emptyList()).build()),
                Arguments.of(
                        "directors contains a null element",
                        aDissolutionInitiationRequest().withDirectors(Arrays.asList(aDirectorRequest().build(), null)).build())
        );
    }

    @Test
    void submitDraftDissolution_returnsUnauthorised_ifNoTokenPermissionsAreProvided() throws Exception {
        HttpHeaders headers = new HttpHeaders();
        headers.add(EricConstants.ERIC_IDENTITY, USER_ID);
        headers.add(AUTHORISED_USER_HEADER, EMAIL);

        mockMvc
                .perform(post(DISSOLUTION_URI, COMPANY_NUMBER, TRANSACTION_ID).headers(headers))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void submitDraftDissolution_returnsUnauthorised_ifCompanyNumberTokenPermissionDoesNotMatchUri() throws Exception {
        HttpHeaders headers = new HttpHeaders();
        headers.add(EricConstants.ERIC_IDENTITY, USER_ID);
        headers.add(AUTHORISED_USER_HEADER, EMAIL);
        headers.add(EricConstants.ERIC_AUTHORISED_TOKEN_PERMISSIONS, String.format(
                "%s=%s %s=%s",
                Permission.Key.COMPANY_NUMBER, "1234",
                Permission.Key.COMPANY_TRANSACTIONS, Permission.Value.UPDATE
        ));

        mockMvc
                .perform(post(DISSOLUTION_URI, COMPANY_NUMBER, TRANSACTION_ID).headers(headers))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void submitDraftDissolution_returnsNotFound_ifCompanyNotFound() throws Exception {
        when(companyProfileService.getCompanyProfile(COMPANY_NUMBER, PASSTHROUGH_HEADER)).thenThrow(NotFoundException.class);

        mockMvc
                .perform(post(DISSOLUTION_URI, COMPANY_NUMBER, TRANSACTION_ID)
                        .headers(createHttpHeaders())
                        .requestAttr(TRANSACTION_KEY, transaction))
                .andExpect(status().isNotFound());

        verify(dissolutionService, never()).createDraftDissolution(any());
    }

    @Test
    void submitDraftDissolution_returnsNotFound_ifTransactionNotFound() throws Exception {
        when(transactionService.getTransaction(TRANSACTION_ID)).thenThrow(TransactionNotFoundException.class);

        mockMvc
                .perform(post(DISSOLUTION_URI, COMPANY_NUMBER, TRANSACTION_ID)
                        .headers(createHttpHeaders())
                        .requestAttr(TRANSACTION_KEY, transaction))
                .andExpect(status().isNotFound());

        verify(dissolutionService, never()).createDraftDissolution(any());
    }

    @Test
    void submitDraftDissolution_returnsConflict_ifDraftDissolutionAlreadyExistsForUserAndCompany() throws Exception {
        final CompanyProfile companyProfile = generateCompanyProfile();
        when(companyProfileService.getCompanyProfile(COMPANY_NUMBER, PASSTHROUGH_HEADER)).thenReturn(companyProfile);
        when(companyProfileService.isCompanyClosable(isA(CompanyProfile.class))).thenReturn(true);
        when(dissolutionService.createDraftDissolution(isA(CreateDraftDissolutionCommand.class)))
                .thenThrow(new ConflictException("draft dissolution already exists"));

        mockMvc
                .perform(post(DISSOLUTION_URI, COMPANY_NUMBER, TRANSACTION_ID)
                        .headers(createHttpHeaders())
                        .requestAttr(TRANSACTION_KEY, transaction))
                .andExpect(status().isConflict());
    }

    @Test
    void submitDraftDissolution_returnsConflict_ifTransactionIsNotOpen() throws Exception {
        transaction.setStatus(TransactionStatus.CLOSED);
        final CompanyProfile companyProfile = generateCompanyProfile();
        when(companyProfileService.getCompanyProfile(COMPANY_NUMBER, PASSTHROUGH_HEADER)).thenReturn(companyProfile);
        when(companyProfileService.isCompanyClosable(isA(CompanyProfile.class))).thenReturn(true);
        when(dissolutionService.createDraftDissolution(isA(CreateDraftDissolutionCommand.class)))
                .thenThrow(new InvalidTransactionStateException("transaction is not open"));

        mockMvc
                .perform(post(DISSOLUTION_URI, COMPANY_NUMBER, TRANSACTION_ID)
                        .headers(createHttpHeaders())
                        .requestAttr(TRANSACTION_KEY, transaction))
                .andExpect(status().isConflict());
    }

    @Test
    void submitDraftDissolution_returnsConflict_ifTransactionIsNotAssociatedWithTheCompany() throws Exception {
        transaction.setCompanyNumber("87654321");
        final CompanyProfile companyProfile = generateCompanyProfile();
        when(companyProfileService.getCompanyProfile(COMPANY_NUMBER, PASSTHROUGH_HEADER)).thenReturn(companyProfile);
        when(companyProfileService.isCompanyClosable(isA(CompanyProfile.class))).thenReturn(true);
        when(dissolutionService.createDraftDissolution(isA(CreateDraftDissolutionCommand.class)))
                .thenThrow(new InvalidTransactionStateException("transaction is not associated with the company"));

        mockMvc
                .perform(post(DISSOLUTION_URI, COMPANY_NUMBER, TRANSACTION_ID)
                        .headers(createHttpHeaders())
                        .requestAttr(TRANSACTION_KEY, transaction))
                .andExpect(status().isConflict());
    }

    @Test
    void submitDraftDissolution_returnsBadRequest_ifCompanyIsNotClosable() throws Exception {
        when(companyProfileService.getCompanyProfile(COMPANY_NUMBER, PASSTHROUGH_HEADER)).thenReturn(generateCompanyProfile());
        when(companyProfileService.isCompanyClosable(isA(CompanyProfile.class))).thenReturn(false);

        mockMvc
                .perform(post(DISSOLUTION_URI, COMPANY_NUMBER, TRANSACTION_ID)
                        .headers(createHttpHeaders())
                        .requestAttr(TRANSACTION_KEY, transaction))
                .andExpect(status().isBadRequest());

        verify(dissolutionService, never()).createDraftDissolution(any());
    }

    @Test
    void submitDraftDissolution_returnsInternalServerError_ifExceptionOccursWhenCreatingDraftDissolution() throws Exception {
        final CompanyProfile companyProfile = generateCompanyProfile();
        when(companyProfileService.getCompanyProfile(COMPANY_NUMBER, PASSTHROUGH_HEADER)).thenReturn(companyProfile);
        when(companyProfileService.isCompanyClosable(isA(CompanyProfile.class))).thenReturn(true);
        when(dissolutionService.createDraftDissolution(isA(CreateDraftDissolutionCommand.class)))
                .thenThrow(new RuntimeException("Some error occurred while creating draft dissolution"));

        mockMvc
                .perform(post(DISSOLUTION_URI, COMPANY_NUMBER, TRANSACTION_ID)
                        .headers(createHttpHeaders())
                        .requestAttr(TRANSACTION_KEY, transaction))
                .andExpect(status().isInternalServerError());
    }

    @Test
    void submitDraftDissolution_returnsCreated_andCreateResponse_ifDraftDissolutionIsCreatedSuccessfully() throws Exception {
        final DissolutionCreateDraftResponse response = new DissolutionCreateDraftResponse();
        response.setDissolutionId("dis-123");
        DissolutionLinks links = new DissolutionLinks();
        links.setSelf("/company/" + COMPANY_NUMBER + "/transactions/" + TRANSACTION_ID + "/dissolution");
        response.setLinks(links);
        final CompanyProfile companyProfile = generateCompanyProfile();

        when(companyProfileService.getCompanyProfile(COMPANY_NUMBER, PASSTHROUGH_HEADER)).thenReturn(companyProfile);
        when(companyProfileService.isCompanyClosable(isA(CompanyProfile.class))).thenReturn(true);
        when(dissolutionService.createDraftDissolution(isA(CreateDraftDissolutionCommand.class)))
                .thenReturn(response);

        mockMvc
                .perform(post(DISSOLUTION_URI, COMPANY_NUMBER, TRANSACTION_ID)
                        .headers(createHttpHeaders())
                        .requestAttr(TRANSACTION_KEY, transaction))
                .andExpect(status().isCreated())
                .andExpect(content().json(asJsonString(response)))
                .andExpect(jsonPath("$.dissolution_id").value("dis-123"))
                .andExpect(jsonPath("$.links.self").value("/company/" + COMPANY_NUMBER + "/transactions/" + TRANSACTION_ID + "/dissolution"));
    }

    @Nested
    @DisplayNameGeneration(DisplayNameGenerator.ReplaceUnderscores.class)
    class patchDirectorApproval {
        @Test
        void when_no_token_permissions_are_provided_then_return_unauthorised() throws Exception {
            final HttpHeaders headers = new HttpHeaders();
            headers.add(EricConstants.ERIC_IDENTITY, USER_ID);
            headers.add(AUTHORISED_USER_HEADER, EMAIL);

            mockMvc
                    .perform(
                            patch(DISSOLUTION_APPROVAL_URI, COMPANY_NUMBER, TRANSACTION_ID)
                                    .contentType(MediaType.APPLICATION_JSON_VALUE)
                                    .headers(headers)
                                    .content(asJsonString(generateDissolutionPatchRequest()))
                    )
                    .andExpect(status().isUnauthorized());
        }

        @Test
        void when_company_number_token_permission_does_not_match_uri_then_return_unauthorised() throws Exception {
            final HttpHeaders headers = new HttpHeaders();
            headers.add(EricConstants.ERIC_IDENTITY, USER_ID);
            headers.add(AUTHORISED_USER_HEADER, EMAIL);
            headers.add(EricConstants.ERIC_AUTHORISED_TOKEN_PERMISSIONS, String.format(
                    "%s=%s %s=%s",
                    Permission.Key.COMPANY_NUMBER, "1234",
                    Permission.Key.COMPANY_TRANSACTIONS, Permission.Value.UPDATE
            ));

            mockMvc
                    .perform(
                            patch(DISSOLUTION_APPROVAL_URI, COMPANY_NUMBER, TRANSACTION_ID)
                                    .contentType(MediaType.APPLICATION_JSON_VALUE)
                                    .headers(headers)
                                    .content(asJsonString(generateDissolutionPatchRequest()))
                    )
                    .andExpect(status().isUnauthorized());
        }

        @Test
        void when_no_officer_id_provided_then_return_unprocessable_entity() throws Exception {
            final DissolutionPatchRequest body = generateDissolutionPatchRequest();
            body.setOfficerId(null);

            assertPatchBodyValidation(body, "{'officerId':'must not be blank'}");
        }

        @Test
        void when_has_approved_is_not_true_then_return_unprocessable_entity() throws Exception {
            final DissolutionPatchRequest body = generateDissolutionPatchRequest();
            body.setHasApproved(false);

            assertPatchBodyValidation(body, "{'hasApproved':'must be true'}");
        }

        @Test
        void when_ip_is_blank_then_return_unprocessable_entity() throws Exception {
            final DissolutionPatchRequest body = generateDissolutionPatchRequest();
            body.setIpAddress(null);

            assertPatchBodyValidation(body, "{'ipAddress':'must not be blank'}");
        }

        @Test
        void when_dissolution_does_not_exist_then_return_not_found() throws Exception {
            final DissolutionPatchRequest body = generateDissolutionPatchRequest();
            final var command = new DissolutionDirectorApprovalCommand(USER_ID, body.getOfficerId(), body.getIpAddress(), body.getHasApproved());

            doThrow(new DissolutionNotFoundException("Dissolution not found"))
                    .when(dissolutionService).addDirectorApproval(COMPANY_NUMBER, transaction, command);

            mockMvc
                    .perform(
                            patch(DISSOLUTION_APPROVAL_URI, COMPANY_NUMBER, TRANSACTION_ID)
                                    .contentType(MediaType.APPLICATION_JSON_VALUE)
                                    .headers(createHttpHeaders())
                                    .requestAttr(TRANSACTION_KEY, transaction)
                                    .content(asJsonString(body))
                    )
                    .andExpect(status().isNotFound());
        }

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
        void when_dissolution_director_is_not_a_signatory_then_return_bad_request() throws Exception {
            final DissolutionPatchRequest body = generateDissolutionPatchRequest();
            final var command = new DissolutionDirectorApprovalCommand(USER_ID, body.getOfficerId(), body.getIpAddress(), body.getHasApproved());

            doThrow(new DissolutionDirectorApprovalException("Director not found"))
                    .when(dissolutionService).addDirectorApproval(COMPANY_NUMBER, transaction, command);

            mockMvc
                    .perform(
                            patch(DISSOLUTION_APPROVAL_URI, COMPANY_NUMBER, TRANSACTION_ID)
                                    .contentType(MediaType.APPLICATION_JSON_VALUE)
                                    .headers(createHttpHeaders())
                                    .requestAttr(TRANSACTION_KEY, transaction)
                                    .content(asJsonString(body))
                    )
                    .andExpect(status().isBadRequest());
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

        @Test
        void when_dissolution_approval_is_patched_successfully_then_return_no_content() throws Exception {
            final DissolutionPatchRequest body = generateDissolutionPatchRequest();
            body.setIpAddress(IP_ADDRESS);
            body.setOfficerId(OFFICER_ID);
            final var command = new DissolutionDirectorApprovalCommand(USER_ID, body.getOfficerId(), body.getIpAddress(), body.getHasApproved());

            mockMvc
                    .perform(
                            patch(DISSOLUTION_APPROVAL_URI, COMPANY_NUMBER, TRANSACTION_ID)
                                    .contentType(MediaType.APPLICATION_JSON_VALUE)
                                    .headers(createHttpHeaders())
                                    .requestAttr(TRANSACTION_KEY, transaction)
                                    .content(asJsonString(body)))
                    .andExpect(status().isNoContent());

            verify(dissolutionService, times(1)).addDirectorApproval(COMPANY_NUMBER, transaction, command);
        }
    }

    @Nested
    class initiateDissolution {

        @Test
        void when_dissolution_is_initiated_successfully_then_204_response() throws Exception {
            mockMvc
                    .perform(post(DISSOLUTION_INITIATION_URI, COMPANY_NUMBER, TRANSACTION_ID)
                            .headers(createHttpHeaders())
                            .contentType(APPLICATION_JSON)
                            .content(asJsonString(aDissolutionInitiationRequest().withDirectorRequest(aDirectorRequest()).build()))
                            .requestAttr(TRANSACTION_KEY, transaction))
                    .andExpect(status().isNoContent());

            verify(dissolutionService).initiateDissolution(any());
        }

        @Test
        void when_DRAFT_dissolution_for_user_and_company_does_not_exist_then_404_response() throws Exception {
            doThrow(DissolutionNotFoundException.class)
                    .when(dissolutionService).initiateDissolution(any());

            mockMvc
                    .perform(post(DISSOLUTION_INITIATION_URI, COMPANY_NUMBER, TRANSACTION_ID)
                            .headers(createHttpHeaders())
                            .contentType(APPLICATION_JSON)
                            .content(asJsonString(aDissolutionInitiationRequest().withDirectorRequest(aDirectorRequest()).build()))
                            .requestAttr(TRANSACTION_KEY, transaction))
                    .andExpect(status().isNotFound());
        }

        @Test
        void when_specified_signatory_directors_are_invalid_then_400_response() throws Exception {
            doThrow(new DissolutionInvalidSignatoriesException("Invalid signatories"))
                    .when(dissolutionService).initiateDissolution(any());

            mockMvc
                    .perform(post(DISSOLUTION_INITIATION_URI, COMPANY_NUMBER, TRANSACTION_ID)
                            .headers(createHttpHeaders())
                            .contentType(APPLICATION_JSON)
                            .content(asJsonString(aDissolutionInitiationRequest().withDirectorRequest(aDirectorRequest()).build()))
                            .requestAttr(TRANSACTION_KEY, transaction))
                    .andExpect(status().isBadRequest());
        }

        @ParameterizedTest(name = "{index} => {0}")
        @MethodSource("uk.gov.companieshouse.controller.TransactionsDissolutionControllerTest#invalidDirectorsRequests")
        void when_directors_is_missing_or_contains_invalid_entries_then_422_response(String description, DissolutionInitiationRequest request) throws Exception {
            mockMvc
                    .perform(post(DISSOLUTION_INITIATION_URI, COMPANY_NUMBER, TRANSACTION_ID)
                            .headers(createHttpHeaders())
                            .contentType(APPLICATION_JSON)
                            .content(asJsonString(request))
                            .requestAttr(TRANSACTION_KEY, transaction))
                    .andExpect(status().isUnprocessableContent());

            verify(dissolutionService, never()).initiateDissolution(any());
        }

        @Test
        void when_transaction_is_not_open_then_409_response() throws Exception {
            doThrow(new InvalidTransactionStateException("Transaction is already closed or closed pending payment"))
                    .when(dissolutionService).initiateDissolution(any());

            mockMvc
                    .perform(post(DISSOLUTION_INITIATION_URI, COMPANY_NUMBER, TRANSACTION_ID)
                            .headers(createHttpHeaders())
                            .contentType(APPLICATION_JSON)
                            .content(asJsonString(aDissolutionInitiationRequest().withDirectorRequest(aDirectorRequest()).build()))
                            .requestAttr(TRANSACTION_KEY, transaction))
                    .andExpect(status().isConflict());
        }

        @Test
        void when_transaction_is_not_associated_with_the_company_then_409_response() throws Exception {
            doThrow(new InvalidTransactionStateException("Transaction does not belong to company " + COMPANY_NUMBER))
                    .when(dissolutionService).initiateDissolution(any());

            mockMvc
                    .perform(post(DISSOLUTION_INITIATION_URI, COMPANY_NUMBER, TRANSACTION_ID)
                            .headers(createHttpHeaders())
                            .contentType(APPLICATION_JSON)
                            .content(asJsonString(aDissolutionInitiationRequest().withDirectorRequest(aDirectorRequest()).build()))
                            .requestAttr(TRANSACTION_KEY, transaction))
                    .andExpect(status().isConflict());
        }
    }

    @Nested
    class resendSignatoryNotification {

        @Test
        void when_no_token_permissions_are_provided_then_return_unauthorised() throws Exception {
            final HttpHeaders headers = new HttpHeaders();
            headers.add(EricConstants.ERIC_IDENTITY, USER_ID);
            headers.add(AUTHORISED_USER_HEADER, EMAIL);

            mockMvc
                    .perform(post(DISSOLUTION_SIGNATORY_NOTIFICATION_URI, COMPANY_NUMBER, TRANSACTION_ID, OFFICER_ID)
                            .headers(headers))
                    .andExpect(status().isUnauthorized());
        }

        @Test
        void when_company_number_token_permission_does_not_match_uri_then_return_unauthorised() throws Exception {
            final HttpHeaders headers = new HttpHeaders();
            headers.add(EricConstants.ERIC_IDENTITY, USER_ID);
            headers.add(AUTHORISED_USER_HEADER, EMAIL);
            headers.add(EricConstants.ERIC_AUTHORISED_TOKEN_PERMISSIONS, String.format(
                    "%s=%s %s=%s",
                    Permission.Key.COMPANY_NUMBER, "1234",
                    Permission.Key.COMPANY_TRANSACTIONS, Permission.Value.UPDATE
            ));

            mockMvc
                    .perform(post(DISSOLUTION_SIGNATORY_NOTIFICATION_URI, COMPANY_NUMBER, TRANSACTION_ID, OFFICER_ID)
                            .headers(headers))
                    .andExpect(status().isUnauthorized());
        }

        @Test
        void when_email_notification_sent_successfully_then_200_response() throws Exception {
            mockMvc
                    .perform(post(DISSOLUTION_SIGNATORY_NOTIFICATION_URI, COMPANY_NUMBER, TRANSACTION_ID, OFFICER_ID)
                            .headers(createHttpHeaders())
                            .requestAttr(TRANSACTION_KEY, transaction))
                    .andExpect(status().isOk());

            verify(dissolutionService).resendSignatoryNotification(
                    new ResendSignatoryNotificationCommand(transaction, COMPANY_NUMBER, USER_ID, OFFICER_ID));
        }

        @Test
        void when_requestor_is_not_the_applicant_then_400_response() throws Exception {
            doThrow(new NotDissolutionApplicantException("Only the applicant can resend a signatory notification"))
                    .when(dissolutionService).resendSignatoryNotification(any());

            mockMvc
                    .perform(post(DISSOLUTION_SIGNATORY_NOTIFICATION_URI, COMPANY_NUMBER, TRANSACTION_ID, OFFICER_ID)
                            .headers(createHttpHeaders())
                            .requestAttr(TRANSACTION_KEY, transaction))
                    .andExpect(status().isBadRequest());
        }

        @Test
        void when_no_PENDING_dissolution_for_provided_company_number_then_404_response() throws Exception {
            doThrow(DissolutionNotFoundException.class)
                    .when(dissolutionService).resendSignatoryNotification(any());

            mockMvc
                    .perform(post(DISSOLUTION_SIGNATORY_NOTIFICATION_URI, COMPANY_NUMBER, TRANSACTION_ID, OFFICER_ID)
                            .headers(createHttpHeaders())
                            .requestAttr(TRANSACTION_KEY, transaction))
                    .andExpect(status().isNotFound());
        }

        @Test
        void when_transaction_company_number_is_different_to_dissolution_companyNumber_then_409_response() throws Exception {
            doThrow(new InvalidTransactionStateException("Transaction does not belong to company " + COMPANY_NUMBER))
                    .when(dissolutionService).resendSignatoryNotification(any());

            mockMvc
                    .perform(post(DISSOLUTION_SIGNATORY_NOTIFICATION_URI, COMPANY_NUMBER, TRANSACTION_ID, OFFICER_ID)
                            .headers(createHttpHeaders())
                            .requestAttr(TRANSACTION_KEY, transaction))
                    .andExpect(status().isConflict());
        }

        @Test
        void when_transaction_is_not_OPEN_then_409_response() throws Exception {
            doThrow(new InvalidTransactionStateException(String.format(
                    "Transaction status %s does not match expected status %s",
                    TransactionStatus.CLOSED, TransactionStatus.OPEN)))
                    .when(dissolutionService).resendSignatoryNotification(any());

            mockMvc
                    .perform(post(DISSOLUTION_SIGNATORY_NOTIFICATION_URI, COMPANY_NUMBER, TRANSACTION_ID, OFFICER_ID)
                            .headers(createHttpHeaders())
                            .requestAttr(TRANSACTION_KEY, transaction))
                    .andExpect(status().isConflict());
        }

        @Test
        void when_signatory_id_does_not_relate_to_a_signatory_then_400_response() throws Exception {
            doThrow(new DissolutionSignatoryNotFoundException("No signatory found for signatory id " + OFFICER_ID))
                    .when(dissolutionService).resendSignatoryNotification(any());

            mockMvc
                    .perform(post(DISSOLUTION_SIGNATORY_NOTIFICATION_URI, COMPANY_NUMBER, TRANSACTION_ID, OFFICER_ID)
                            .headers(createHttpHeaders())
                            .requestAttr(TRANSACTION_KEY, transaction))
                    .andExpect(status().isBadRequest());
        }
    }

    @Nested
    @DisplayNameGeneration(DisplayNameGenerator.ReplaceUnderscores.class)
    class updateSignatoryDetails {
        @Test
        void when_no_token_permissions_are_provided_then_return_unauthorised() throws Exception {
            final HttpHeaders headers = new HttpHeaders();
            headers.add(EricConstants.ERIC_IDENTITY, USER_ID);
            headers.add(AUTHORISED_USER_HEADER, EMAIL);

            mockMvc
                    .perform(
                            patch(DISSOLUTION_SIGNATORY_DETAILS_URI, COMPANY_NUMBER, TRANSACTION_ID, OFFICER_ID)
                                    .contentType(MediaType.APPLICATION_JSON_VALUE)
                                    .headers(headers)
                                    .content(asJsonString(generateDissolutionPatchRequest()))
                    )
                    .andExpect(status().isUnauthorized());
        }

        @Test
        void when_company_number_token_permission_does_not_match_uri_then_return_unauthorised() throws Exception {
            final HttpHeaders headers = new HttpHeaders();
            headers.add(EricConstants.ERIC_IDENTITY, USER_ID);
            headers.add(AUTHORISED_USER_HEADER, EMAIL);
            headers.add(EricConstants.ERIC_AUTHORISED_TOKEN_PERMISSIONS, String.format(
                    "%s=%s %s=%s",
                    Permission.Key.COMPANY_NUMBER, "1234",
                    Permission.Key.COMPANY_TRANSACTIONS, Permission.Value.UPDATE
            ));

            mockMvc
                    .perform(patch(DISSOLUTION_SIGNATORY_DETAILS_URI, COMPANY_NUMBER, TRANSACTION_ID, OFFICER_ID)
                            .contentType(MediaType.APPLICATION_JSON_VALUE)
                            .headers(headers)
                            .content(asJsonString(aDissolutionDirectorPatchRequest().build())))
                    .andExpect(status().isUnauthorized());
        }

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
        void when_invalid_email_provided_then_return_unprocessable_entity() throws Exception {
            final DissolutionDirectorPatchRequest body = aDissolutionDirectorPatchRequest().withEmail("wrongemail").build();

            mockMvc
                    .perform(patch(DISSOLUTION_SIGNATORY_DETAILS_URI, COMPANY_NUMBER, TRANSACTION_ID, OFFICER_ID)
                            .contentType(MediaType.APPLICATION_JSON_VALUE)
                            .headers(createHttpHeaders())
                            .requestAttr(TRANSACTION_KEY, transaction)
                            .content(asJsonString(body)))
                    .andExpect(status().is(HttpStatus.UNPROCESSABLE_CONTENT.value()))
                    .andExpect(content().json("{'email':'must be a well-formed email address'}"));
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

        @Test
        void when_transaction_is_not_open_then_return_conflict() throws Exception {
            final DissolutionDirectorPatchRequest body = aDissolutionDirectorPatchRequest().build();
            final var command = new UpdateSignatoryDetailsCommand(transaction, COMPANY_NUMBER, USER_ID, OFFICER_ID, body.getEmail(), body.getOnBehalfName());

            doThrow(new InvalidTransactionStateException("Transaction is already closed or closed pending payment"))
                    .when(dissolutionService).findAndUpdateSignatory(command);

            mockMvc
                    .perform(patch(DISSOLUTION_SIGNATORY_DETAILS_URI, COMPANY_NUMBER, TRANSACTION_ID, OFFICER_ID)
                            .headers(createHttpHeaders())
                            .contentType(APPLICATION_JSON)
                            .content(asJsonString(body))
                            .requestAttr(TRANSACTION_KEY, transaction))
                    .andExpect(status().isConflict());
        }

        @Test
        void when_transaction_is_not_associated_with_the_company_then_return_conflict() throws Exception {
            final DissolutionDirectorPatchRequest body = aDissolutionDirectorPatchRequest().build();
            final var command = new UpdateSignatoryDetailsCommand(transaction, COMPANY_NUMBER, USER_ID, OFFICER_ID, body.getEmail(), body.getOnBehalfName());

            doThrow(new InvalidTransactionStateException("Transaction does not belong to company " + COMPANY_NUMBER))
                    .when(dissolutionService).findAndUpdateSignatory(command);

            mockMvc
                    .perform(patch(DISSOLUTION_SIGNATORY_DETAILS_URI, COMPANY_NUMBER, TRANSACTION_ID, OFFICER_ID)
                            .headers(createHttpHeaders())
                            .contentType(APPLICATION_JSON)
                            .content(asJsonString(body))
                            .requestAttr(TRANSACTION_KEY, transaction))
                    .andExpect(status().isConflict());
        }

        @Test
        void when_transaction_is_not_linked_to_dissolution_then_return_bad_request() throws Exception {
            final DissolutionDirectorPatchRequest body = aDissolutionDirectorPatchRequest().build();
            final var command = new UpdateSignatoryDetailsCommand(transaction, COMPANY_NUMBER, USER_ID, OFFICER_ID, body.getEmail(), body.getOnBehalfName());

            doThrow(new DissolutionNotLinkedToTransactionException("Transaction is not linked to dissolution"))
                    .when(dissolutionService).findAndUpdateSignatory(command);

            mockMvc
                    .perform(patch(DISSOLUTION_SIGNATORY_DETAILS_URI, COMPANY_NUMBER, TRANSACTION_ID, OFFICER_ID)
                            .headers(createHttpHeaders())
                            .contentType(APPLICATION_JSON)
                            .content(asJsonString(body))
                            .requestAttr(TRANSACTION_KEY, transaction))
                    .andExpect(status().isBadRequest());
        }

        @Test
        void when_officer_is_not_a_signatory_then_return_bad_request() throws Exception {
            final DissolutionDirectorPatchRequest body = aDissolutionDirectorPatchRequest().build();
            final var command = new UpdateSignatoryDetailsCommand(transaction, COMPANY_NUMBER, USER_ID, OFFICER_ID, body.getEmail(), body.getOnBehalfName());

            doThrow(new DissolutionUpdateSignatoryException("Signatory not found"))
                    .when(dissolutionService).findAndUpdateSignatory(command);

            mockMvc
                    .perform(patch(DISSOLUTION_SIGNATORY_DETAILS_URI, COMPANY_NUMBER, TRANSACTION_ID, OFFICER_ID)
                            .contentType(MediaType.APPLICATION_JSON_VALUE)
                            .headers(createHttpHeaders())
                            .requestAttr(TRANSACTION_KEY, transaction)
                            .content(asJsonString(body)))
                    .andExpect(status().isBadRequest());
        }

        @Test
        void when_officer_is_not_pending_approval_then_return_bad_request() throws Exception {
            final DissolutionDirectorPatchRequest body = aDissolutionDirectorPatchRequest().build();
            final var command = new UpdateSignatoryDetailsCommand(transaction, COMPANY_NUMBER, USER_ID, OFFICER_ID, body.getEmail(), body.getOnBehalfName());

            doThrow(new DissolutionUpdateSignatoryException("Signatory not pending approval"))
                    .when(dissolutionService).findAndUpdateSignatory(command);

            mockMvc
                    .perform(patch(DISSOLUTION_SIGNATORY_DETAILS_URI, COMPANY_NUMBER, TRANSACTION_ID, OFFICER_ID)
                            .contentType(MediaType.APPLICATION_JSON_VALUE)
                            .headers(createHttpHeaders())
                            .requestAttr(TRANSACTION_KEY, transaction)
                            .content(asJsonString(body)))
                    .andExpect(status().isBadRequest());
        }

        @Test
        void when_non_applicant_attempts_to_update_signatory_details_then_return_bad_request() throws Exception {
            final HttpHeaders headers = createHttpHeaders();
            headers.set(EricConstants.ERIC_IDENTITY, OFFICER_ID);

            final DissolutionDirectorPatchRequest body = aDissolutionDirectorPatchRequest().build();
            final var command = new UpdateSignatoryDetailsCommand(transaction, COMPANY_NUMBER, OFFICER_ID, OFFICER_ID, body.getEmail(), body.getOnBehalfName());

            doThrow(new NotDissolutionApplicantException("only the applicant can update the details of a signatory"))
                    .when(dissolutionService).findAndUpdateSignatory(command);

            mockMvc
                    .perform(patch(DISSOLUTION_SIGNATORY_DETAILS_URI, COMPANY_NUMBER, TRANSACTION_ID, OFFICER_ID)
                            .contentType(MediaType.APPLICATION_JSON_VALUE)
                            .headers(headers)
                            .requestAttr(TRANSACTION_KEY, transaction)
                            .content(asJsonString(body)))
                    .andExpect(status().isBadRequest());
        }

        @Test
        void when_signatory_is_changed_successfully_then_return_ok() throws Exception {
            final DissolutionDirectorPatchRequest body = aDissolutionDirectorPatchRequest().build();
            final var command = new UpdateSignatoryDetailsCommand(transaction, COMPANY_NUMBER, USER_ID, OFFICER_ID, body.getEmail(), body.getOnBehalfName());

            mockMvc
                    .perform(patch(DISSOLUTION_SIGNATORY_DETAILS_URI, COMPANY_NUMBER, TRANSACTION_ID, OFFICER_ID)
                            .contentType(MediaType.APPLICATION_JSON_VALUE)
                            .headers(createHttpHeaders())
                            .requestAttr(TRANSACTION_KEY, transaction)
                            .content(asJsonString(body)))
                    .andExpect(status().isOk());

            verify(dissolutionService, times(1)).findAndUpdateSignatory(command);
        }
    }

    @Nested
    @DisplayNameGeneration(DisplayNameGenerator.ReplaceUnderscores.class)
    class patchTransactionWhenPayByAccount {
        private PayByAccountRequest patchRequest;
        private PayByAccountCommand command;

        @BeforeEach
        void setUp() {
            patchRequest = PaymentFixtures.generatePayByAccountRequest();
            command = new PayByAccountCommand(transaction, COMPANY_NUMBER, patchRequest.getAccountNumber(), patchRequest.getPaidAt());
        }

        @Test
        void when_no_token_permissions_are_provided_then_patch_transaction_payment_throws_unauthorised() throws Exception {
            HttpHeaders headers = new HttpHeaders();
            headers.add(EricConstants.ERIC_IDENTITY, USER_ID);
            headers.add(AUTHORISED_USER_HEADER, EMAIL);

            mockMvc
                    .perform(patch(DISSOLUTION_PAYMENT_URI, COMPANY_NUMBER, TRANSACTION_ID).headers(headers))
                    .andExpect(status().isUnauthorized());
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

        @Test
        void when_a_dissolution_has_associated_transaction_then_patch_transaction_payment_removes_costs_from_the_transaction() throws Exception {
            mockMvc
                    .perform(patch(DISSOLUTION_PAYMENT_URI, COMPANY_NUMBER, TRANSACTION_ID)
                        .contentType(MediaType.APPLICATION_JSON_VALUE)
                        .headers(createHttpHeaders())
                        .requestAttr(TRANSACTION_KEY, transaction)
                        .content(asJsonString(patchRequest)))
                    .andExpect(status().isNoContent());

            verify(dissolutionService, times(1)).handlePayByAccount(command);
        }

        @Test
        void when_the_transaction_is_already_closed_then_patch_transaction_payment_returns_conflict() throws Exception {
            doThrow(new InvalidTransactionStateException("Transaction status CLOSED does not match expected status OPEN, CLOSED_PENDING_PAYMENT"))
                    .when(dissolutionService).handlePayByAccount(any());

            mockMvc
                    .perform(patch(DISSOLUTION_PAYMENT_URI, COMPANY_NUMBER, TRANSACTION_ID)
                            .contentType(MediaType.APPLICATION_JSON_VALUE)
                            .headers(createHttpHeaders())
                            .requestAttr(TRANSACTION_KEY, transaction)
                            .content(asJsonString(patchRequest)))
                    .andExpect(status().isConflict());

            verify(dissolutionService, times(1)).handlePayByAccount(command);
        }

        @Test
        void when_no_dissolution_is_found_for_the_transaction_then_patch_transaction_payment_returns_not_found() throws Exception {
            doThrow(new DissolutionNotFoundException("Dissolution not found"))
                    .when(dissolutionService).handlePayByAccount(any());
            mockMvc
                    .perform(patch(DISSOLUTION_PAYMENT_URI, COMPANY_NUMBER, TRANSACTION_ID)
                            .contentType(MediaType.APPLICATION_JSON_VALUE)
                            .headers(createHttpHeaders())
                            .requestAttr(TRANSACTION_KEY, transaction)
                            .content(asJsonString(patchRequest)))
                    .andExpect(status().isNotFound());

            verify(dissolutionService, times(1)).handlePayByAccount(command);
        }

        @Test
        void when_a_dissolution_does_not_have_associated_transaction_then_patch_transaction_payment_throws_BadRequestException() throws Exception {
            doThrow(new DissolutionNotLinkedToTransactionException("Dissolution is not linked to transaction"))
                    .when(dissolutionService).handlePayByAccount(any());

            mockMvc
                    .perform(patch(DISSOLUTION_PAYMENT_URI, COMPANY_NUMBER, TRANSACTION_ID)
                            .contentType(MediaType.APPLICATION_JSON_VALUE)
                            .headers(createHttpHeaders())
                            .requestAttr(TRANSACTION_KEY, transaction)
                            .content(asJsonString(patchRequest)))
                    .andExpect(status().isBadRequest());

            verify(dissolutionService, times(1)).handlePayByAccount(command);
        }

        @Test
        void when_an_unexpected_exception_is_thrown_then_patch_transaction_payment_returns_internal_server_error() throws Exception {
            doThrow(new ServiceException("Unknown server error"))
                    .when(dissolutionService).handlePayByAccount(any());
            mockMvc
                    .perform(patch(DISSOLUTION_PAYMENT_URI, COMPANY_NUMBER, TRANSACTION_ID)
                            .contentType(MediaType.APPLICATION_JSON_VALUE)
                            .headers(createHttpHeaders())
                            .requestAttr(TRANSACTION_KEY, transaction)
                            .content(asJsonString(patchRequest)))
                    .andExpect(status().isInternalServerError());

            verify(dissolutionService, times(1)).handlePayByAccount(command);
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

    private void assertPatchBodyValidation(DissolutionPatchRequest body, String expectedErrorJson) throws Exception {
        mockMvc
                .perform(
                        patch(DISSOLUTION_APPROVAL_URI, COMPANY_NUMBER, TRANSACTION_ID)
                                .contentType(MediaType.APPLICATION_JSON_VALUE)
                                .headers(createHttpHeaders())
                                .requestAttr(TRANSACTION_KEY, transaction)
                                .content(asJsonString(body))
                )
                .andExpect(status().is(HttpStatus.UNPROCESSABLE_CONTENT.value()))
                .andExpect(content().json(expectedErrorJson));
    }

    private <T> String asJsonString(T body) {
        try {
            return mapper.writeValueAsString(body);
        } catch (final Exception e) {
            throw new RuntimeException(e);
        }
    }

    @Nested
    @DisplayNameGeneration(DisplayNameGenerator.ReplaceUnderscores.class)
    class deleteDissolutionApplication {
        private DeleteDissolutionAccountCommand command;

        @BeforeEach
        void setUp() {
            command = new DeleteDissolutionAccountCommand(TRANSACTION_ID, COMPANY_NUMBER);
        }

        @Test
        void when_no_token_permissions_are_provided_then_return_unauthorised() throws Exception {
            final HttpHeaders headers = new HttpHeaders();
            headers.add(EricConstants.ERIC_IDENTITY, USER_ID);
            headers.add(AUTHORISED_USER_HEADER, EMAIL);

            mockMvc
                    .perform(
                            delete(DISSOLUTION_URI, COMPANY_NUMBER, TRANSACTION_ID)
                                    .contentType(MediaType.APPLICATION_JSON_VALUE)
                                    .headers(headers)
                    )
                    .andExpect(status().isUnauthorized());
        }


        @Test
        void when_a_transactionId_and_company_number_has_an_associated_dissolution_then_a_dissolution_account_is_deleted() throws Exception {
            mockMvc
                    .perform(delete(DISSOLUTION_URI, COMPANY_NUMBER, TRANSACTION_ID)
                            .headers(createHttpHeaders())
                    )
                    .andExpect(status().isNoContent());

            verify(dissolutionService, times(1)).deleteDissolutionAccount(command);
        }

        @Test
        void when_a_transactionId_and_company_number_does_not_have_an_associated_dissolution_then_throw_DissolutionNotFoundException() throws Exception {
            doThrow(new DissolutionNotFoundException("Dissolution is not found for company number " + COMPANY_NUMBER))
                    .when(dissolutionService).deleteDissolutionAccount(command);

            mockMvc
                    .perform(delete(DISSOLUTION_URI, COMPANY_NUMBER, TRANSACTION_ID)
                            .headers(createHttpHeaders())
                    )
                    .andExpect(status().isNotFound());

            verify(dissolutionService, times(1)).deleteDissolutionAccount(command);
        }

        @Test
        void when_a_transactionId_does_not_have_an_associated_dissolution_then_throw_DissolutionNotLinkedToTransactionException() throws Exception {
            doThrow(new DissolutionNotLinkedToTransactionException(
                    String.format("Transaction %s is not linked to the dissolution for company number %s",
                            TRANSACTION_ID, COMPANY_NUMBER)))
                    .when(dissolutionService).deleteDissolutionAccount(command);

            mockMvc
                    .perform(delete(DISSOLUTION_URI, COMPANY_NUMBER, TRANSACTION_ID)
                            .contentType(MediaType.APPLICATION_JSON_VALUE)
                            .headers(createHttpHeaders())
                    )
                    .andExpect(status().isBadRequest());

            verify(dissolutionService, times(1)).deleteDissolutionAccount(command);
        }

        @Test
        void when_the_transaction_is_already_closed_then_delete_dissolution_account_returns_conflict() throws Exception {
            doThrow(new InvalidTransactionStateException("Transaction status CLOSED does not match expected status OPEN, CLOSED_PENDING_PAYMENT"))
                    .when(dissolutionService).deleteDissolutionAccount(any());

            mockMvc
                    .perform(delete(DISSOLUTION_URI, COMPANY_NUMBER, TRANSACTION_ID)
                            .headers(createHttpHeaders()))
                    .andExpect(status().isConflict());

            verify(dissolutionService, times(1)).deleteDissolutionAccount(command);
        }

        @Test
        void when_dissolution_status_is_not_pending_then_delete_dissolution_account_throws_ConflictException() throws Exception {
            doThrow(new ConflictException("Dissolution for company " + command.companyNumber() + " is not in PENDING status"))
                    .when(dissolutionService).deleteDissolutionAccount(any());
            mockMvc
                    .perform(delete(DISSOLUTION_URI, COMPANY_NUMBER, TRANSACTION_ID)
                            .headers(createHttpHeaders()))
                    .andExpect(status().isConflict());

                    verify(dissolutionService, times(1)).deleteDissolutionAccount(command);
        }

        @Test
        void when_an_unexpected_exception_is_thrown_then_delete_dissolution_account_returns_internal_server_error() throws Exception {
            doThrow(new ServiceException("Unknown server error"))
                    .when(dissolutionService).deleteDissolutionAccount(any());
            mockMvc
                    .perform(delete(DISSOLUTION_URI, COMPANY_NUMBER, TRANSACTION_ID)
                            .headers(createHttpHeaders()))
                    .andExpect(status().isInternalServerError());

            verify(dissolutionService, times(1)).deleteDissolutionAccount(command);
        }
    }
}
