package uk.gov.companieshouse.service.cost;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import uk.gov.companieshouse.api.model.transaction.Transaction;
import uk.gov.companieshouse.config.FeeConfig;
import uk.gov.companieshouse.exception.DissolutionNotFoundException;
import uk.gov.companieshouse.exception.DissolutionNotLinkedToTransactionException;
import uk.gov.companieshouse.model.domain.DissolutionCost;
import uk.gov.companieshouse.model.domain.GetDissolutionCostsCommand;
import uk.gov.companieshouse.model.enums.ApplicationType;
import uk.gov.companieshouse.model.enums.DissolutionStatus;
import uk.gov.companieshouse.service.dissolution.DissolutionService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;
import static uk.gov.companieshouse.fixtures.DissolutionTestDataBuilder.aDissolution;
import static uk.gov.companieshouse.fixtures.TransactionResourceTestDataBuilder.Link.aLink;
import static uk.gov.companieshouse.fixtures.TransactionResourceTestDataBuilder.aTransactionResource;
import static uk.gov.companieshouse.fixtures.TransactionTestDataBuilder.aTransaction;
import static uk.gov.companieshouse.model.Constants.DISSOLUTION_BASE_URI_PATTERN;
import static uk.gov.companieshouse.model.Constants.FILING_KIND_LLDS01;
import static uk.gov.companieshouse.model.Constants.LINK_RESOURCE;

@ExtendWith(MockitoExtension.class)
class CostServiceTest {

    private static final String DISSOLUTION_ID = "12345678";
    private static final String TRANSACTION_ID = "tx-id-123";
    private static final String COMPANY_NUMBER = "12345678";
    private static final String COMPANY_NAME = "Test Company";

    @Mock
    private DissolutionService dissolutionService;

    @Mock
    private FeeConfig feeConfig;

    @InjectMocks
    private CostService costService;

    private Transaction transaction;

    @BeforeEach
    void setup() {
        final var uri = String.format(DISSOLUTION_BASE_URI_PATTERN, COMPANY_NUMBER, TRANSACTION_ID);

        transaction = aTransaction()
                .withId(TRANSACTION_ID)
                .withResources(aTransactionResource()
                        .withResourceKey(uri)
                        .withKind(FILING_KIND_LLDS01)
                        .withLinks(aLink(LINK_RESOURCE, uri)))
                .build();
    }

    @Test
    void when_valid_dissolution_then_dissolutionCost_returned() throws DissolutionNotFoundException, DissolutionNotLinkedToTransactionException {
        final var dissolution = aDissolution()
                .withId(DISSOLUTION_ID)
                .withCompanyNumber(COMPANY_NUMBER)
                .withCompanyName(COMPANY_NAME)
                .withTransactionId(TRANSACTION_ID)
                .build();

        when(dissolutionService.getDissolutionByTransactionAndCompany(TRANSACTION_ID, COMPANY_NUMBER)).thenReturn(dissolution);
        when(feeConfig.getDissolutionCost()).thenReturn("10.00");

        var actualCost = costService.getCosts(new GetDissolutionCostsCommand(transaction, COMPANY_NUMBER, TRANSACTION_ID));

        assertThat(actualCost).isEqualTo(new DissolutionCost("10.00", COMPANY_NAME, COMPANY_NUMBER, ApplicationType.DS01.getValue()));
    }

    @Test
    void when_dissolution_not_found_then_exception_thrown() {
        when(dissolutionService.getDissolutionByTransactionAndCompany(TRANSACTION_ID, COMPANY_NUMBER))
                .thenThrow(new DissolutionNotFoundException());

        final var command = new GetDissolutionCostsCommand(transaction, COMPANY_NUMBER, TRANSACTION_ID);

        assertThatThrownBy(() -> costService.getCosts(command))
                .isInstanceOf(DissolutionNotFoundException.class);
    }

    @Test
    void when_dissolution_is_deleted_then_exception_thrown() {
        final var dissolution = aDissolution()
                .withId(DISSOLUTION_ID)
                .withCompanyNumber(COMPANY_NUMBER)
                .withCompanyName(COMPANY_NAME)
                .withTransactionId(TRANSACTION_ID)
                .withStatus(DissolutionStatus.DELETED)
                .build();

        when(dissolutionService.getDissolutionByTransactionAndCompany(TRANSACTION_ID, COMPANY_NUMBER)).thenReturn(dissolution);

        final var command = new GetDissolutionCostsCommand(transaction, COMPANY_NUMBER, TRANSACTION_ID);

        assertThatThrownBy(() -> costService.getCosts(command))
                .isInstanceOf(DissolutionNotFoundException.class);
    }

    @Test
    void when_dissolution_not_linked_to_transaction_then_exception_thrown() {
        transaction = aTransaction().withId(TRANSACTION_ID).build();

        final var dissolution = aDissolution()
                .withId(DISSOLUTION_ID)
                .withCompanyNumber(COMPANY_NUMBER)
                .withCompanyName(COMPANY_NAME)
                .withTransactionId(TRANSACTION_ID)
                .build();

        when(dissolutionService.getDissolutionByTransactionAndCompany(TRANSACTION_ID, COMPANY_NUMBER)).thenReturn(dissolution);

        final var command = new GetDissolutionCostsCommand(transaction, COMPANY_NUMBER, TRANSACTION_ID);

        assertThatThrownBy(() -> costService.getCosts(command))
                .isInstanceOf(DissolutionNotLinkedToTransactionException.class);
    }
}
