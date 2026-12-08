package vn.unicom.thi360.support.evidence;

import io.swagger.v3.oas.models.media.*;

import org.springdoc.core.customizers.OperationCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.lang.annotation.*;
import java.util.List;

@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@interface EvidenceDownload {
    boolean headersOnly() default false;
}

@Configuration(proxyBeanMethods = false)
class EvidenceDownloadContract {
    @Bean
    OperationCustomizer supportFileWireFormat() {
        return (operation, handler) -> {
            var download = handler.getMethodAnnotation(EvidenceDownload.class);
            if (download == null) return operation;
            operation
                    .getResponses()
                    .forEach(
                            (status, response) -> {
                                if (download.headersOnly()) {
                                    response.setContent(null);
                                } else if ("200".equals(status)) {
                                    var content = new Content();
                                    for (String type :
                                            List.of("image/png", "image/jpeg", "application/pdf"))
                                        content.addMediaType(
                                                type, new MediaType().schema(new BinarySchema()));
                                    response.setContent(content);
                                } else {
                                    response.setContent(
                                            new Content()
                                                    .addMediaType(
                                                            "application/json",
                                                            new MediaType()
                                                                    .schema(
                                                                            new Schema<>()
                                                                                    .$ref(
                                                                                            "#/components/schemas/ApiError"))));
                                }
                            });
            return operation;
        };
    }
}
