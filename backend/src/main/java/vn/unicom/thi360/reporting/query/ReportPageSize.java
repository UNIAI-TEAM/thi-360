package vn.unicom.thi360.reporting.query;

import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** OpenAPI shape of the {@code size} query parameter shared by saved report pages. */
@Target(ElementType.PARAMETER)
@Retention(RetentionPolicy.RUNTIME)
@Parameter(schema = @Schema(implementation = Integer.class, type = "integer", format = "int32",
        defaultValue = "50", minimum = "1", maximum = "200"))
@interface ReportPageSize {}
