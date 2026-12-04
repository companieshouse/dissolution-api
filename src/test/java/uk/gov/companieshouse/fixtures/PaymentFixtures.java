package uk.gov.companieshouse.fixtures;

import org.jspecify.annotations.NonNull;
import uk.gov.companieshouse.mapper.filing.FilingPaymentData;
import uk.gov.companieshouse.model.db.payment.PaymentInformation;
import uk.gov.companieshouse.model.db.payment.RefundInformation;
import uk.gov.companieshouse.model.dto.dissolution.PayByAccountRequest;
import uk.gov.companieshouse.model.dto.payment.PaymentDescriptionValues;
import uk.gov.companieshouse.model.dto.payment.PaymentGetResponse;
import uk.gov.companieshouse.model.dto.payment.PaymentItem;
import uk.gov.companieshouse.model.dto.payment.PaymentLinks;
import uk.gov.companieshouse.model.dto.payment.PaymentPatchRequest;
import uk.gov.companieshouse.model.dto.payment.RefundRequest;
import uk.gov.companieshouse.model.dto.payment.RefundResponse;
import uk.gov.companieshouse.model.enums.ApplicationType;
import uk.gov.companieshouse.model.enums.PaymentMethod;
import uk.gov.companieshouse.model.enums.PaymentStatus;
import uk.gov.companieshouse.model.enums.RefundStatus;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.Month;
import java.util.List;

public class PaymentFixtures {

    public static final String CREDIT_CARD_PAYMENT_METHOD = "credit-card";
    public static final String ACCOUNT_PAYMENT_METHOD = "account";
    private static final int DS01_REFUND_AMOUNT_PENCE = 1300;

    public static PaymentGetResponse generatePaymentGetResponse(String eTag, String companyNumber) {
        PaymentGetResponse response = new PaymentGetResponse();

        PaymentLinks paymentLinks = new PaymentLinks();
        paymentLinks.setSelf("/dissolution-request/" + companyNumber + "/payment");
        paymentLinks.setDissolutionRequest("/dissolution-request/" + companyNumber);

        PaymentItem item = createPaymentItem();

        response.setETag(eTag);
        response.setKind("dissolution-request#payment");
        response.setLinks(paymentLinks);
        response.setItems(List.of(item));

        return response;
    }

    private static @NonNull PaymentItem createPaymentItem() {
        PaymentItem item = new PaymentItem();
        item.setDescription("Dissolution application");
        item.setDescriptionIdentifier("Dissolution application");
        item.setDescriptionValues(new PaymentDescriptionValues());
        item.setProductType(ApplicationType.DS01);
        item.setAmount("33");
        item.setAvailablePaymentMethods(List.of(CREDIT_CARD_PAYMENT_METHOD));
        item.setClassOfPayment(List.of("data-maintenance"));
        item.setKind("dissolution-request#payment-details");
        item.setResourceKind("dissolution-request#dissolution-request");
        return item;
    }

    public static PaymentPatchRequest generatePaymentPatchRequest() {
        PaymentPatchRequest paymentPatchRequest = new PaymentPatchRequest();

        paymentPatchRequest.setPaidAt(Timestamp.valueOf(LocalDateTime.now()));
        paymentPatchRequest.setPaymentReference("ABCDEFGH1234567");
        paymentPatchRequest.setStatus(PaymentStatus.PAID);

        return paymentPatchRequest;
    }

    public static PaymentInformation generatePaymentInformation() {
        PaymentInformation paymentInformation = new PaymentInformation();

        paymentInformation.setMethod(PaymentMethod.CREDIT_CARD);
        paymentInformation.setReference("ABCDEFGH1234567");
        paymentInformation.setDateTime(LocalDateTime.now());

        return paymentInformation;
    }

    public static PaymentInformation generateAccountPaymentInformation(String accountNumber) {
        PaymentInformation paymentInformation = new PaymentInformation();

        paymentInformation.setMethod(PaymentMethod.ACCOUNT);
        paymentInformation.setAccountNumber(accountNumber);
        paymentInformation.setDateTime(LocalDateTime.of(2026, Month.JANUARY, 1, 0, 0));

        return paymentInformation;
    }

    public static FilingPaymentData generateCardPaymentData(String paymentReference) {
        return new FilingPaymentData(PaymentMethod.CREDIT_CARD, paymentReference, null);
    }

    public static FilingPaymentData generateAccountPaymentData(String accountNumber) {
        return new FilingPaymentData(PaymentMethod.ACCOUNT, null, accountNumber);
    }

    public static RefundRequest generateRefundRequest() {
        final RefundRequest request = new RefundRequest();

        request.setAmount(DS01_REFUND_AMOUNT_PENCE);

        return request;
    }

    public static RefundResponse generateRefundResponse() {
        final RefundResponse response = new RefundResponse();

        response.setAmount(DS01_REFUND_AMOUNT_PENCE);
        response.setRefundId("REF123");
        response.setCreatedDateTime(LocalDateTime.now().toString());
        response.setStatus(RefundStatus.SUCCESS);

        return response;
    }

    public static RefundInformation generateRefundInformation() {
        final RefundInformation refundInformation = new RefundInformation();

        refundInformation.setAmount(DS01_REFUND_AMOUNT_PENCE);
        refundInformation.setCreatedDateTime(LocalDateTime.now().toString());
        refundInformation.setRefundId("GTY890");

        return refundInformation;
    }

    public static PayByAccountRequest generatePayByAccountRequest() {
        PayByAccountRequest request = new PayByAccountRequest();

        request.setPaidAt(Timestamp.valueOf(LocalDate.of(2022, 1, 1).atStartOfDay()));
        request.setAccountNumber("12345678");

        return request;
    }
}
