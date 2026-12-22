package uk.gov.companieshouse.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import uk.gov.companieshouse.api.model.transaction.Transaction;
import uk.gov.companieshouse.exception.BadRequestException;
import uk.gov.companieshouse.interceptor.SkipTransactionLookup;
import uk.gov.companieshouse.logging.Logger;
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
import uk.gov.companieshouse.model.dto.dissolution.DissolutionPatchRequest;
import uk.gov.companieshouse.model.dto.dissolution.PayByAccountRequest;
import uk.gov.companieshouse.sdk.manager.ApiSdkManager;
import uk.gov.companieshouse.service.CompanyProfileService;
import uk.gov.companieshouse.service.dissolution.DissolutionService;

import static uk.gov.companieshouse.model.Constants.*;
import static uk.gov.companieshouse.model.LogAction.DISSOLUTION_DRAFT_REQUESTED;
import static uk.gov.companieshouse.model.LogAction.DISSOLUTION_INITIATION_REQUESTED;
import static uk.gov.companieshouse.util.EricHelper.getEmail;
import static uk.gov.companieshouse.util.LogContext.forAction;

@SuppressWarnings("UastIncorrectHttpHeaderInspection")
@RestController
@Tag(name = "Dissolution (Transaction Model)", description = "Endpoints for managing dissolution requests via the transaction model")
@RequestMapping("/company/{company-number}/transactions/{transaction_id}/dissolution")
public class TransactionsDissolutionController {

    private final DissolutionService dissolutionService;
    private final CompanyProfileService companyProfileService;
    private final DissolutionInitiationMapper dissolutionInitiationMapper;
    private final Logger logger;

    public TransactionsDissolutionController(
            DissolutionService dissolutionService,
            CompanyProfileService companyProfileService,
            DissolutionInitiationMapper dissolutionInitiationMapper,
            Logger logger) {
        this.dissolutionService = dissolutionService;
        this.companyProfileService = companyProfileService;
        this.dissolutionInitiationMapper = dissolutionInitiationMapper;
        this.logger = logger;
    }

