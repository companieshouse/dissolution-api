package uk.gov.companieshouse.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import uk.gov.companieshouse.model.dto.dissolution.DissolutionActiveResponse;
import uk.gov.companieshouse.service.dissolution.DissolutionActiveService;

@RestController
@RequestMapping("/dissolution-request/{company-number}/dissolution-active")
public class DissolutionActiveController {

    private final DissolutionActiveService dissolutionActiveService;

    public DissolutionActiveController(DissolutionActiveService dissolutionActiveService) {
        this.dissolutionActiveService = dissolutionActiveService;
    }

    @Operation(summary = "Check whether a dissolution is already active for a company in CHIPS", tags = "Dissolution")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Dissolution active status returned"),
            @ApiResponse(responseCode = "503", description = "Oracle query service unavailable")
    })
    @GetMapping
    @ResponseStatus(HttpStatus.OK)
    public DissolutionActiveResponse isDissolutionActive(
            @PathVariable("company-number") final String companyNumber) {
        return new DissolutionActiveResponse(dissolutionActiveService.isDissolutionActive(companyNumber));
    }
}
