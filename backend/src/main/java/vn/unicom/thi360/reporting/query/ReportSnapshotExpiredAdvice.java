package vn.unicom.thi360.reporting.query;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import vn.unicom.thi360.shared.api.ApiError;
import vn.unicom.thi360.shared.web.AppMessages;
import vn.unicom.thi360.shared.web.TraceIdFilter;

/** One 410 answer for every report endpoint whose saved snapshot can no longer be read at its cut. */
@RestControllerAdvice(basePackages = "vn.unicom.thi360.reporting")
@Order(Ordered.HIGHEST_PRECEDENCE)
public class ReportSnapshotExpiredAdvice {
    private final AppMessages messages;

    public ReportSnapshotExpiredAdvice(AppMessages messages) {
        this.messages = messages;
    }

    record Obsolete(@JsonUnwrapped ApiError error, String nextAction) {}

    @ExceptionHandler(ReportSnapshotExpiredException.class)
    public ResponseEntity<Obsolete> expired(HttpServletRequest request) {
        var response = ResponseEntity.status(HttpStatus.GONE).cacheControl(CacheControl.noStore());
        if ("HEAD".equals(request.getMethod())) return response.build();
        var code = ReportSnapshotExpiredException.CODE;
        var message = messages.get(messages.resolveLocale(request), code);
        var traceId = (String) request.getAttribute(TraceIdFilter.TRACE_ID_ATTRIBUTE);
        return response.body(new Obsolete(ApiError.of(code, message, traceId), "REAPPLY"));
    }
}
