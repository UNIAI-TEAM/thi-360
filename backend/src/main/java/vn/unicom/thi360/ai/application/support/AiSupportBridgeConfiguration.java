package vn.unicom.thi360.ai.application.support;

import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.DeferredImportSelector;
import org.springframework.context.annotation.Import;
import org.springframework.core.type.AnnotationMetadata;

@Configuration(proxyBeanMethods = false)
@Import(AiSupportBridgeConfiguration.DeferredBridgeSelector.class)
public class AiSupportBridgeConfiguration {

    static class DeferredBridgeSelector implements DeferredImportSelector {
        @Override
        public String[] selectImports(AnnotationMetadata importingClassMetadata) {
            return new String[] {AiSupportFallbackBeans.class.getName()};
        }
    }
}
