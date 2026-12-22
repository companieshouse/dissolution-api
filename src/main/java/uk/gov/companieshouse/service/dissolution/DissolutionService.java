package uk.gov.companieshouse.service.dissolution;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import uk.gov.companieshouse.api.model.transaction.Transaction;
import uk.gov.companieshouse.api.model.transaction.TransactionStatus;
import uk.gov.companieshouse.config.FeatureConfig;
import uk.gov.companieshouse.exception.ConflictException;
import uk.gov.companieshouse.exception.DissolutionInvalidSignatoriesException;
import uk.gov.companieshouse.exception.DissolutionNotFoundException;
import uk.gov.companieshouse.exception.DissolutionNotLinkedToTransactionException;
import uk.gov.companieshouse.exception.DissolutionSignatoryNotFoundException;
import uk.gov.companieshouse.exception.FeatureNotEnabledException;
import uk.gov.companieshouse.exception.NotDissolutionApplicantException;
import uk.gov.companieshouse.exception.NotFoundException;
import uk.gov.companieshouse.exception.TransactionNotFoundException;
import uk.gov.companieshouse.logging.Logger;
import uk.gov.companieshouse.mapper.DissolutionRequestMapper;
import uk.gov.companieshouse.mapper.DissolutionResponseMapper;
import uk.gov.companieshouse.mapper.FilingKindMapper;
import uk.gov.companieshouse.model.db.dissolution.Dissolution;
import uk.gov.companieshouse.model.db.dissolution.DissolutionDirector;
import uk.gov.companieshouse.model.db.payment.PaymentInformation;
import uk.gov.companieshouse.model.domain.CreateDraftDissolutionCommand;
import uk.gov.companieshouse.model.domain.DeleteDissolutionAccountCommand;
import uk.gov.companieshouse.model.domain.DissolutionDirectorApprovalCommand;
import uk.gov.companieshouse.model.domain.DissolutionInitiationCommand;
import uk.gov.companieshouse.model.domain.PayByAccountCommand;
import uk.gov.companieshouse.model.domain.ResendSignatoryNotificationCommand;
import uk.gov.companieshouse.model.domain.UpdateSignatoryDetailsCommand;
import uk.gov.companieshouse.model.dto.companyofficers.CompanyOfficer;
import uk.gov.companieshouse.model.dto.companyprofile.CompanyProfile;
import uk.gov.companieshouse.model.dto.dissolution.DissolutionCreateDraftResponse;
import uk.gov.companieshouse.model.dto.dissolution.DissolutionCreateRequest;
import uk.gov.companieshouse.model.dto.dissolution.DissolutionCreateResponse;
import uk.gov.companieshouse.model.dto.dissolution.DissolutionGetResponse;
import uk.gov.companieshouse.model.dto.dissolution.DissolutionPatchResponse;
import uk.gov.companieshouse.model.dto.payment.PaymentPatchRequest;
import uk.gov.companieshouse.model.enums.ApplicationStatus;
import uk.gov.companieshouse.model.enums.DissolutionStatus;
import uk.gov.companieshouse.model.enums.PaymentMethod;
import uk.gov.companieshouse.repository.DissolutionRepository;
import uk.gov.companieshouse.service.CompanyOfficerService;
import uk.gov.companieshouse.service.TransactionService;
import uk.gov.companieshouse.service.dissolution.validator.TransactionValidator;
import uk.gov.companieshouse.service.payment.PaymentService;
import uk.gov.companieshouse.service.transaction.DissolutionTransactionConfig;

import java.util.Map;
import java.util.Optional;

import static uk.gov.companieshouse.api.model.transaction.TransactionStatus.OPEN;
import static uk.gov.companieshouse.model.enums.DissolutionStatus.PENDING;
import static uk.gov.companieshouse.util.DateTimeGenerator.generateCurrentDateTime;
import static uk.gov.companieshouse.util.DissolutionApplicantUtil.isApplicant;

@Service
public class DissolutionService {

    private final DissolutionCreator creator;
    private final DissolutionGetter getter;
    private final DissolutionPatcher patcher;
    private final DissolutionRepository repository;
    private final PaymentService paymentService;
    private final TransactionService transactionService;
    private final DissolutionResponseMapper responseMapper;
    private final Logger logger;
    private final CompanyOfficerService companyOfficerService;
    private final DissolutionRequestMapper dissolutionRequestMapper;
    private final DissolutionEmailService emailService;
    private final FilingKindMapper filingKindMapper;
    private final FeatureConfig featureConfig;
    private final AccountPaymentService accountPaymentService;

