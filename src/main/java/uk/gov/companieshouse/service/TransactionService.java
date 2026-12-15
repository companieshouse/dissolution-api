package uk.gov.companieshouse.service;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import uk.gov.companieshouse.api.error.ApiErrorResponseException;
import uk.gov.companieshouse.api.handler.exception.URIValidationException;
import uk.gov.companieshouse.api.model.transaction.Resource;
import uk.gov.companieshouse.api.model.transaction.Transaction;
import uk.gov.companieshouse.api.model.transaction.TransactionPayment;
import uk.gov.companieshouse.api.model.transaction.TransactionStatus;
import uk.gov.companieshouse.api.request.QueryParam;
import uk.gov.companieshouse.client.ApiClientProvider;
import uk.gov.companieshouse.exception.InternalServerErrorException;
import uk.gov.companieshouse.exception.ServiceException;
import uk.gov.companieshouse.exception.TransactionNotFoundException;
import uk.gov.companieshouse.model.Constants;
import uk.gov.companieshouse.service.transaction.DissolutionTransactionConfig;

import java.io.IOException;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

import static uk.gov.companieshouse.model.Constants.DISSOLUTION_BASE_URI_PATTERN;

@Service
public class TransactionService {

    static final String TRANSACTIONS_PRIVATE_API_PREFIX = "/private/transactions/";
    static final String TRANSACTIONS_PUBLIC_API_PREFIX = "/transactions/";

    private final ApiClientProvider apiClientProvider;

    public TransactionService(ApiClientProvider apiClientProvider) {
        this.apiClientProvider = apiClientProvider;
    }

    public Transaction getTransaction(String transactionId) {
        final var uri = TRANSACTIONS_PUBLIC_API_PREFIX + transactionId;

        try {
            return apiClientProvider.getApiClient()
                    .transactions()
                    .get(uri)
                    .execute()
                    .getData();
        } catch (ApiErrorResponseException e) {
            final var status = e.getStatusCode();
            if (status == HttpStatus.NOT_FOUND.value()) {
                throw new TransactionNotFoundException(String.format("No transaction found with id %s", transactionId));
            }
            throw new ServiceException(String.format("Failed to retrieve transaction details for %s, received http status code %s", transactionId, status), e);
        } catch (URIValidationException | IOException e) {
            throw new ServiceException(String.format("Failed to retrieve transaction details for: %s", transactionId), e);
        }
    }

    public boolean hasVerdictBeenReached(String transactionId) {
        final Transaction transaction = getTransaction(transactionId);

        if (transaction.getFilings() == null) {
            return false;
        }

        return transaction.getFilings().values().stream()
                .filter(filing -> filing.getType() != null && filing.getType().startsWith(Constants.FILING_TYPE_PREFIX_DISSOLUTION))
                .anyMatch(filing -> FilingStatus.ACCEPTED.matches(filing.getStatus()) || FilingStatus.REJECTED.matches(filing.getStatus()));
    }

    public TransactionPayment getPayment(String uri) {
        try {
            return apiClientProvider.getApiClient()
                    .transactions()
                    .getPayment(uri)
                    .execute()
                    .getData();
        } catch (URIValidationException | IOException e) {
            throw new ServiceException(String.format("Failed to retrieve transaction payment details for: %s", uri), e);
        }
    }

    public void configureTransactionForDissolution(String transactionId, final DissolutionTransactionConfig config) {
        final var submissionUri = String.format(DISSOLUTION_BASE_URI_PATTERN, config.companyNumber(), transactionId);
        final var submissionLinks = createResourceLinks(submissionUri);

        final var transaction = new Transaction();
        transaction.setId(transactionId);
        transaction.setCompanyName(config.companyName());
        transaction.setResources(Collections.singletonMap(submissionUri, createTransactionResource(config.filingKind(), submissionLinks)));

        patchTransaction(transaction, false);
    }

    public void removeCostsFromTransaction(Transaction existingTransaction) {
        if (Objects.isNull(existingTransaction.getResources())) {
                throw new InternalServerErrorException(
                        String.format("Transaction %s has no resources, cannot remove costs", existingTransaction.getId()));
        }

        Map<String, Resource> updatedResources = existingTransaction.getResources().entrySet().stream()
                .collect(Collectors.toMap(
                        Map.Entry::getKey,
                        entry -> removeCostsLink(entry.getValue())
                ));

        var transaction = new Transaction();
        transaction.setId(existingTransaction.getId());
        transaction.setResources(updatedResources);

        patchTransaction(transaction, true);
    }

    private Resource removeCostsLink(Resource resource) {
        Map<String, String> links = new HashMap<>(Objects.requireNonNullElseGet(resource.getLinks(), Map::of));
        links.remove("costs");

        return createTransactionResource(resource.getKind(), links);
    }

    private Resource createTransactionResource(String kind, Map<String, String> links) {
        final var resource = new Resource();
        resource.setKind(kind);
        resource.setLinks(links);
        return resource;
    }

    private Map<String, String> createResourceLinks(String uri) {
        Map<String, String> linksMap = new HashMap<>();
        linksMap.put("resource", uri);
        linksMap.put("validation_status", uri + "/validation-status");
        linksMap.put("costs", uri + "/costs");
        return linksMap;
    }

    public void markTransactionAsDeleted(Transaction existingTransaction, LocalDateTime deletedAt) {
        var transaction = new Transaction();
        transaction.setId(existingTransaction.getId());
        transaction.setStatus(TransactionStatus.DELETED);
        transaction.setUpdatedAt(deletedAt.truncatedTo(ChronoUnit.SECONDS).toInstant(ZoneOffset.UTC).toString());
        patchTransaction(transaction, false);
    }

    private void patchTransaction(Transaction transaction, boolean isForced) throws ServiceException {
        final var uri = TRANSACTIONS_PRIVATE_API_PREFIX + transaction.getId();
        List<QueryParam> queryParams = isForced ? List.of(new QueryParam("force", "true")) : new ArrayList<>();
        try {
            var resp = apiClientProvider.getInternalApiClient()
                    .privateTransaction()
                    .patch(uri, transaction)
                    .queryParams(queryParams)
                    .execute();

            if (resp.getStatusCode() != 204) {
                throw new ServiceException(String.format("Received invalid http status code %s for transaction %s", resp.getStatusCode(), transaction.getId()));
            }
        } catch (ApiErrorResponseException e) {
            final var status = e.getStatusCode();
            if (status == HttpStatus.NOT_FOUND.value()) {
                throw new TransactionNotFoundException(String.format("Failed to update transaction as no transaction was found with id %s", transaction.getId()));
            }
            throw new ServiceException(String.format("Failed to update transaction for %s, received http status code %s", transaction.getId(), status), e);
        } catch (IOException | URIValidationException e) {
            throw new ServiceException("Failed to update transaction " + transaction.getId(), e);
        }
    }
}
