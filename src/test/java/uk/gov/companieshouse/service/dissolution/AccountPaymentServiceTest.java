package uk.gov.companieshouse.service.dissolution;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import uk.gov.companieshouse.api.model.transaction.Transaction;
import uk.gov.companieshouse.fixtures.DissolutionFixtures;
import uk.gov.companieshouse.fixtures.TransactionTestDataBuilder;
import uk.gov.companieshouse.model.db.payment.PaymentInformation;
import uk.gov.companieshouse.repository.DissolutionRepository;
import uk.gov.companieshouse.service.TransactionService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.inOrder;

@ExtendWith(MockitoExtension.class)
class AccountPaymentServiceTest {

    @InjectMocks
    private AccountPaymentService service;

    @Mock
    private DissolutionRepository repository;

    @Mock
    private TransactionService transactionService;

    @Test
    void savesPaymentInformationThenRemovesCostsFromTransaction() {
        var dissolution = DissolutionFixtures.generateDissolution();
        var paymentInformation = new PaymentInformation();
        Transaction transaction = TransactionTestDataBuilder.aTransaction().build();

        service.createPayment(dissolution, paymentInformation, transaction);

        assertThat(dissolution.getPaymentInformation()).isSameAs(paymentInformation);
        InOrder inOrder = inOrder(repository, transactionService);
        inOrder.verify(repository).save(dissolution);
        inOrder.verify(transactionService).removeCostsFromTransaction(transaction);
    }
}
