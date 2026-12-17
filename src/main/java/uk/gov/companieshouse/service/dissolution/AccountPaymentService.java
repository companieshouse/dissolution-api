package uk.gov.companieshouse.service.dissolution;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uk.gov.companieshouse.api.model.transaction.Transaction;
import uk.gov.companieshouse.model.db.dissolution.Dissolution;
import uk.gov.companieshouse.model.db.payment.PaymentInformation;
import uk.gov.companieshouse.repository.DissolutionRepository;
import uk.gov.companieshouse.service.TransactionService;

@Service
public class AccountPaymentService {

    private final DissolutionRepository repository;
    private final TransactionService transactionService;

    public AccountPaymentService(DissolutionRepository repository, TransactionService transactionService) {
        this.repository = repository;
        this.transactionService = transactionService;
    }

    /**
     * Atomically persists the account payment details and removes the costs resource link from the
     * associated transaction. Lives in its own bean so that {@code @Transactional} is applied via the
     * Spring proxy rather than lost to self-invocation.
     */
    @Transactional
    public void createPayment(Dissolution dissolution, PaymentInformation paymentInformation, Transaction transaction) {
        dissolution.setPaymentInformation(paymentInformation);
        repository.save(dissolution);
        transactionService.removeCostsFromTransaction(transaction);
    }
}
