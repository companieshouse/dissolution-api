package uk.gov.companieshouse.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;

@Configuration
public class EnvironmentConfig {

    @Value("${env.name}")
    private String environmentName;

    @Value("${env.chsUrl}")
    private String chsUrl;

    @Value("${email.chsFinanceEmail}")
    private String chsFinanceEmail;

    @Value("${email.chsSupportEmail}")
    private String chsSupportEmail;
    
    @Value("${cdn.host}")
    private String cdnHost;

    public String getEnvironmentName() {
        return environmentName;
    }

    // unused setter for environmentName, but keeping it for future use
    public void setEnvironmentName(String environmentName) {
        this.environmentName = environmentName;
    }

    public String getChsUrl() {
        return chsUrl;
    }

    // unused setter for chsUrl, but keeping it for future use
    public void setChsUrl(String chsUrl) {
        this.chsUrl = chsUrl;
    }

    public String getCdnHost() {
        return cdnHost;
    }

    public void setCdnHost(String cdnHost) {
        this.cdnHost = cdnHost;
    }

    public String getChsFinanceEmail() {
        return chsFinanceEmail;
    }

    public String getChsSupportEmail() {
        return chsSupportEmail;
    }

    public void setChsFinanceEmail(String chsFinanceEmail) {
        this.chsFinanceEmail = chsFinanceEmail;
    }
}
