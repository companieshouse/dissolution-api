package uk.gov.companieshouse.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;

@Configuration
public class FeatureConfig {

    @Value("${feature.deleteApplicationEnabled}")
    private boolean deleteApplicationEnabled;

    public boolean isDeleteApplicationEnabled() {
        return deleteApplicationEnabled;
    }
}
