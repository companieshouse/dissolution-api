package uk.gov.companieshouse.model.domain;

import uk.gov.companieshouse.api.model.transaction.Transaction;

import static java.util.Objects.requireNonNull;

/**
 * Intermediary object holding all the parameters required to delete dissolution command via the transactions pathway.
 */
public record DeleteDissolutionAccountCommand(
    Transaction transaction,
    String companyNumber
    ) {

    public DeleteDissolutionAccountCommand {
        requireNonNull(transaction, "transaction must not be null");
        requireNonNull(companyNumber, "companyNumber must not be null");
    }
}
