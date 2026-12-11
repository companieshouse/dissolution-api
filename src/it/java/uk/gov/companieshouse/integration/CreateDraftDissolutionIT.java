package uk.gov.companieshouse.integration;

import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.moreThanOrExactly;
import static com.github.tomakehurst.wiremock.client.WireMock.notFound;
import static com.github.tomakehurst.wiremock.client.WireMock.patch;
import static com.github.tomakehurst.wiremock.client.WireMock.patchRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.serverError;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.verify;
import static org.assertj.core.api.Assertions.assertThat;
import static uk.gov.companieshouse.model.Constants.DISSOLUTION_BASE_URI_PATTERN;
import static uk.gov.companieshouse.model.Constants.FILING_KIND_DS01;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import uk.gov.companieshouse.api.model.company.CompanyProfileApi;
import uk.gov.companieshouse.api.model.transaction.TransactionStatus;
import uk.gov.companieshouse.fixtures.CompanyProfileApiFixtures;
import uk.gov.companieshouse.model.db.dissolution.Dissolution;
import uk.gov.companieshouse.model.enums.CompanyStatus;
import uk.gov.companieshouse.model.enums.DissolutionStatus;

class CreateDraftDissolutionIT extends AbstractDissolutionIT {

    @Test
    @DisplayName("returns 201, persists a draft dissolution and links it to the transaction")
    void returns201AndPersistsDraftDissolution() {
        stubTransaction(openTransaction());
        stubCompanyProfile(CompanyProfileApiFixtures.generateCompanyProfileApi());
        stubPrivateTransactionUpdate();

        authorisedPost(DISSOLUTION_PATH)
                .exchange()
                .expectStatus().isCreated()
                .expectBody()
                .jsonPath("$.dissolution_id").isNotEmpty()
                .jsonPath("$.links.self").isEqualTo(String.format(DISSOLUTION_BASE_URI_PATTERN, COMPANY_NUMBER, TRANSACTION_ID));

        assertThat(mongoTemplate.findAll(Dissolution.class)).singleElement().satisfies(dissolution -> {
            assertThat(dissolution.getStatus()).isEqualTo(DissolutionStatus.DRAFT);
            assertThat(dissolution.getCompany().getNumber()).isEqualTo(COMPANY_NUMBER);
            assertThat(dissolution.getTransactionId()).isEqualTo(TRANSACTION_ID);
            assertThat(dissolution.getCreatedBy().getUserId()).isEqualTo(ERIC_IDENTITY_VALUE);
            assertThat(dissolution.getCreatedBy().getEmail()).isEqualTo(ERIC_EMAIL);
        });
        verify(moreThanOrExactly(1), getRequestedFor(urlEqualTo(TRANSACTION_URI))
            .withHeader(HttpHeaders.AUTHORIZATION, equalTo("Bearer test-token")));
        verify(1, getRequestedFor(urlEqualTo(COMPANY_PROFILE_URI))
            .withHeader(HttpHeaders.AUTHORIZATION, equalTo("Bearer test-token")));
        verify(1, patchRequestedFor(urlEqualTo(PRIVATE_TRANSACTION_URI))
                .withRequestBody(matchingJsonPath("$.resources['" + String.format(DISSOLUTION_BASE_URI_PATTERN, COMPANY_NUMBER, TRANSACTION_ID) + "'].kind", equalTo(FILING_KIND_DS01))));
    }

    @Test
    @DisplayName("returns 404 when the transaction does not exist")
    void returns404WhenTransactionNotFound() {
        stubFor(get(TRANSACTION_URI).willReturn(notFound()));

        authorisedPost(DISSOLUTION_PATH)
                .exchange()
                .expectStatus().isNotFound();

        assertThat(mongoTemplate.findAll(Dissolution.class)).isEmpty();
        verify(0, getRequestedFor(urlEqualTo(COMPANY_PROFILE_URI)));
    }

    @Test
    @DisplayName("returns 500 when the transactions API fails")
    void returns500WhenTransactionApiFails() {
        stubFor(get(TRANSACTION_URI).willReturn(serverError()));

        authorisedPost(DISSOLUTION_PATH)
                .exchange()
                .expectStatus().is5xxServerError();

        assertThat(mongoTemplate.findAll(Dissolution.class)).isEmpty();
    }

