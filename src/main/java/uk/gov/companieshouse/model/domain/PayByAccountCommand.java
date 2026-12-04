package uk.gov.companieshouse.model.domain;

import uk.gov.companieshouse.api.model.transaction.Transaction;

import java.sql.Timestamp;

import static java.util.Objects.requireNonNull;

/**
 * Intermediary object holding all the parameters required to pay by account via the transactions pathway.
 */
public record PayByAccountCommand(
        Transaction transaction,
        String companyNumber,
        String accountNumber,
        Timestamp paidAt) {

    public PayByAccountCommand {
        requireNonNull(transaction, "transaction must not be null");
        requireNonNull(companyNumber, "companyNumber must not be null");
        requireNonNull(accountNumber, "accountNumber must not be null");
        requireNonNull(paidAt, "paidAt must not be null");
    }
}
