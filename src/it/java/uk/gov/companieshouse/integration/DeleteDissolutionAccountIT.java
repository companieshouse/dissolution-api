package uk.gov.companieshouse.integration;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import uk.gov.companieshouse.api.model.transaction.TransactionStatus;
import uk.gov.companieshouse.model.enums.DissolutionStatus;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

class DeleteDissolutionAccountIT extends AbstractDissolutionIT {

    @BeforeEach
    void stubTransactionApi() {
        stubTransaction(openTransaction());
    }

    @Test
    @DisplayName("returns 204, removes PPI from dissolution record and updates its status to DELETED")
    void deleteDissolutionApplicationRemovesPPIFromDissolutionAndUpdatesStatusToDeleted() {
        insertDissolution(DissolutionStatus.PENDING);

        var beforeDeletion = LocalDateTime.now();

        authorisedDelete(DISSOLUTION_PATH)
                .exchange()
                .expectStatus().isNoContent();

        var afterDeletion = LocalDateTime.now();

        var dissolution = findOnlyDissolution();
        assertThat(dissolution.getData()).isNull();
        assertThat(dissolution.getCreatedBy()).isNull();
        assertThat(dissolution.getPaymentInformation()).isNull();
        assertThat(dissolution.getCertificate()).isNull();
        assertThat(dissolution.getCompany().getNumber()).isNotNull();
        assertThat(dissolution.getTransactionId()).isNotNull();

        var deletionEvent = dissolution.getStatusHistory().getLast();
        assertThat(deletionEvent.getStatus()).isEqualTo(DissolutionStatus.DELETED);
        assertThat(deletionEvent.getChangedAt()).isBetween(beforeDeletion, afterDeletion);
    }

    @Test
    @DisplayName("returns 400 when the transaction is not linked to dissolution")
    void returns400whenTransactionIsNotLinkedWithDissolution() {
        stubTransaction(unlinkedTransaction(TransactionStatus.OPEN, COMPANY_NUMBER));
        insertDissolution(DissolutionStatus.PENDING);

        authorisedDelete(DISSOLUTION_PATH)
                .exchange()
                .expectStatus().isBadRequest();

        assertThat(findOnlyDissolution().getStatus()).isEqualTo(DissolutionStatus.PENDING);
    }

    @Test
    @DisplayName("returns 409 when the transaction is closed")
    void returns409WhenTransactionClosed() {
        stubTransaction(transaction(TransactionStatus.CLOSED));
        insertDissolution(DissolutionStatus.PENDING);

        authorisedDelete(DISSOLUTION_PATH)
                .exchange()
                .expectStatus().isEqualTo(409);

        assertThat(findOnlyDissolution().getStatus()).isEqualTo(DissolutionStatus.PENDING);
    }

    @Test
    @DisplayName("returns 404 when application is not found")
    void returns404WhenDissolutionIsNotFound() {
        insertDissolution(DissolutionStatus.PENDING, "123567421");

        authorisedDelete(DISSOLUTION_PATH)
                .exchange()
                .expectStatus().isNotFound();

        assertThat(findOnlyDissolution().getStatus()).isEqualTo(DissolutionStatus.PENDING);
    }

    @ParameterizedTest
    @EnumSource(value = DissolutionStatus.class, names = {"DRAFT", "SUBMITTED", "CANCELLED"})
    @DisplayName("returns 409 when the application is not in PENDING status")
    void returns409WhenDissolutionIsNotInPendingStatus(DissolutionStatus status) {
        stubTransaction(transaction(TransactionStatus.CLOSED));
        insertDissolution(status);

        authorisedDelete(DISSOLUTION_PATH)
                .exchange()
                .expectStatus().isEqualTo(409);

        assertThat(findOnlyDissolution().getStatus()).isEqualTo(status);
    }

    private void insertDissolution(DissolutionStatus status) {
        insertDissolution(status, aDissolution());
    }

    private void insertDissolution(DissolutionStatus status, String companyNumber) {
        insertDissolution(status, companyNumber, aDissolution());
    }

}
