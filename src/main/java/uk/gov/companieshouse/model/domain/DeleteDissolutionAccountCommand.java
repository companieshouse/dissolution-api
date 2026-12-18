package uk.gov.companieshouse.model.domain;

import uk.gov.companieshouse.api.model.transaction.Transaction;

import static java.util.Objects.requireNonNull;

/**
 * Intermediary object holding all the parameters required to delete dissolution command via the transactions pathway.
 */
public record DeleteDissolutionAccountCommand(
    String transactionId,
    String companyNumber
    ) {

    public DeleteDissolutionAccountCommand {
        requireNonNull(transactionId, "transactionId must not be null");
        requireNonNull(companyNumber, "companyNumber must not be null");
    }
}
