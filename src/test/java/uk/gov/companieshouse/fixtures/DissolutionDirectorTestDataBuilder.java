package uk.gov.companieshouse.fixtures;

import uk.gov.companieshouse.api.model.common.DateOfBirth;
import uk.gov.companieshouse.model.db.dissolution.DissolutionDirector;
import uk.gov.companieshouse.model.db.dissolution.DirectorApproval;

public class DissolutionDirectorTestDataBuilder {

    private String officerId = "abc123";
    private String name = "DOE, John James";
    private String email = "john@doe.com";
    private String onBehalfName = null;
    private DirectorApproval directorApproval = null;
    private DateOfBirth dateOfBirth = null;

    public static DissolutionDirectorTestDataBuilder aDissolutionDirector() {
        return new DissolutionDirectorTestDataBuilder();
    }

    public DissolutionDirectorTestDataBuilder withOfficerId(String officerId) {
        this.officerId = officerId;
        return this;
    }

    public DissolutionDirectorTestDataBuilder withName(String name) {
        this.name = name;
        return this;
    }

    public DissolutionDirectorTestDataBuilder withEmail(String email) {
        this.email = email;
        return this;
    }

    public DissolutionDirectorTestDataBuilder withOnBehalfName(String onBehalfName) {
        this.onBehalfName = onBehalfName;
        return this;
    }

    public DissolutionDirectorTestDataBuilder withDirectorApproval(DirectorApproval directorApproval) {
        this.directorApproval = directorApproval;
        return this;
    }

    public DissolutionDirectorTestDataBuilder withDirectorApproval(DirectorApprovalTestDataBuilder directorApprovalBuilder) {
        return withDirectorApproval(directorApprovalBuilder.build());
    }

    public DissolutionDirectorTestDataBuilder withDateOfBirth(DateOfBirth dateOfBirth) {
        this.dateOfBirth = dateOfBirth;
        return this;
    }

    public DissolutionDirector build() {
        final DissolutionDirector director = new DissolutionDirector();
        director.setOfficerId(officerId);
        director.setName(name);
        director.setEmail(email);
        director.setOnBehalfName(onBehalfName);
        director.setDirectorApproval(directorApproval);
        director.setDateOfBirth(dateOfBirth);
        return director;
    }
}

