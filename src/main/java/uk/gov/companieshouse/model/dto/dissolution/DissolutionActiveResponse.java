package uk.gov.companieshouse.model.dto.dissolution;

import com.fasterxml.jackson.annotation.JsonProperty;

public class DissolutionActiveResponse {

    @JsonProperty("is_dissolution_active")
    private boolean dissolutionActive;

    public DissolutionActiveResponse() {
    }

    public DissolutionActiveResponse(boolean dissolutionActive) {
        this.dissolutionActive = dissolutionActive;
    }

    public boolean isDissolutionActive() {
        return dissolutionActive;
    }

    public void setDissolutionActive(boolean dissolutionActive) {
        this.dissolutionActive = dissolutionActive;
    }
}
