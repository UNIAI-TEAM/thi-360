package vn.unicom.thi360.ai.application.support;

import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import vn.unicom.thi360.ai.infrastructure.AiOutputRepository;
import vn.unicom.thi360.ai.infrastructure.AiOutputViewRepository;
import vn.unicom.thi360.support.intake.spi.AiSourceReader;
import vn.unicom.thi360.support.intake.spi.PublishedAiFeedback;

// Top-level non-@Configuration class loaded only via DeferredImportSelector so @TestConfiguration stubs win cleanly.
class AiSupportFallbackBeans {

    @Bean
    @ConditionalOnMissingBean(PublishedAiFeedback.class)
    PublishedAiFeedback aiPublishedFeedbackAdapter(
            AiOutputRepository outputRepository,
            AiOutputViewRepository viewRepository) {
        return new AiPublishedFeedbackAdapter(outputRepository, viewRepository);
    }

    @Bean
    @ConditionalOnMissingBean(AiSourceReader.class)
    AiSourceReader aiOutputSourceReader(AiOutputRepository outputRepository) {
        return new AiOutputSourceReader(outputRepository);
    }
}
