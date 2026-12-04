package uk.gov.companieshouse.mapper.filing;

import org.assertj.core.api.InstanceOfAssertFactories;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import uk.gov.companieshouse.exception.FilingDataMapperException;
import uk.gov.companieshouse.fixtures.DissolutionFixtures;
import uk.gov.companieshouse.fixtures.PaymentFixtures;

import java.time.LocalDateTime;
import java.time.Month;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.as;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static uk.gov.companieshouse.fixtures.DirectorApprovalTestDataBuilder.aDirectorApproval;
import static uk.gov.companieshouse.fixtures.DissolutionDirectorTestDataBuilder.aDissolutionDirector;
import static uk.gov.companieshouse.fixtures.DissolutionTestDataBuilder.aDissolution;

@ExtendWith(MockitoExtension.class)
class FilingDataMapperTest {

    private static final DateTimeFormatter DATE_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final String DISSOLUTION_ID = "12345678";
    private static final String PAYMENT_REFERENCE = "somePaymentRef";
    private static final String ACCOUNT_NUMBER = "222222";
    private static final String APPLICANT_FORENAME = "John";
    private static final String APPLICANT_SURNAME = "DOE";
    private static final String APPLICANT_USER_ID = "user123";
    private static final String APPLICANT_EMAIL = "foo@example.com";
    private static final String APPLICANT_OFFICER_ID = "abc123";
    private static final String ON_BEHALF_NAME = "on behalf name";
    private static final String IP_ADDRESS = "192.168.0.2";
    private static final String OTHER_OFFICER_FORENAME = "Jane";
    private static final String OTHER_OFFICER_SURNAME = "DOE";
    private static final String OTHER_OFFICER_USER_ID = "user456";
    private static final String OTHER_OFFICER_EMAIL = "bar@example.com";
    private static final String OTHER_OFFICER_OFFICER_ID = "xyz789";

    private static final FilingPaymentData CARD_PAYMENT = PaymentFixtures.generateCardPaymentData(PAYMENT_REFERENCE);
    private static final FilingPaymentData ACCOUNT_PAYMENT = PaymentFixtures.generateAccountPaymentData(ACCOUNT_NUMBER);

    private ObjectMapper objectMapper;

    private FilingDataMapper mapper;

    @BeforeEach
    void setup() {
        objectMapper = new ObjectMapper();
        mapper = new FilingDataMapper(objectMapper);
    }

    @Test
    @SuppressWarnings("unchecked")
    void when_mapping_a_dissolution_paid_by_card_then_filing_data_is_mapped_correctly() {
        var approvedAt = LocalDateTime.of(2026, Month.OCTOBER, 20, 0, 0);

        var signatory = aDissolutionDirector()
                .withName(APPLICANT_SURNAME + ", " + APPLICANT_FORENAME)
                .withEmail(APPLICANT_EMAIL)
                .withOfficerId(APPLICANT_OFFICER_ID)
                .withOnBehalfName(null)
                .withDirectorApproval(
                        aDirectorApproval()
                                .withIpAddress(IP_ADDRESS)
                                .withUserId(APPLICANT_USER_ID)
                                .withDateTime(approvedAt)).build();

        var dissolution = aDissolution().withId(DISSOLUTION_ID).withDirectors(List.of(signatory)).build();
        dissolution.setCertificate(DissolutionFixtures.generateDissolutionCertificate());

        var expectedCompany = dissolution.getCompany();
        var expectedSignDate = dissolution.getCreatedBy().getDateTime().format(DATE_FORMATTER);
        var expectedAttachmentUri = String.format("s3://%s/%s",
                dissolution.getCertificate().getBucket(), dissolution.getCertificate().getKey());

        final Map<String, Object> result = mapper.mapToFilingData(dissolution, CARD_PAYMENT);

        assertThat(result)
                .containsEntry("company_name", expectedCompany.getName())
                .containsEntry("company_number", expectedCompany.getNumber())
                .containsEntry("payment_reference", PAYMENT_REFERENCE)
                .containsEntry("payment_method", PaymentFixtures.CREDIT_CARD_PAYMENT_METHOD)
                .doesNotContainKey("account_number")
                .containsEntry("sign_date", expectedSignDate);

        List<Map<String, Object>> officers = (List<Map<String, Object>>) result.get("officers");
        assertThat(officers).hasSize(1);

        assertThat(officers.getFirst())
                .containsEntry("email", APPLICANT_EMAIL)
                .doesNotContainKey("on_behalf_name")
                .containsEntry("sign_date", approvedAt.format(DATE_FORMATTER))
                .containsEntry("ip_address", IP_ADDRESS)
                .containsEntry("user_id", APPLICANT_USER_ID)
                .extractingByKey("person_name", as(InstanceOfAssertFactories.MAP))
                .containsEntry("forename", APPLICANT_FORENAME)
                .containsEntry("surname", APPLICANT_SURNAME);

        List<Map<String, Object>> links = (List<Map<String, Object>>) result.get("links");
        assertThat(links).hasSize(1);

        assertThat(links.getFirst())
                .containsEntry("rel", "dissolution")
                .containsEntry("href", expectedAttachmentUri)
                .containsEntry("mimetype", "application/pdf");
    }