    @Autowired
    public DissolutionService(DissolutionCreator creator, DissolutionGetter getter, DissolutionPatcher patcher, DissolutionRepository repository, PaymentService paymentService, TransactionService transactionService, DissolutionResponseMapper responseMapper, Logger logger, CompanyOfficerService companyOfficerService, DissolutionRequestMapper dissolutionRequestMapper, DissolutionEmailService emailService, FilingKindMapper filingKindMapper, AccountPaymentService accountPaymentService, FeatureConfig featureConfig) {
        this.creator = creator;
        this.getter = getter;
        this.patcher = patcher;
        this.repository = repository;
        this.paymentService = paymentService;
        this.transactionService = transactionService;
        this.responseMapper = responseMapper;
        this.logger = logger;
        this.companyOfficerService = companyOfficerService;
        this.dissolutionRequestMapper = dissolutionRequestMapper;
        this.emailService = emailService;
        this.filingKindMapper = filingKindMapper;
        this.accountPaymentService = accountPaymentService;
        this.featureConfig = featureConfig;
    }

    public DissolutionCreateResponse create(DissolutionCreateRequest body, CompanyProfile companyProfile, Map<String, CompanyOfficer> directors, String userId, String ip, String email) {
        return creator.create(body, companyProfile, directors, userId, ip, email);
    }

    public DissolutionPatchResponse addDirectorApproval(String companyNumber, DissolutionDirectorApprovalCommand command) {
        final Dissolution dissolution = repository.findByCompanyNumber(companyNumber)
                .orElseThrow(() -> new DissolutionNotFoundException(String.format("Dissolution Request not found for company number %s", companyNumber)));
        return patcher.addDirectorApproval(dissolution, command);
    }

    public void addDirectorApproval(String companyNumber, Transaction transaction, DissolutionDirectorApprovalCommand command) {
        final var dissolution = getPendingDissolution(companyNumber);

        TransactionValidator.of(transaction).hasStatus(OPEN).forCompany(companyNumber).isLinkedToDissolution(dissolution).validate();

        patcher.addDirectorApproval(dissolution, command);
    }

    public void handlePayment(PaymentPatchRequest body, String applicationReference) throws DissolutionNotFoundException {
        patcher.handlePayment(body, applicationReference);
    }

    public void setPaymentReference(String paymentReference, String applicationReference) throws DissolutionNotFoundException {
        patcher.setPaymentReference(paymentReference, applicationReference);
    }

    public boolean doesDissolutionRequestExistForCompanyByCompanyNumber(String companyNumber) {
        return repository.findByCompanyNumber(companyNumber).isPresent();
    }

    public boolean doesDissolutionRequestExistForCompanyByApplicationReference(String applicationReference) {
        return repository.findByDataApplicationReference(applicationReference).isPresent();
    }

    public Optional<DissolutionGetResponse> getByApplicationReference(String applicationReference) {
        return getter.getByApplicationReference(applicationReference);
    }

    public Dissolution getDissolutionById(String dissolutionId) {
        return repository.findById(dissolutionId).orElseThrow(() -> new DissolutionNotFoundException("No dissolution found with id " + dissolutionId));
    }

    public Dissolution getDissolutionByTransactionAndCompany(String transactionId, String companyNumber) {
        return repository.findByTransactionIdAndCompanyNumber(transactionId, companyNumber)
                .orElseThrow(() -> new DissolutionNotFoundException(
                        String.format("No dissolution found for transaction %s and company %s", transactionId, companyNumber)));
    }

    public Dissolution getPendingDissolution(String companyNumber) {
        return repository.findPendingDissolutionByCompanyNumber(companyNumber)
                .orElseThrow(() -> new DissolutionNotFoundException(String.format("Pending Dissolution not found for company number %s", companyNumber)));
    }

    private Dissolution getDraftDissolution(String userId, String companyNumber) {
        return repository.findDraftDissolutionForUserAndCompany(userId, companyNumber)
                .orElseThrow(() -> new DissolutionNotFoundException(String.format("Draft dissolution not found for user %s and company number %s.", userId, companyNumber)));
    }

    private Dissolution getDissolutionForDeletion(String transactionId, String companyNumber) {
        final var dissolution = repository.findByTransactionIdAndCompanyNumber(transactionId, companyNumber);

        if (dissolution.isPresent()) {
            return dissolution.get();
        }

        if (repository.existsDissolutionByCompanyNumber(companyNumber)) {
            throw new DissolutionNotLinkedToTransactionException(
                    String.format("Transaction %s is not linked to the dissolution for company number %s",
                            transactionId, companyNumber));
        }

        throw new DissolutionNotFoundException(String.format("Dissolution is not found for company number %s", companyNumber));
    }

    public Optional<Dissolution> findActiveDissolution(String companyNumber) {
        return repository.findByCompanyNumber(companyNumber);
    }

    public Optional<Dissolution> findDraftDissolution(String userId, String companyNumber) {
        return repository.findDraftDissolutionForUserAndCompany(userId, companyNumber);
    }

