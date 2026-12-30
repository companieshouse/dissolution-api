package uk.gov.companieshouse.model.db.dissolution;

import org.springframework.data.mongodb.core.mapping.Field;
import uk.gov.companieshouse.api.model.common.DateOfBirth;

import java.util.Objects;

public class DissolutionDirector {

    @Field("officer_id")
    private String officerId;

    private String name;

    private String email;

    @Field("on_behalf_name")
    private String onBehalfName;

    private DirectorApproval approval;

    @Field("date_of_birth")
    private DateOfBirth dateOfBirth;

    public String getOfficerId() {
        return officerId;
    }

    public void setOfficerId(String officerId) {
        this.officerId = officerId;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }

    public String getOnBehalfName() {
        return onBehalfName;
    }

    public void setOnBehalfName(String onBehalfName) {
        this.onBehalfName = onBehalfName;
    }

    @SuppressWarnings("BooleanMethodIsAlwaysInverted")
    public boolean hasDirectorApproval() {
        return approval != null;
    }

    public DirectorApproval getDirectorApproval() {
        return approval;
    }

    public void setDirectorApproval(DirectorApproval approval) {
        this.approval = approval;
    }

    public DateOfBirth getDateOfBirth() { return dateOfBirth; }

    public void setDateOfBirth(DateOfBirth dateOfBirth) { this.dateOfBirth = dateOfBirth; }

    public boolean hasDetailsChanged(String email, String onBehalfName) {
        final var trimmedEmail = email != null ? email.trim().toLowerCase() : null;
        return !Objects.equals(this.email, trimmedEmail) || !Objects.equals(this.onBehalfName, onBehalfName);
    }
}
