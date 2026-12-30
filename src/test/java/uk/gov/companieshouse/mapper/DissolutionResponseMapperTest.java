package uk.gov.companieshouse.mapper;

import org.junit.jupiter.api.Test;
import uk.gov.companieshouse.api.model.common.DateOfBirth;
import uk.gov.companieshouse.api.model.transaction.Transaction;
import uk.gov.companieshouse.api.model.transaction.TransactionStatus;
import uk.gov.companieshouse.fixtures.DissolutionFixtures;
import uk.gov.companieshouse.fixtures.DissolutionTestDataBuilder;
import uk.gov.companieshouse.fixtures.PaymentFixtures;
import uk.gov.companieshouse.fixtures.TransactionTestDataBuilder;
import uk.gov.companieshouse.model.db.dissolution.Dissolution;
import uk.gov.companieshouse.model.db.dissolution.DissolutionCertificate;
import uk.gov.companieshouse.model.db.dissolution.DissolutionDirector;
import uk.gov.companieshouse.model.db.payment.PaymentInformation;
import uk.gov.companieshouse.model.dto.dissolution.DissolutionCreateDraftResponse;
import uk.gov.companieshouse.model.dto.dissolution.DissolutionCreateResponse;
import uk.gov.companieshouse.model.dto.dissolution.DissolutionGetResponse;
import uk.gov.companieshouse.model.dto.dissolution.DissolutionLinks;
import uk.gov.companieshouse.model.dto.dissolution.DissolutionPatchResponse;
import uk.gov.companieshouse.model.enums.ApplicationStatus;
import uk.gov.companieshouse.model.enums.ApplicationType;
import uk.gov.companieshouse.model.enums.DissolutionStatus;
import uk.gov.companieshouse.model.enums.PaymentMethod;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static uk.gov.companieshouse.fixtures.DissolutionDirectorTestDataBuilder.aDissolutionDirector;
import static uk.gov.companieshouse.fixtures.DissolutionFixtures.generateDissolutionCertificate;
import static uk.gov.companieshouse.fixtures.TransactionFixtures.TRANSACTION_ID;
import static uk.gov.companieshouse.model.Constants.DISSOLUTION_BASE_URI_PATTERN;
import static uk.gov.companieshouse.model.Constants.DISSOLUTION_KIND;

class DissolutionResponseMapperTest {

    private static final String DISSOLUTION_ID = "abcd1234";
    private static final String COMPANY_NUMBER = "12345678";
    private static final String COMPANY_NAME = "Example Name";
    private static final String ETAG = "ETag123";
    private static final ApplicationStatus STATUS = ApplicationStatus.PAID;
    private static final ApplicationType TYPE = ApplicationType.DS01;
    private static final String REFERENCE = "reference123";
    private static final LocalDateTime CREATED_AT = LocalDateTime.now();
    private static final String EMAIL = "user@email.com";

    private final DissolutionResponseMapper mapper = new DissolutionResponseMapper();

    @Test
    void mapToDissolutionCreateResponse_mapsDissolutionReference() {
        final Dissolution dissolution = DissolutionFixtures.generateDissolution();
        dissolution.getData().getApplication().setReference("ABC123");

        final DissolutionCreateResponse result = mapper.mapToDissolutionCreateResponse(dissolution);

        assertEquals("ABC123", result.getApplicationReferenceNumber());
    }

    @Test
    void mapToDissolutionCreateResponse_generatesLinks() {
        final Dissolution dissolution = DissolutionFixtures.generateDissolution();
        dissolution.getCompany().setNumber("12345678");
        dissolution.getData().getApplication().setReference("ABC123");

        final DissolutionCreateResponse result = mapper.mapToDissolutionCreateResponse(dissolution);

        assertEquals("/dissolution-request/12345678", result.getLinks().getSelf());
        assertEquals("/dissolution-request/ABC123/payment", result.getLinks().getPayment());
    }