    public Optional<Dissolution> findPendingDissolution(String companyNumber) {
        return repository.findPendingDissolutionByCompanyNumber(companyNumber);
    }

    public Optional<Dissolution> findSubmittedDissolutionWithNoVerdict(String companyNumber) {
        return repository.findFirstByCompanyNumberAndStatusOrderBySubmittedAtDesc(companyNumber, DissolutionStatus.SUBMITTED)
                .filter(dissolution -> !transactionService.hasVerdictBeenReached(dissolution.getTransactionId()));
    }

    private Optional<Dissolution> findInProgressDissolutionForCompany(String companyNumber) {
        return findActiveDissolution(companyNumber)
                .or(() -> findPendingDissolution(companyNumber))
                .or(() -> findSubmittedDissolutionWithNoVerdict(companyNumber));
    }

    private Optional<Dissolution> findInProgressDissolutionForUserAndCompany(String userId, String companyNumber) {
        return findInProgressDissolutionForCompany(companyNumber).or(() -> findDraftDissolution(userId, companyNumber));
    }

    /**
     * Resolves the dissolution application for the given company, falling back in order across
     * a submitted dissolution, a pending (transaction-model) dissolution, a submitted dissolution
     * with no verdict yet reached, and a draft dissolution for the given user. If found, the
     * payment status is reconciled before being returned.
     */
    public Optional<DissolutionGetResponse> resolveDissolutionApplication(String userId, String companyNumber) {
        final var dissolutionDto = findInProgressDissolutionForUserAndCompany(userId, companyNumber)
                .map(responseMapper::mapToDissolutionGetResponse);

        dissolutionDto.ifPresent(this::reconcilePaymentStatus);

        return dissolutionDto;
    }

    // This logic was moved verbatim from DissolutionController as part of a refactor and is not newly authored here.
    // It is considered legacy/sub-optimal and is planned for removal/rework in an upcoming release.
    private void reconcilePaymentStatus(DissolutionGetResponse dissolutionGetResponse) {
        String paymentRef = dissolutionGetResponse.getPaymentReference();

        if (paymentRef == null || paymentRef.isEmpty() || !dissolutionGetResponse.getApplicationStatus().equals(ApplicationStatus.PENDING_PAYMENT)) {
            return;
        }

        // payment could be complete, we need to get up-to-date status to be sure
        String paymentStatus = paymentService.getPaymentStatus(paymentRef);

        if (paymentStatus == null) {
            logger.info(String.format("Error getting payment status for paymentRef: [%s], resetting payment ref", paymentRef));

            // error retrieving payment status, so reset payment reference to allow user to restart payment
            try {
                setPaymentReference("", dissolutionGetResponse.getApplicationReference());
            } catch (DissolutionNotFoundException e) {
                throw new NotFoundException();
            }
        } else if (paymentStatus.equals("accepted")) {
            dissolutionGetResponse.setApplicationStatus(ApplicationStatus.PAID);
        }
    }


    public DissolutionCreateDraftResponse createDraftDissolution(CreateDraftDissolutionCommand command) {
        final var companyNumber = command.companyProfile().getCompanyNumber();
        findInProgressDissolutionForUserAndCompany(command.userId(), companyNumber)
                .ifPresent(dissolution -> {
                    throw new ConflictException("dissolution already exists for company " + companyNumber);
                });

        TransactionValidator.of(command.transaction()).hasStatus(OPEN).forCompany(companyNumber).validate();

        final Dissolution dissolution = creator.createDraft(command);
        repository.insert(dissolution);

        try {
            final var filingKind = filingKindMapper.mapApplicationTypeToFilingKind(dissolution.getApplicationType());
            final var transactionConfig = new DissolutionTransactionConfig(companyNumber, filingKind, dissolution.getCompany().getName());
            transactionService.configureTransactionForDissolution(command.transaction().getId(), transactionConfig);
            return responseMapper.mapToDissolutionCreateDraftResponse(command.transaction(), dissolution);
        } catch (RuntimeException e) {
            // rollback so the client can create a draft again
            logger.error(String.format("Failed to update transaction %s for dissolution %s, rolling back insert of draft dissolution", command.transaction().getId(), dissolution.getId()), e);
            repository.deleteById(dissolution.getId());
            throw e;
        }
    }

