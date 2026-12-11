package vn.unicom.thi360.shared.api;

import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import vn.unicom.thi360.shared.web.TraceIdFilter;

@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class NotImplementedStubAdvice {

    @ExceptionHandler(NotImplementedStubException.class)
    @ResponseStatus(HttpStatus.NOT_IMPLEMENTED)
    public ResponseEntity<ApiError> handleNotImplementedStub(
            NotImplementedStubException ex, HttpServletRequest request) {
        String traceId = MDC.get(TraceIdFilter.MDC_TRACE_ID);
        if ((traceId == null || traceId.isBlank()) && request != null) {
            Object attr = request.getAttribute(TraceIdFilter.TRACE_ID_ATTRIBUTE);
            if (attr instanceof String s && !s.isBlank()) {
                traceId = s;
            }
        }
        ApiError body = ApiError.of("NOT_IMPLEMENTED", "NOT_IMPLEMENTED", List.of(), traceId != null ? traceId : "");
        return ResponseEntity.status(HttpStatus.NOT_IMPLEMENTED)
                .contentType(MediaType.APPLICATION_JSON)
                .body(body);
    }
}
