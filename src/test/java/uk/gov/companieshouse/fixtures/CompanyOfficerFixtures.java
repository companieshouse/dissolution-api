package uk.gov.companieshouse.fixtures;

import uk.gov.companieshouse.api.model.common.DateOfBirth;
import uk.gov.companieshouse.model.dto.companyofficers.CompanyOfficer;
import uk.gov.companieshouse.model.dto.companyofficers.CompanyOfficerLinks;
import uk.gov.companieshouse.model.dto.companyofficers.CompanyOfficersResponse;
import uk.gov.companieshouse.model.enums.OfficerRole;

import java.util.Collections;

public class CompanyOfficerFixtures {

    public static CompanyOfficersResponse generateCompanyOfficersResponse() {
        final CompanyOfficersResponse response = new CompanyOfficersResponse();

        response.setItems(Collections.singletonList(generateCompanyOfficer()));

        return response;
    }

    public static CompanyOfficer generateCompanyOfficer() {
        final CompanyOfficer officer = new CompanyOfficer();

        officer.setName("John Doe");
        officer.setOfficerRole(OfficerRole.DIRECTOR.getValue());
        officer.setResignedOn(null);
        officer.setLinks(generateCompanyOfficerLinks("123"));
        officer.setDateOfBirth(generateDateOfBirth());

        return officer;
    }

    public static DateOfBirth generateDateOfBirth() {
        final DateOfBirth dateOfBirth = new DateOfBirth();

        dateOfBirth.setMonth(1L);
        dateOfBirth.setYear(1990L);

        return dateOfBirth;
    }

    public static CompanyOfficerLinks generateCompanyOfficerLinks(String officerId) {
        final CompanyOfficerLinks links = new CompanyOfficerLinks();

        links.setOfficer(generateOfficerLinks(officerId));

        return links;
    }

    public static CompanyOfficerLinks.OfficerLinks generateOfficerLinks(String officerId) {
        final CompanyOfficerLinks.OfficerLinks links = new CompanyOfficerLinks.OfficerLinks();

        links.setAppointments(String.format("/officers/%s/appointments", officerId));

        return links;
    }
}