    @Test
    void mapToDissolutionGetResponse_mapsToGetResponse() {
        final Dissolution dissolution = DissolutionFixtures.generateDissolution();

        dissolution.getCompany().setName(COMPANY_NAME);
        dissolution.getCompany().setNumber(COMPANY_NUMBER);

        dissolution.getData().setETag(ETAG);
        dissolution.getData().getApplication().setReference(REFERENCE);
        dissolution.getData().getApplication().setStatus(STATUS);
        dissolution.getData().getApplication().setType(TYPE);

        dissolution.getCreatedBy().setEmail(EMAIL);
        dissolution.getCreatedBy().setDateTime(CREATED_AT);

        final DissolutionGetResponse result = mapper.mapToDissolutionGetResponse(dissolution);

        assertEquals(ETAG, result.getETag());
        assertEquals(DISSOLUTION_KIND, result.getKind());
        assertEquals("/dissolution-request/12345678", result.getLinks().getSelf());
        assertEquals("/dissolution-request/reference123/payment", result.getLinks().getPayment());
        assertEquals(STATUS, result.getApplicationStatus());
        assertEquals(REFERENCE, result.getApplicationReference());
        assertEquals(TYPE, result.getApplicationType());
        assertEquals(COMPANY_NAME, result.getCompanyName());
        assertEquals(COMPANY_NUMBER, result.getCompanyNumber());
        assertEquals(Timestamp.valueOf(CREATED_AT), result.getCreatedAt());
        assertEquals(EMAIL, result.getCreatedBy());
    }

    @Test
    void mapToDissolutionGetResponse_mapsDirectorInDissolutionToDissolutionGetDirectors() {
        final Dissolution dissolution = DissolutionFixtures.generateDissolution();

        final DateOfBirth dateOfBirth1 = new DateOfBirth();
        dateOfBirth1.setMonth(3L);
        dateOfBirth1.setYear(1975L);

        final DissolutionDirector director1 = aDissolutionDirector()
                .withOfficerId("abc123")
                .withName("Director who will sign themselves")
                .withEmail("director@mail.com")
                .withOnBehalfName(null)
                .withDirectorApproval(DissolutionFixtures.generateDirectorApproval())
                .withDateOfBirth(dateOfBirth1)
                .build();
        final Timestamp expectedTimestamp1 = Timestamp.valueOf(director1.getDirectorApproval().getDateTime());

        final DateOfBirth dateOfBirth2 = new DateOfBirth();
        dateOfBirth2.setMonth(7L);
        dateOfBirth2.setYear(1982L);

        final DissolutionDirector director2 = aDissolutionDirector()
                .withOfficerId("def456")
                .withName("Director who will let someone sign on behalf of them")
                .withEmail("accountant@mail.com")
                .withOnBehalfName("Mr Accountant")
                .withDirectorApproval(DissolutionFixtures.generateDirectorApproval())
                .withDateOfBirth(dateOfBirth2)
                .build();
        final Timestamp expectedTimestamp2 = Timestamp.valueOf(director2.getDirectorApproval().getDateTime());

        dissolution.getData().setDirectors(Arrays.asList(director1, director2));

        final DissolutionGetResponse result = mapper.mapToDissolutionGetResponse(dissolution);

        assertEquals("abc123", result.getDirectors().getFirst().getOfficerId());
        assertEquals("Director who will sign themselves", result.getDirectors().getFirst().getName());
        assertEquals("director@mail.com", result.getDirectors().getFirst().getEmail());
        assertNull(result.getDirectors().getFirst().getOnBehalfName());
        assertNotNull(result.getDirectors().get(0).getApprovedAt());
        assertEquals(expectedTimestamp1, result.getDirectors().get(0).getApprovedAt());
        assertEquals(dateOfBirth1, result.getDirectors().get(0).getDateOfBirth());

        assertEquals("def456", result.getDirectors().get(1).getOfficerId());
        assertEquals("Director who will let someone sign on behalf of them", result.getDirectors().get(1).getName());
        assertEquals("accountant@mail.com", result.getDirectors().get(1).getEmail());
        assertEquals("Mr Accountant", result.getDirectors().get(1).getOnBehalfName());
        assertNotNull(result.getDirectors().get(1).getApprovedAt());
        assertEquals(expectedTimestamp2, result.getDirectors().get(1).getApprovedAt());
        assertEquals(dateOfBirth2, result.getDirectors().get(1).getDateOfBirth());

        assertEquals(2, result.getDirectors().size());
    }

    @Test
    void mapToDissolutionGetResponse_setsCertificateFields_ifCertificateIsAvailable() {
        final Dissolution dissolution = DissolutionFixtures.generateDissolution();

        final DissolutionCertificate certificate = generateDissolutionCertificate();
        certificate.setBucket("some-bucket");
        certificate.setKey("some-key");

        dissolution.setCertificate(certificate);

        final DissolutionGetResponse result = mapper.mapToDissolutionGetResponse(dissolution);

        assertEquals("some-bucket", result.getCertificateBucket());
        assertEquals("some-key", result.getCertificateKey());
    }

