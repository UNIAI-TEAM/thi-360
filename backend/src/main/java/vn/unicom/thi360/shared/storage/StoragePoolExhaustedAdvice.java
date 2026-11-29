package vn.unicom.thi360.shared.storage;

import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.context.MessageSource;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import vn.unicom.thi360.shared.api.ApiError;
import vn.unicom.thi360.shared.web.LocaleConfig;
import vn.unicom.thi360.shared.web.TraceIdFilter;

/**
 * 503 when the object-storage pool is exhausted, so clients retry instead of treating it as a
 * gateway failure. Ordered first because {@code GlobalExceptionHandler} catches {@link Exception}.
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class StoragePoolExhaustedAdvice {

    private static final Logger log = LoggerFactory.getLogger(StoragePoolExhaustedAdvice.class);

    private final MessageSource messageSource;

    public StoragePoolExhaustedAdvice(MessageSource messageSource) {
        this.messageSource = messageSource;
    }

    @ExceptionHandler(StoragePoolExhaustedException.class)
    public ResponseEntity<ApiError> handle(StoragePoolExhaustedException ex, HttpServletRequest request) {
        log.atWarn().addKeyValue("code", "STORAGE_BUSY").log(ex.getMessage());
        String message = messageSource.getMessage(
                "INTERNAL_ERROR", null, "INTERNAL_ERROR", LocaleConfig.resolveLocale(request));
        String traceId = MDC.get(TraceIdFilter.MDC_TRACE_ID);
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .contentType(MediaType.APPLICATION_JSON)
                .body(ApiError.of("STORAGE_BUSY", message, traceId != null ? traceId : ""));
    }
}
