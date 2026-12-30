package uk.gov.companieshouse.integration;

import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.verify;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import uk.gov.companieshouse.api.model.transaction.TransactionStatus;
import uk.gov.companieshouse.model.db.dissolution.Dissolution;
import uk.gov.companieshouse.model.db.dissolution.DissolutionDirector;
import uk.gov.companieshouse.model.enums.DissolutionStatus;

class InitiateDissolutionIT extends AbstractDissolutionIT {

    @Test
    @DisplayName("returns 204, moves the draft to pending, emails each signatory and persists their date of birth from their officer record")
    void returns204AndNotifiesSignatories() {
        stubEmailApi();
        insertDissolution(DissolutionStatus.DRAFT, aDissolution());
        stubTransaction(openTransaction());
        stubOfficers();

        authorisedPost(INITIATION_PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .body(initiationBody(Map.of("officer_id", OFFICER_ONE, "email", OFFICER_ONE_EMAIL),
                        Map.of("officer_id", OFFICER_TWO, "email", OFFICER_TWO_EMAIL)))
                .exchange()
                .expectStatus().isNoContent();

        final Dissolution stored = findOnlyDissolution();
        assertThat(stored.getStatus()).isEqualTo(DissolutionStatus.PENDING);
        assertThat(stored.getData().getDirectors())
                .extracting(DissolutionDirector::getOfficerId, DissolutionDirector::getEmail,
                        director -> director.getDateOfBirth().getMonth(), director -> director.getDateOfBirth().getYear())
                .containsExactlyInAnyOrder(
                        tuple(OFFICER_ONE, OFFICER_ONE_EMAIL, OFFICER_ONE_DOB_MONTH, OFFICER_ONE_DOB_YEAR),
                        tuple(OFFICER_TWO, OFFICER_TWO_EMAIL, OFFICER_TWO_DOB_MONTH, OFFICER_TWO_DOB_YEAR));
        verify(1, postRequestedFor(urlEqualTo(SEND_EMAIL_URI))
                .withRequestBody(matchingJsonPath("$.email_address", equalTo(OFFICER_ONE_EMAIL))));
        verify(1, postRequestedFor(urlEqualTo(SEND_EMAIL_URI))
                .withRequestBody(matchingJsonPath("$.email_address", equalTo(OFFICER_TWO_EMAIL))));
    }

    @Test
    @DisplayName("returns 400 and leaves the draft untouched when a selected director is not an officer")
    void returns400WhenSelectedDirectorIsNotAnOfficer() {
        insertDissolution(DissolutionStatus.DRAFT, aDissolution());
        stubTransaction(openTransaction());
        stubOfficers();

        authorisedPost(INITIATION_PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .body(initiationBody(Map.of("officer_id", UNKNOWN_OFFICER_ID, "email", UNKNOWN_OFFICER_EMAIL)))
                .exchange()
                .expectStatus().isBadRequest();

        assertThat(findOnlyDissolution().getStatus()).isEqualTo(DissolutionStatus.DRAFT);
        verify(0, postRequestedFor(urlEqualTo(SEND_EMAIL_URI)));
    }

    @Test
    @DisplayName("returns 404 when the user has no draft dissolution")
    void returns404WhenNoDraft() {
        stubTransaction(openTransaction());

        authorisedPost(INITIATION_PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .body(initiationBody(Map.of("officer_id", OFFICER_ONE, "email", OFFICER_ONE_EMAIL)))
                .exchange()
                .expectStatus().isNotFound();

        verify(0, postRequestedFor(urlEqualTo(SEND_EMAIL_URI)));
    }

    @Test
    @DisplayName("returns 409 when a pending dissolution already exists for the company")
    void returns409WhenPendingDissolutionExists() {
        insertDissolution(DissolutionStatus.PENDING, aDissolution());
        stubTransaction(openTransaction());

        authorisedPost(INITIATION_PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .body(initiationBody(Map.of("officer_id", OFFICER_ONE, "email", OFFICER_ONE_EMAIL)))
                .exchange()
                .expectStatus().isEqualTo(409);

        verify(0, postRequestedFor(urlEqualTo(SEND_EMAIL_URI)));
    }

    @Test
    @DisplayName("returns 422 when no directors are provided")
    void returns422WhenNoDirectors() {
        insertDissolution(DissolutionStatus.DRAFT, aDissolution());
        stubTransaction(openTransaction());

        authorisedPost(INITIATION_PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .body(initiationBody())
                .exchange()
                .expectStatus().isEqualTo(422)
                .expectBody()
                .jsonPath("$.directors").isEqualTo("At least 1 director must be provided");

        assertThat(findOnlyDissolution().getStatus()).isEqualTo(DissolutionStatus.DRAFT);
    }

    @Test
    @DisplayName("returns 409 when the transaction is not open")
    void returns409WhenTransactionNotOpen() {
        insertDissolution(DissolutionStatus.DRAFT, aDissolution());
        stubTransaction(transaction(TransactionStatus.CLOSED));
        stubOfficers();

        authorisedPost(INITIATION_PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .body(initiationBody(Map.of("officer_id", OFFICER_ONE, "email", OFFICER_ONE_EMAIL)))
                .exchange()
                .expectStatus().isEqualTo(409);

        assertThat(findOnlyDissolution().getStatus()).isEqualTo(DissolutionStatus.DRAFT);
        verify(0, postRequestedFor(urlEqualTo(SEND_EMAIL_URI)));
    }

    @Test
    @DisplayName("returns 409 when the transaction belongs to a different company")
    void returns409WhenTransactionBelongsToDifferentCompany() {
        insertDissolution(DissolutionStatus.DRAFT, aDissolution());
        stubTransaction(transaction(TransactionStatus.OPEN, OTHER_COMPANY_NUMBER));
        stubOfficers();

        authorisedPost(INITIATION_PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .body(initiationBody(Map.of("officer_id", OFFICER_ONE, "email", OFFICER_ONE_EMAIL)))
                .exchange()
                .expectStatus().isEqualTo(409);

        assertThat(findOnlyDissolution().getStatus()).isEqualTo(DissolutionStatus.DRAFT);
        verify(0, postRequestedFor(urlEqualTo(SEND_EMAIL_URI)));
    }

    @Test
    @DisplayName("returns 400 when the transaction is not linked to the dissolution")
    void returns400WhenTransactionNotLinked() {
        insertDissolution(DissolutionStatus.DRAFT, aDissolution());
        stubTransaction(unlinkedOpenTransaction());
        stubOfficers();

        authorisedPost(INITIATION_PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .body(initiationBody(Map.of("officer_id", OFFICER_ONE, "email", OFFICER_ONE_EMAIL)))
                .exchange()
                .expectStatus().isBadRequest();

        assertThat(findOnlyDissolution().getStatus()).isEqualTo(DissolutionStatus.DRAFT);
        verify(0, postRequestedFor(urlEqualTo(SEND_EMAIL_URI)));
    }
}