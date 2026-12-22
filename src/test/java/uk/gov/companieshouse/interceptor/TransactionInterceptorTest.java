package uk.gov.companieshouse.interceptor;

import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerMapping;
import uk.gov.companieshouse.api.model.transaction.Transaction;
import uk.gov.companieshouse.exception.BadRequestException;
import uk.gov.companieshouse.exception.InternalServerErrorException;
import uk.gov.companieshouse.exception.NotFoundException;
import uk.gov.companieshouse.exception.TransactionNotFoundException;
import uk.gov.companieshouse.logging.Logger;
import uk.gov.companieshouse.service.TransactionService;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.*;
import static uk.gov.companieshouse.model.Constants.TRANSACTION_ID_KEY;
import static uk.gov.companieshouse.model.Constants.TRANSACTION_KEY;

@ExtendWith(MockitoExtension.class)
class TransactionInterceptorTest {

    private static final String TX_ID = "12345678";

    @Mock
    private TransactionService transactionService;

    @Mock
    private HttpServletRequest mockHttpServletRequest;

    @Mock
    private Logger logger;

    @InjectMocks
    private TransactionInterceptor transactionInterceptor;

    @Test
    void interceptor_returnsTrue_ifTransactionExists() {
        MockHttpServletResponse mockHttpServletResponse = new MockHttpServletResponse();
        Object mockHandler = new Object();
        Transaction dummyTransaction = new Transaction();
        dummyTransaction.setId(TX_ID);

        var pathParams = new HashMap<String, String>();
        pathParams.put(TRANSACTION_ID_KEY, TX_ID);

        when(transactionService.getTransaction(TX_ID)).thenReturn(dummyTransaction);
        when(mockHttpServletRequest.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE)).thenReturn(pathParams);

        assertTrue(transactionInterceptor.preHandle(mockHttpServletRequest, mockHttpServletResponse, mockHandler));
        verify(mockHttpServletRequest, times(1)).setAttribute(TRANSACTION_KEY, dummyTransaction);
    }

    @Test
    void interceptor_throwsNotFoundError_ifTransactionNotFound() {
        MockHttpServletResponse mockHttpServletResponse = new MockHttpServletResponse();
        Object mockHandler = new Object();

        var pathParams = new HashMap<String, String>();
        pathParams.put(TRANSACTION_ID_KEY, TX_ID);

        when(mockHttpServletRequest.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE)).thenReturn(pathParams);
        when(transactionService.getTransaction(TX_ID)).thenThrow(TransactionNotFoundException.class);

        assertThrows(NotFoundException.class, () -> transactionInterceptor.preHandle(mockHttpServletRequest, mockHttpServletResponse, mockHandler));
    }

    @Test
    void interceptor_throwsInternalServerError_ifTransactionServiceFails() {
        MockHttpServletResponse mockHttpServletResponse = new MockHttpServletResponse();
        Object mockHandler = new Object();

        var pathParams = new HashMap<String, String>();
        pathParams.put(TRANSACTION_ID_KEY, TX_ID);

        when(mockHttpServletRequest.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE)).thenReturn(pathParams);
        when(transactionService.getTransaction(TX_ID)).thenThrow(RuntimeException.class);

        assertThrows(InternalServerErrorException.class, () -> transactionInterceptor.preHandle(mockHttpServletRequest, mockHttpServletResponse, mockHandler));
    }

    @Test
    void interceptor_throwsBadRequestError_ifTransactionIdIsMissing() {
        MockHttpServletResponse mockHttpServletResponse = new MockHttpServletResponse();
        Object mockHandler = new Object();

        when(mockHttpServletRequest.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE)).thenReturn(Map.of());

        assertThrows(BadRequestException.class, () -> transactionInterceptor.preHandle(mockHttpServletRequest, mockHttpServletResponse, mockHandler));
        verify(transactionService, never()).getTransaction(TX_ID);
    }

    @Test
    void interceptor_skipsTransactionLookup_onlyForMarkedDeleteHandler() throws NoSuchMethodException {
        MockHttpServletResponse mockHttpServletResponse = new MockHttpServletResponse();
        var pathParams = Map.of(TRANSACTION_ID_KEY, TX_ID);
        when(mockHttpServletRequest.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE)).thenReturn(pathParams);

        var markedDeleteHandler = new HandlerMethod(
                new TestController(), TestController.class.getMethod("markedDelete"));

        assertTrue(transactionInterceptor.preHandle(mockHttpServletRequest, mockHttpServletResponse, markedDeleteHandler));
        verifyNoInteractions(transactionService);
    }

    @Test
    void interceptor_stillLooksUpTransaction_forUnmarkedDeleteHandler() throws NoSuchMethodException {
        MockHttpServletResponse mockHttpServletResponse = new MockHttpServletResponse();
        var pathParams = Map.of(TRANSACTION_ID_KEY, TX_ID);
        var transaction = new Transaction();
        when(mockHttpServletRequest.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE)).thenReturn(pathParams);
        when(transactionService.getTransaction(TX_ID)).thenReturn(transaction);

        var unmarkedDeleteHandler = new HandlerMethod(
                new TestController(), TestController.class.getMethod("unmarkedDelete"));

        assertTrue(transactionInterceptor.preHandle(mockHttpServletRequest, mockHttpServletResponse, unmarkedDeleteHandler));
        verify(transactionService).getTransaction(TX_ID);
    }

    private static class TestController {
        @SkipTransactionLookup
        public void markedDelete() {
            // Test fixture method used only for its annotation metadata.
        }

        @DeleteMapping
        public void unmarkedDelete() {
            // Test fixture method used only for its mapping metadata.
        }
    }
}