    @Operation(summary = "Create Draft Dissolution Request")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "201", description = "Draft Dissolution created"),
            @ApiResponse(responseCode = "400", description = "Company Cannot Be Closed"),
            @ApiResponse(responseCode = "404", description = "Company not found"),
            @ApiResponse(responseCode = "409", description = "Transaction is not open, is not associated with the company or draft Dissolution already exists", content = @Content)
    })
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public DissolutionCreateDraftResponse submitDraftDissolution(
            @RequestHeader("ERIC-identity") String userId,
            @RequestHeader("ERIC-Authorised-User") String authorisedUser,
            @RequestHeader(value = HEADER_ERIC_REQUEST_ID, required = false) String requestId,
            @PathVariable(COMPANY_NUMBER_KEY) final String companyNumber,
            @RequestAttribute(TRANSACTION_KEY) Transaction transaction,
            HttpServletRequest request) {

        logger.infoContext(requestId, "Draft dissolution requested",
                forAction(DISSOLUTION_DRAFT_REQUESTED, companyNumber, transaction.getId()));

        final CompanyProfile company = companyProfileService.getCompanyProfile(companyNumber, request.getHeader(ApiSdkManager.getEricPassthroughTokenHeader()));

        if (!companyProfileService.isCompanyClosable(company)) {
            throw new BadRequestException("Company must be of a closable type, have an active status and must not be an overseas company");
        }

        final var command = new CreateDraftDissolutionCommand(
                transaction,
                company,
                userId,
                request.getRemoteAddr(),
                getEmail(authorisedUser)
        );

        return dissolutionService.createDraftDissolution(command);
    }

    @Operation(summary = "Patch Dissolution Application Approval")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "204", description = "Dissolution Application successfully endorsed", content = @Content),
            @ApiResponse(responseCode = "400", description = "Dissolution Request director is not a signatory, has already approved or transaction is not linked to the dissolution"),
            @ApiResponse(responseCode = "404", description = "Dissolution Application or Company not found"),
            @ApiResponse(responseCode = "409", description = "Transaction is not open, is not associated with the company or active dissolution exists for the company", content = @Content)
    })
    @PatchMapping("/approve")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void patchDissolutionApproval(
            @RequestHeader("ERIC-identity") String userId,
            @PathVariable(COMPANY_NUMBER_KEY) final String companyNumber,
            @RequestAttribute(TRANSACTION_KEY) Transaction transaction,
            @Valid @RequestBody final DissolutionPatchRequest patchRequest) {

        final var command = new DissolutionDirectorApprovalCommand(
                userId,
                patchRequest.getOfficerId(),
                patchRequest.getIpAddress(),
                patchRequest.getHasApproved()
        );
        dissolutionService.addDirectorApproval(companyNumber, transaction, command);
    }

    @Operation(summary = "Initiate Dissolution Request")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "204", description = "Dissolution initiated"),
            @ApiResponse(responseCode = "400", description = "Signatories are invalid"),
            @ApiResponse(responseCode = "404", description = "Draft Dissolution not found"),
            @ApiResponse(responseCode = "409", description = "Transaction is not open, is not associated with the company or active dissolution exists for the company", content = @Content),
            @ApiResponse(responseCode = "422", description = "Request body failed validation")
    })
    @PostMapping("/initiation")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void initiateDissolution(
            @RequestHeader("ERIC-identity") String userId,
            @RequestHeader(value = HEADER_ERIC_REQUEST_ID, required = false) String requestId,
            @PathVariable(COMPANY_NUMBER_KEY) final String companyNumber,
            @RequestAttribute(TRANSACTION_KEY) Transaction transaction,
            @Valid @RequestBody final DissolutionInitiationRequest dissolutionInitiationRequest) {

        logger.infoContext(requestId, "Dissolution initiation requested",
                forAction(DISSOLUTION_INITIATION_REQUESTED, companyNumber, transaction.getId()));

        final var command = dissolutionInitiationMapper.toCommand(transaction, companyNumber, userId, dissolutionInitiationRequest);

        dissolutionService.initiateDissolution(command);
    }

    @Operation(summary = "Resend Signatory Notification Email")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Signatory notification email resent"),
            @ApiResponse(responseCode = "400", description = "User is not the applicant"),
            @ApiResponse(responseCode = "404", description = "Dissolution Application or signatory not found"),
            @ApiResponse(responseCode = "409", description = "Transaction is not open, is not associated with the company or is not linked to the dissolution", content = @Content)
    })
    @PostMapping("/signatories/{officer_id}/signature-notification")
    @ResponseStatus(HttpStatus.OK)
    public void resendSignatoryNotification(
            @RequestHeader("ERIC-identity") String userId,
            @PathVariable(COMPANY_NUMBER_KEY) final String companyNumber,
            @RequestAttribute(TRANSACTION_KEY) Transaction transaction,
            @PathVariable(OFFICER_ID_KEY) final String officerId) {

        final var command = new ResendSignatoryNotificationCommand(transaction, companyNumber, userId, officerId);

        dissolutionService.resendSignatoryNotification(command);
    }

    @Operation(summary = "Update Dissolution Signatory Details")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Dissolution signatory details successfully updated", content = @Content),
            @ApiResponse(responseCode = "400", description = "Officer is not a signatory, has already approved, user is not the applicant or transaction is not linked to the dissolution"),
            @ApiResponse(responseCode = "404", description = "Dissolution Application or Company not found"),
            @ApiResponse(responseCode = "409", description = "Transaction is not open, is not associated with the company", content = @Content)
    })
    @PatchMapping("/signatories/{officer_id}")
    @ResponseStatus(HttpStatus.OK)
    public void updateSignatoryDetails(
            @RequestHeader("ERIC-identity") String userId,
            @PathVariable(COMPANY_NUMBER_KEY) final String companyNumber,
            @RequestAttribute(TRANSACTION_KEY) Transaction transaction,
            @PathVariable(OFFICER_ID_KEY) final String officerId,
            @Valid @RequestBody final DissolutionDirectorPatchRequest changeDetailsRequest) {

        final var command = new UpdateSignatoryDetailsCommand(
                transaction,
                companyNumber,
                userId,
                officerId,
                changeDetailsRequest.getEmail(),
                changeDetailsRequest.getOnBehalfName()
        );
        dissolutionService.findAndUpdateSignatory(command);
    }

    @Operation(summary = "Patch Payment Status", tags = "Dissolution")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "204", description = "Payment Status Updated"),
            @ApiResponse(responseCode = "400", description = "Wrong status of Dissolution Application"),
            @ApiResponse(responseCode = "404", description = "Dissolution Application not found"),
            @ApiResponse(responseCode = "409", description = "Transaction is not open, closed pending payment, or is not associated with the company", content = @Content),
            @ApiResponse(responseCode = "500", description = "Internal Server Error")
    })
    @PatchMapping("/payment")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void patchPaymentData(
            @PathVariable(COMPANY_NUMBER_KEY) final String companyNumber,
            @RequestAttribute(TRANSACTION_KEY) Transaction transaction,
            @Valid @RequestBody final PayByAccountRequest body
    ) {
        final var command = new PayByAccountCommand(transaction, companyNumber, body.getAccountNumber(), body.getPaidAt());

        dissolutionService.handlePayByAccount(command);
    }

    @Operation(summary = "Delete  Dissolution Application",
                description = "Permanently removes all personal data from the dissolution application, retaining only company number, status and deletion date-time for audit purposes")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "204", description = "Dissolution application deleted"),
            @ApiResponse(responseCode = "400", description = "Wrong status of Dissolution Application"),
            @ApiResponse(responseCode = "404", description = "Dissolution Application not found")
    })
    @DeleteMapping
    @SkipTransactionLookup
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteDissolutionApplication(
            @PathVariable(COMPANY_NUMBER_KEY) final String companyNumber,
            @PathVariable(TRANSACTION_ID_KEY) final String transactionId
    ) {
        final var command = new DeleteDissolutionAccountCommand(transactionId, companyNumber);

        dissolutionService.deleteDissolutionAccount(command);
    }
}