    public void initiateDissolution(DissolutionInitiationCommand command) {
        final var companyNumber = command.companyNumber();
        findInProgressDissolutionForCompany(companyNumber)
                .ifPresent(dissolution -> {
                    throw new ConflictException("dissolution already exists for company " + companyNumber);
                });

        final var dissolution = getDraftDissolution(command.userId(), companyNumber);
        final var activeDirectors = companyOfficerService.getActiveDirectorsForCompany(command.companyNumber());

        validateInitiateDissolution(command, dissolution, activeDirectors);

        final var signatories = dissolutionRequestMapper.mapToDissolutionDirectors(command.signatories(), activeDirectors);

        dissolution.assignSignatories(signatories);
        dissolution.changeStatus(PENDING, generateCurrentDateTime());

        // Not atomic - but this is the current approach in this code base
        // if the email fails to send, the dissolution will still be saved with PENDING status. To be addressed in a future release.
        repository.save(dissolution);
        emailService.notifySignatoriesToSign(dissolution);
    }

    private void validateInitiateDissolution(DissolutionInitiationCommand command, Dissolution dissolution, Map<String, CompanyOfficer> activeDirectors) {
        TransactionValidator.of(command.transaction()).hasStatus(OPEN).forCompany(command.companyNumber()).isLinkedToDissolution(dissolution).validate();

        companyOfficerService
                .areSelectedDirectorsValid(activeDirectors, command.signatories())
                .ifPresent(error -> {
                    throw new DissolutionInvalidSignatoriesException(error);
                });
    }

    public void findAndUpdateSignatory(UpdateSignatoryDetailsCommand command) {
        final var dissolution = getPendingDissolution(command.companyNumber());

        TransactionValidator.of(command.transaction())
                .hasStatus(TransactionStatus.OPEN)
                .forCompany(command.companyNumber())
                .isLinkedToDissolution(dissolution)
                .validate();

        if (!isApplicant(command.userId(), dissolution)) {
            throw new NotDissolutionApplicantException("Only the applicant can update signatory");
        }

        patcher.updateSignatory(dissolution, command);
    }

    public void resendSignatoryNotification(ResendSignatoryNotificationCommand command) {
        final var dissolution = getPendingDissolution(command.companyNumber());

        if (!isApplicant(command.userId(), dissolution)) {
            throw new NotDissolutionApplicantException("Only the applicant can resend a signatory notification");
        }

        TransactionValidator.of(command.transaction())
                .hasStatus(TransactionStatus.OPEN)
                .forCompany(command.companyNumber())
                .isLinkedToDissolution(dissolution)
                .validate();

        final var signatoryEmail = dissolution.findSignatory(command.signatoryId())
                .map(DissolutionDirector::getEmail)
                .orElseThrow(() -> new DissolutionSignatoryNotFoundException(
                        "No signatory found for signatory id " + command.signatoryId()));

        emailService.notifySignatoryToSign(dissolution, signatoryEmail);
    }

    public void handlePayByAccount(PayByAccountCommand command) {
        final var dissolution = findSubmittedDissolutionWithNoVerdict(command.companyNumber()).orElseThrow(DissolutionNotFoundException::new);

        TransactionValidator.of(command.transaction())
                .hasStatus(TransactionStatus.OPEN, TransactionStatus.CLOSED_PENDING_PAYMENT)
                .forCompany(command.companyNumber())
                .isLinkedToDissolution(dissolution)
                .validate();

        PaymentInformation paymentInformation = new PaymentInformation();
        paymentInformation.setDateTime(command.paidAt().toLocalDateTime());
        paymentInformation.setMethod(PaymentMethod.ACCOUNT);
        paymentInformation.setAccountNumber(command.accountNumber());

        accountPaymentService.createPayment(dissolution, paymentInformation, command.transaction());
    }

    public void deleteDissolutionAccount(DeleteDissolutionAccountCommand command) {
        if (!featureConfig.isDeleteApplicationEnabled()) {
            throw new FeatureNotEnabledException("Dissolution application deletion is not enabled");
        }

        final var dissolution = getDissolutionForDeletion(command.transactionId(), command.companyNumber());

        if(dissolution.getStatus().equals(DissolutionStatus.DELETED)) {
            return;
        }

        if(!dissolution.getStatus().equals(DissolutionStatus.PENDING)) {
            throw new ConflictException("Dissolution for company " + command.companyNumber() + " is not in PENDING status");
        }

        final Transaction transaction;
        try {
            transaction = transactionService.getTransaction(command.transactionId());
        } catch (TransactionNotFoundException e) {
            throw new NotFoundException(e.getMessage());
        }

        TransactionValidator.of(transaction)
                .hasStatus(TransactionStatus.OPEN)
                .forCompany(command.companyNumber())
                .isLinkedToDissolution(dissolution)
                .validate();

        try {
            final var deletedAt = generateCurrentDateTime();
            dissolution.changeStatus(DissolutionStatus.DELETED, deletedAt);
            dissolution.scrubPersonalData();
            repository.save(dissolution);
        } catch (OptimisticLockingFailureException e) {
            throw new ConflictException("Dissolution was modified concurrently, please retry");
        }
    }
}