    @Test
    @SuppressWarnings("unchecked")
    void when_officer_is_signing_on_behalf_then_on_behalf_name_is_included() {
        var approvedAt = LocalDateTime.of(2026, Month.OCTOBER, 20, 0, 0);

        var signatory = aDissolutionDirector()
                .withName(APPLICANT_SURNAME + ", " + APPLICANT_FORENAME)
                .withEmail(APPLICANT_EMAIL)
                .withOfficerId(APPLICANT_OFFICER_ID)
                .withOnBehalfName(ON_BEHALF_NAME)
                .withDirectorApproval(
                        aDirectorApproval()
                                .withIpAddress(IP_ADDRESS)
                                .withUserId(APPLICANT_USER_ID)
                                .withDateTime(approvedAt)).build();

        var dissolution = aDissolution().withId(DISSOLUTION_ID).withDirectors(List.of(signatory)).build();
        dissolution.setCertificate(DissolutionFixtures.generateDissolutionCertificate());

        final Map<String, Object> result = mapper.mapToFilingData(dissolution, CARD_PAYMENT);

        List<Map<String, Object>> officers = (List<Map<String, Object>>) result.get("officers");
        assertThat(officers).hasSize(1);

        assertThat(officers.getFirst())
                .containsEntry("email", APPLICANT_EMAIL)
                .containsEntry("on_behalf_name", ON_BEHALF_NAME)
                .containsEntry("sign_date", approvedAt.format(DATE_FORMATTER))
                .containsEntry("ip_address", IP_ADDRESS)
                .containsEntry("user_id", APPLICANT_USER_ID)
                .extractingByKey("person_name", as(InstanceOfAssertFactories.MAP))
                .containsEntry("forename", APPLICANT_FORENAME)
                .containsEntry("surname", APPLICANT_SURNAME);
    }

    @Test
    @SuppressWarnings("unchecked")
    void when_there_are_multiple_signatories_then_all_signatories_are_mapped_correctly() {
        var applicantApprovedAt = LocalDateTime.of(2026, Month.OCTOBER, 20, 0, 0);
        var otherOfficerApprovedAt = LocalDateTime.of(2026, Month.NOVEMBER, 21, 2, 3);

        var firstSignatory = aDissolutionDirector()
                .withName(APPLICANT_SURNAME + ", " + APPLICANT_FORENAME)
                .withEmail(APPLICANT_EMAIL)
                .withOfficerId(APPLICANT_OFFICER_ID)
                .withOnBehalfName(null)
                .withDirectorApproval(
                        aDirectorApproval()
                                .withIpAddress(IP_ADDRESS)
                                .withUserId(APPLICANT_USER_ID)
                                .withDateTime(applicantApprovedAt)).build();

        var secondSignatory = aDissolutionDirector()
                .withName(OTHER_OFFICER_SURNAME + ", " + OTHER_OFFICER_FORENAME)
                .withEmail(OTHER_OFFICER_EMAIL)
                .withOfficerId(OTHER_OFFICER_OFFICER_ID)
                .withOnBehalfName(ON_BEHALF_NAME)
                .withDirectorApproval(
                        aDirectorApproval()
                                .withIpAddress(IP_ADDRESS)
                                .withUserId(OTHER_OFFICER_USER_ID)
                                .withDateTime(otherOfficerApprovedAt)).build();

        var dissolution = aDissolution().withId(DISSOLUTION_ID).withDirectors(List.of(firstSignatory, secondSignatory)).build();
        dissolution.setCertificate(DissolutionFixtures.generateDissolutionCertificate());

        final Map<String, Object> result = mapper.mapToFilingData(dissolution, CARD_PAYMENT);

        List<Map<String, Object>> officers = (List<Map<String, Object>>) result.get("officers");
        assertThat(officers).hasSize(2);

        assertThat(officers.getFirst())
                .containsEntry("email", APPLICANT_EMAIL)
                .doesNotContainKey("on_behalf_name")
                .containsEntry("sign_date", applicantApprovedAt.format(DATE_FORMATTER))
                .containsEntry("ip_address", IP_ADDRESS)
                .containsEntry("user_id", APPLICANT_USER_ID)
                .extractingByKey("person_name", as(InstanceOfAssertFactories.MAP))
                .containsEntry("forename", APPLICANT_FORENAME)
                .containsEntry("surname", APPLICANT_SURNAME);

        assertThat(officers.getLast())
                .containsEntry("email", OTHER_OFFICER_EMAIL)
                .containsEntry("on_behalf_name", ON_BEHALF_NAME)
                .containsEntry("sign_date", otherOfficerApprovedAt.format(DATE_FORMATTER))
                .containsEntry("ip_address", IP_ADDRESS)
                .containsEntry("user_id", OTHER_OFFICER_USER_ID)
                .extractingByKey("person_name", as(InstanceOfAssertFactories.MAP))
                .containsEntry("forename", OTHER_OFFICER_FORENAME)
                .containsEntry("surname", OTHER_OFFICER_SURNAME);
    }