    @Test
    void mapToDissolutionGetResponse_doesNotSetCertificateFields_ifCertificateIsNotAvailable() {
        final Dissolution dissolution = DissolutionFixtures.generateDissolution();
        dissolution.setCertificate(null);

        final DissolutionGetResponse result = mapper.mapToDissolutionGetResponse(dissolution);

        assertNull(result.getCertificateBucket());
        assertNull(result.getCertificateKey());
    }

    @Test
    void mapToDissolutionGetResponse_setsPaymentMethod_ifPaymentInformationIsAvailable() {
        final Dissolution dissolution = DissolutionFixtures.generateDissolution();
        final PaymentInformation paymentInformation = PaymentFixtures.generatePaymentInformation();
        paymentInformation.setMethod(PaymentMethod.ACCOUNT);
        dissolution.setPaymentInformation(paymentInformation);

        final DissolutionGetResponse result = mapper.mapToDissolutionGetResponse(dissolution);

        assertEquals(PaymentMethod.ACCOUNT, result.getPaymentMethod());
    }

    @Test
    void mapToDissolutionGetResponse_doesNotSetPaymentFields_ifPaymentInformationIsNull() {
        final Dissolution dissolution = DissolutionFixtures.generateDissolution();
        dissolution.setPaymentInformation(null);

        final DissolutionGetResponse result = mapper.mapToDissolutionGetResponse(dissolution);

        assertNull(result.getPaymentMethod());
        assertNull(result.getPaymentReference());
    }

    @Test
    void mapToDissolutionPatchResponse_mapsCompanyNumberAndReferenceToDissolutionLinks() {
        final Dissolution dissolution = DissolutionFixtures.generateDissolution();

        dissolution.getCompany().setNumber(COMPANY_NUMBER);
        dissolution.getData().getApplication().setReference(REFERENCE);

        final DissolutionPatchResponse result = mapper.mapToDissolutionPatchResponse(dissolution);

        final DissolutionLinks links = result.getLinks();

        assertEquals(String.format("/dissolution-request/%s", COMPANY_NUMBER), links.getSelf());
        assertEquals(String.format("/dissolution-request/%s/payment", REFERENCE), links.getPayment());
    }

    @Test
    void mapToDissolutionGetResponse_setsTransactionIdAndStatus_ifTransactionIdExists() {
        final Dissolution dissolution = DissolutionTestDataBuilder.aDissolution().withTransactionId(TRANSACTION_ID).withStatus(DissolutionStatus.DRAFT).build();
        final DissolutionGetResponse result = mapper.mapToDissolutionGetResponse(dissolution);

        assertEquals(TRANSACTION_ID, result.getTransactionId());
        assertEquals(DissolutionStatus.DRAFT, result.getDissolutionStatus());
    }

    @Test
    void mapToDissolutionGetResponse_doesNotSetTransactionIdAndStatus_ifTransactionIdDoesNotExist() {
        final Dissolution dissolution = DissolutionFixtures.generateDissolution();
        final DissolutionGetResponse result = mapper.mapToDissolutionGetResponse(dissolution);

        assertNull(result.getTransactionId());
        assertNull(result.getDissolutionStatus());
    }

    @Test
    void mapToDissolutionCreateDraftResponse_mapsDissolutionAndTransaction() {
        final Transaction transaction = TransactionTestDataBuilder.aTransaction().withStatus(TransactionStatus.OPEN).build();
        final String expectedSelfLink = String.format(DISSOLUTION_BASE_URI_PATTERN, COMPANY_NUMBER, transaction.getId());
        transaction.setCompanyNumber(COMPANY_NUMBER);

        final Dissolution dissolution = DissolutionTestDataBuilder
                .aDissolution()
                .withId(DISSOLUTION_ID)
                .withTransactionId(transaction.getId())
                .withStatus(DissolutionStatus.DRAFT)
                .build();

        final DissolutionCreateDraftResponse result = mapper.mapToDissolutionCreateDraftResponse(transaction, dissolution);
        final DissolutionLinks links = result.getLinks();

        assertEquals(DISSOLUTION_ID, result.getDissolutionId());
        assertEquals(expectedSelfLink, links.getSelf());
        assertNull(links.getPayment());
    }
}
