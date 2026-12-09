package vn.unicom.thi360.exam.api;

import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.exc.MismatchedInputException;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Locale;
import org.slf4j.MDC;
import org.springframework.context.MessageSource;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import vn.unicom.thi360.shared.api.ApiError;
import vn.unicom.thi360.shared.api.FieldError;
import vn.unicom.thi360.shared.web.LocaleConfig;
import vn.unicom.thi360.shared.web.TraceIdFilter;

/**
 * Chuyển lỗi đọc JSON có đường dẫn trường rõ ràng (vd. {@code wrongPolicy = "IGNORE"} từ client cũ) thành lỗi trường
 * 400 sạch thay vì trả danh sách {@code fieldErrors} rỗng.
 */
@RestControllerAdvice(assignableTypes = ExamScoringController.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
class ExamScoringExceptionAdvice {

    private final MessageSource messages;

    ExamScoringExceptionAdvice(MessageSource messages) {
        this.messages = messages;
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ApiError> handleUnreadableBody(
            HttpMessageNotReadableException ex, HttpServletRequest request) {
        Locale locale = LocaleConfig.resolveLocale(request);
        String message = messages.getMessage("VALIDATION_FAILED", null, "VALIDATION_FAILED", locale);
        List<FieldError> fieldErrors = extractFieldErrors(ex, locale);
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .contentType(MediaType.APPLICATION_JSON)
                .body(ApiError.of("VALIDATION_FAILED", message, fieldErrors, resolveTraceId(request)));
    }

    private List<FieldError> extractFieldErrors(HttpMessageNotReadableException ex, Locale locale) {
        MismatchedInputException mie = findMismatchedInput(ex);
        if (mie == null) return List.of();
        String field = formatPath(mie.getPath());
        if (field.isEmpty()) return List.of();
        String fieldMessage = messages.getMessage("EXAM_SCORING_INVALID", null, "EXAM_SCORING_INVALID", locale);
        return List.of(new FieldError(field, "INVALID", fieldMessage));
    }

    private static MismatchedInputException findMismatchedInput(Throwable ex) {
        Throwable cur = ex;
        while (cur != null) {
            if (cur instanceof MismatchedInputException mie) {
                return mie;
            }
            cur = cur.getCause();
        }
        return null;
    }

    private static String formatPath(List<JsonMappingException.Reference> path) {
        if (path == null || path.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (JsonMappingException.Reference ref : path) {
            if (ref.getFieldName() != null) {
                if (!sb.isEmpty()) sb.append('.');
                sb.append(ref.getFieldName());
            } else if (ref.getIndex() >= 0) {
                sb.append('[').append(ref.getIndex()).append(']');
            }
        }
        return sb.toString();
    }

    private static String resolveTraceId(HttpServletRequest request) {
        String traceId = MDC.get(TraceIdFilter.MDC_TRACE_ID);
        if (traceId == null || traceId.isBlank()) {
            Object attribute = request.getAttribute(TraceIdFilter.TRACE_ID_ATTRIBUTE);
            if (attribute instanceof String value && !value.isBlank()) {
                return value;
            }
        }
        return traceId != null ? traceId : "";
    }
}