    @Test
    @DisplayName("returns 404 when the company profile does not exist")
    void returns404WhenCompanyNotFound() {
        stubTransaction(openTransaction());
        stubFor(get(COMPANY_PROFILE_URI).willReturn(notFound()));

        authorisedPost(DISSOLUTION_PATH)
                .exchange()
                .expectStatus().isNotFound();

        assertThat(mongoTemplate.findAll(Dissolution.class)).isEmpty();
        verify(0, patchRequestedFor(urlEqualTo(PRIVATE_TRANSACTION_URI)));
    }

    @Test
    @DisplayName("returns 400 when the company is not closable")
    void returns400WhenCompanyNotClosable() {
        final CompanyProfileApi dissolvedCompany = CompanyProfileApiFixtures.generateCompanyProfileApi();
        dissolvedCompany.setCompanyStatus(CompanyStatus.DISSOLVED.getValue());
        stubTransaction(openTransaction());
        stubCompanyProfile(dissolvedCompany);

        authorisedPost(DISSOLUTION_PATH)
                .exchange()
                .expectStatus().isBadRequest();

        assertThat(mongoTemplate.findAll(Dissolution.class)).isEmpty();
        verify(0, patchRequestedFor(urlEqualTo(PRIVATE_TRANSACTION_URI)));
    }

    @Test
    @DisplayName("returns 409 when the transaction is not open")
    void returns409WhenTransactionIsNotOpen() {
        stubTransaction(transaction(TransactionStatus.CLOSED));
        stubCompanyProfile(CompanyProfileApiFixtures.generateCompanyProfileApi());

        authorisedPost(DISSOLUTION_PATH)
                .exchange()
                .expectStatus().isEqualTo(409);

        assertThat(mongoTemplate.findAll(Dissolution.class)).isEmpty();
        verify(0, patchRequestedFor(urlEqualTo(PRIVATE_TRANSACTION_URI)));
    }

    @Test
    @DisplayName("returns 409 when a draft dissolution already exists for the user and company")
    void returns409WhenDraftAlreadyExists() {
        final Dissolution existing = insertDissolution(DissolutionStatus.DRAFT, aDissolution());
        stubTransaction(openTransaction());
        stubCompanyProfile(CompanyProfileApiFixtures.generateCompanyProfileApi());

        authorisedPost(DISSOLUTION_PATH)
                .exchange()
                .expectStatus().isEqualTo(409);

        assertThat(mongoTemplate.findAll(Dissolution.class)).singleElement()
                .extracting(Dissolution::getId).isEqualTo(existing.getId());
        verify(0, patchRequestedFor(urlEqualTo(PRIVATE_TRANSACTION_URI)));
    }

    @Test
    @DisplayName("returns 500 and rolls back the draft when the transaction cannot be updated")
    void returns500AndRollsBackWhenTransactionPatchFails() {
        stubTransaction(openTransaction());
        stubCompanyProfile(CompanyProfileApiFixtures.generateCompanyProfileApi());
        stubFor(patch(PRIVATE_TRANSACTION_URI).willReturn(serverError()));

        authorisedPost(DISSOLUTION_PATH)
                .exchange()
                .expectStatus().is5xxServerError();

        verify(1, patchRequestedFor(urlEqualTo(PRIVATE_TRANSACTION_URI)));
        assertThat(mongoTemplate.findAll(Dissolution.class)).isEmpty();
    }

    @Test
    @DisplayName("returns 409 when the transaction belongs to a different company")
    void returns409WhenTransactionBelongsToDifferentCompany() {
        stubTransaction(transaction(TransactionStatus.OPEN, OTHER_COMPANY_NUMBER));
        stubCompanyProfile(CompanyProfileApiFixtures.generateCompanyProfileApi());

        authorisedPost(DISSOLUTION_PATH)
                .exchange()
                .expectStatus().isEqualTo(409);

        assertThat(mongoTemplate.findAll(Dissolution.class)).isEmpty();
        verify(0, patchRequestedFor(urlEqualTo(PRIVATE_TRANSACTION_URI)));
    }
}
