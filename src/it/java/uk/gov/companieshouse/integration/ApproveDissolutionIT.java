package uk.gov.companieshouse.integration;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.verify;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import uk.gov.companieshouse.api.model.transaction.TransactionStatus;
import uk.gov.companieshouse.fixtures.DirectorApprovalTestDataBuilder;
import uk.gov.companieshouse.model.db.dissolution.Dissolution;
import uk.gov.companieshouse.model.db.dissolution.DissolutionDirector;
import uk.gov.companieshouse.model.enums.DissolutionStatus;

class ApproveDissolutionIT extends AbstractDissolutionIT {

    private static final String DOCUMENT_RENDER_URI = "/document-render/store";

    @Test
    @DisplayName("returns 204 and records the approval while other signatories are outstanding")
    void returns204AndRecordsDirectorApproval() {
        insertDissolution(DissolutionStatus.PENDING, aDissolution());
        stubTransaction(openTransaction());

        authorisedPatch(APPROVE_PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .body(approvalBody(OFFICER_ONE))
                .exchange()
                .expectStatus().isNoContent();

        final Dissolution stored = findOnlyDissolution();
        assertThat(stored.getStatus()).isEqualTo(DissolutionStatus.PENDING);
        assertThat(findSignatory(stored, OFFICER_ONE).hasDirectorApproval()).isTrue();
        assertThat(findSignatory(stored, OFFICER_TWO).hasDirectorApproval()).isFalse();
        verify(0, postRequestedFor(urlEqualTo(DOCUMENT_RENDER_URI)));
        verify(0, postRequestedFor(urlEqualTo(SEND_EMAIL_URI)));
    }

    @Test
    @DisplayName("returns 204, submits the dissolution and generates a certificate on final approval")
    void returns204AndSubmitsOnFinalApproval() {
        stubEmailApi();
        insertDissolution(DissolutionStatus.PENDING, aDissolution().withDirectors(
                signatory(OFFICER_ONE, OFFICER_ONE_EMAIL).withDirectorApproval(DirectorApprovalTestDataBuilder.aDirectorApproval()),
                signatory(OFFICER_TWO, OFFICER_TWO_EMAIL)));
        stubTransaction(openTransaction());
        stubFor(post(DOCUMENT_RENDER_URI).willReturn(aResponse()
                .withStatus(201)
                .withHeader("Location", "s3://some-pdf-bucket/certificate.pdf")));

        authorisedPatch(APPROVE_PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .body(approvalBody(OFFICER_TWO))
                .exchange()
                .expectStatus().isNoContent();

        final Dissolution stored = findOnlyDissolution();
        assertThat(stored.getStatus()).isEqualTo(DissolutionStatus.SUBMITTED);
        assertThat(findSignatory(stored, OFFICER_TWO).hasDirectorApproval()).isTrue();
        assertThat(stored.getCertificate()).isNotNull();
        verify(1, postRequestedFor(urlEqualTo(DOCUMENT_RENDER_URI)));
    }

    @Test
    @DisplayName("returns 404 when there is no pending dissolution")
    void returns404WhenNoPendingDissolution() {
        stubTransaction(openTransaction());

        authorisedPatch(APPROVE_PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .body(approvalBody(OFFICER_ONE))
                .exchange()
                .expectStatus().isNotFound();
    }

    @Test
    @DisplayName("returns 400 when the officer is not a signatory")
    void returns400WhenOfficerNotSignatory() {
        insertDissolution(DissolutionStatus.PENDING, aDissolution());
        stubTransaction(openTransaction());

        authorisedPatch(APPROVE_PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .body(approvalBody(UNKNOWN_OFFICER_ID))
                .exchange()
                .expectStatus().isBadRequest();

        assertThat(findOnlyDissolution().getData().getDirectors())
                .noneMatch(DissolutionDirector::hasDirectorApproval);
    }

    @Test
    @DisplayName("returns 409 when the transaction is not open")
    void returns409WhenTransactionNotOpen() {
        insertDissolution(DissolutionStatus.PENDING, aDissolution());
        stubTransaction(transaction(TransactionStatus.CLOSED));

        authorisedPatch(APPROVE_PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .body(approvalBody(OFFICER_ONE))
                .exchange()
                .expectStatus().isEqualTo(409);

        assertThat(findSignatory(findOnlyDissolution(), OFFICER_ONE).hasDirectorApproval()).isFalse();
    }

    @Test
    @DisplayName("returns 422 with field errors when the body is invalid")
    void returns422WhenBodyInvalid() {
        insertDissolution(DissolutionStatus.PENDING, aDissolution());
        stubTransaction(openTransaction());

        authorisedPatch(APPROVE_PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("officer_id", "", "has_approved", false))
                .exchange()
                .expectStatus().isEqualTo(422)
                .expectBody()
                .jsonPath("$.officerId").exists()
                .jsonPath("$.hasApproved").exists()
                .jsonPath("$.ipAddress").exists();

        assertThat(findSignatory(findOnlyDissolution(), OFFICER_ONE).hasDirectorApproval()).isFalse();
    }

    @Test
    @DisplayName("returns 409 when the transaction belongs to a different company")
    void returns409WhenTransactionBelongsToDifferentCompany() {
        insertDissolution(DissolutionStatus.PENDING, aDissolution());
        stubTransaction(transaction(TransactionStatus.OPEN, OTHER_COMPANY_NUMBER));

        authorisedPatch(APPROVE_PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .body(approvalBody(OFFICER_ONE))
                .exchange()
                .expectStatus().isEqualTo(409);

        assertThat(findSignatory(findOnlyDissolution(), OFFICER_ONE).hasDirectorApproval()).isFalse();
    }

    @Test
    @DisplayName("returns 400 when the transaction is not linked to the dissolution")
    void returns400WhenTransactionNotLinked() {
        insertDissolution(DissolutionStatus.PENDING, aDissolution());
        stubTransaction(unlinkedOpenTransaction());

        authorisedPatch(APPROVE_PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .body(approvalBody(OFFICER_ONE))
                .exchange()
                .expectStatus().isBadRequest();

        assertThat(findSignatory(findOnlyDissolution(), OFFICER_ONE).hasDirectorApproval()).isFalse();
    }
}
