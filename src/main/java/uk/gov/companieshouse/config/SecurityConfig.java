package uk.gov.companieshouse.config;

import org.apache.commons.lang3.ArrayUtils;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import uk.gov.companieshouse.api.interceptor.InternalUserInterceptor;
import uk.gov.companieshouse.api.interceptor.TokenPermissionsInterceptor;
import uk.gov.companieshouse.interceptor.DissolutionTokenPermissionsInterceptor;
import uk.gov.companieshouse.interceptor.TransactionInterceptor;

@Configuration
public class SecurityConfig implements WebMvcConfigurer {

    private static final String URI_PATTERN = "/dissolution-request/**";
    private static final String DISSOLUTION = "/company/*/transactions/*/dissolution";
    private static final String FILINGS = "/private/company/*/transactions/*/dissolution/filings";
    private static final String VALIDATION_STATUS = DISSOLUTION + "/validation-status";
    private static final String COSTS = DISSOLUTION + "/costs";
    private static final String DISSOLUTION_APPROVAL = DISSOLUTION + "/approve";
    private static final String DISSOLUTION_INITIATION = DISSOLUTION + "/initiation";
    private static final String SIGNATORY_DETAILS = DISSOLUTION + "/signatories/*";
    private static final String SIGNATORY_RESEND_NOTIFICATION = DISSOLUTION + "/signatories/*/signature-notification";
    private static final String PAYMENT = DISSOLUTION + "/payment";

    private static final String[] API_KEY_PERMISSION_AUTH_INCLUDE_LIST = {
            "/dissolution-request/{application-reference}/payment",
            "/dissolution-request/submit",
            "/dissolution-request/response",
            "/dissolution-request/{company-number}/resend-email/{email-address}",
            FILINGS,
            COSTS
    };

    private static final String[] TOKEN_PERMISSION_AUTH_EXCLUDE_LIST = ArrayUtils.addAll(
        API_KEY_PERMISSION_AUTH_INCLUDE_LIST,
        "/dissolution-api/healthcheck"
    );

    private static final String[] TRANSACTIONS_INCLUDE_LIST = {
            FILINGS,
            VALIDATION_STATUS,
            COSTS,
            DISSOLUTION,
            DISSOLUTION_APPROVAL,
            DISSOLUTION_INITIATION,
            SIGNATORY_DETAILS,
            SIGNATORY_RESEND_NOTIFICATION,
            PAYMENT
    };

    private final TokenPermissionsInterceptor tokenPermissionsInterceptor;
    private final DissolutionTokenPermissionsInterceptor dissolutionTokenPermissionsInterceptor;
    private final InternalUserInterceptor apiKeyPermissionsInterceptor;
    private final TransactionInterceptor transactionInterceptor;

    public SecurityConfig(
            TokenPermissionsInterceptor tokenPermissionsInterceptor,
            DissolutionTokenPermissionsInterceptor dissolutionTokenPermissionsInterceptor,
            InternalUserInterceptor apiKeyPermissionsInterceptor,
            TransactionInterceptor transactionInterceptor) {
        this.tokenPermissionsInterceptor = tokenPermissionsInterceptor;
        this.dissolutionTokenPermissionsInterceptor = dissolutionTokenPermissionsInterceptor;
        this.apiKeyPermissionsInterceptor = apiKeyPermissionsInterceptor;
        this.transactionInterceptor = transactionInterceptor;
    }

    @Override
    public void addInterceptors(final InterceptorRegistry registry) {
        registry.addInterceptor(tokenPermissionsInterceptor).addPathPatterns(URI_PATTERN, DISSOLUTION, DISSOLUTION_APPROVAL, DISSOLUTION_INITIATION, SIGNATORY_DETAILS, SIGNATORY_RESEND_NOTIFICATION, VALIDATION_STATUS, PAYMENT).excludePathPatterns(TOKEN_PERMISSION_AUTH_EXCLUDE_LIST);
        registry.addInterceptor(dissolutionTokenPermissionsInterceptor).addPathPatterns(URI_PATTERN, DISSOLUTION, DISSOLUTION_APPROVAL, DISSOLUTION_INITIATION, SIGNATORY_DETAILS, SIGNATORY_RESEND_NOTIFICATION, VALIDATION_STATUS, PAYMENT).excludePathPatterns(TOKEN_PERMISSION_AUTH_EXCLUDE_LIST);
        registry.addInterceptor(apiKeyPermissionsInterceptor).addPathPatterns(API_KEY_PERMISSION_AUTH_INCLUDE_LIST);
        registry.addInterceptor(transactionInterceptor).addPathPatterns(TRANSACTIONS_INCLUDE_LIST);
    }
}
