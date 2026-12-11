package vn.unicom.thi360.shared.api;

import io.swagger.v3.oas.annotations.Hidden;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import vn.unicom.thi360.shared.web.TraceIdFilter;

@Hidden
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class CartStubNotImplementedAdvice {

    public static final String CODE = "CART_STUB_NOT_IMPLEMENTED";

    @ExceptionHandler(CartStubNotImplementedException.class)
    public ResponseEntity<ApiError> handleStub(CartStubNotImplementedException ex, HttpServletRequest request) {
        String traceId = MDC.get(TraceIdFilter.MDC_TRACE_ID);
        if ((traceId == null || traceId.isBlank()) && request != null) {
            Object attr = request.getAttribute(TraceIdFilter.TRACE_ID_ATTRIBUTE);
            if (attr instanceof String value && !value.isBlank()) {
                traceId = value;
            }
        }
        ApiError body = ApiError.of(CODE, CODE, traceId != null ? traceId : "");
        return ResponseEntity.status(HttpStatus.NOT_IMPLEMENTED)
                .contentType(MediaType.APPLICATION_JSON)
                .body(body);
    }
}