    @Test
    @SuppressWarnings("unchecked")
    void when_name_contains_only_surname_then_forename_is_omitted() {
        var signatory = aDissolutionDirector()
                .withName(APPLICANT_SURNAME)
                .withDirectorApproval(aDirectorApproval()).build();

        var dissolution = aDissolution().withId(DISSOLUTION_ID).withDirectors(List.of(signatory)).build();
        dissolution.setCertificate(DissolutionFixtures.generateDissolutionCertificate());

        final Map<String, Object> result = mapper.mapToFilingData(dissolution, CARD_PAYMENT);

        List<Map<String, Object>> officers = (List<Map<String, Object>>) result.get("officers");
        assertThat(officers).hasSize(1);

        assertThat(officers.getFirst())
                .extractingByKey("person_name", as(InstanceOfAssertFactories.MAP))
                .doesNotContainKey("forename")
                .containsEntry("surname", APPLICANT_SURNAME);
    }

    @Test
    void when_paid_by_account_then_account_number_is_set_and_payment_reference_is_omitted() {
        var dissolution = aDissolution().withId(DISSOLUTION_ID)
                .withOnlyDirector(aDissolutionDirector().withDirectorApproval(aDirectorApproval()))
                .build();
        dissolution.setCertificate(DissolutionFixtures.generateDissolutionCertificate());

        final Map<String, Object> result = mapper.mapToFilingData(dissolution, ACCOUNT_PAYMENT);

        assertThat(result)
                .containsEntry("payment_method", PaymentFixtures.ACCOUNT_PAYMENT_METHOD)
                .containsEntry("account_number", ACCOUNT_NUMBER)
                .doesNotContainKey("payment_reference");
    }

    @Test
    @SuppressWarnings("unchecked")
    void when_conversion_fails_then_filing_data_mapper_exception_is_thrown() {
        var dissolution = aDissolution().withId(DISSOLUTION_ID).withDirectors(aDissolutionDirector().withDirectorApproval(aDirectorApproval())).build();
        dissolution.setCertificate(DissolutionFixtures.generateDissolutionCertificate());
        String expectedErrMsg =
                "Failed to map to filing data for company " + dissolution.getCompany().getNumber()
                        + " with dissolution " + dissolution.getId();

        ObjectMapper mockObjectMapper = mock(ObjectMapper.class);
        when(mockObjectMapper.convertValue(any(), any(TypeReference.class))).thenThrow(
                JacksonException.class);

        mapper = new FilingDataMapper(mockObjectMapper);

        assertThatThrownBy(() -> mapper.mapToFilingData(dissolution, CARD_PAYMENT))
                .isInstanceOf(FilingDataMapperException.class)
                .hasMessage(expectedErrMsg);
    }
}
