package vn.unicom.thi360.notification.announcement.dispatch;

import org.springframework.beans.BeansException;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.beans.factory.support.BeanDefinitionBuilder;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.beans.factory.support.BeanDefinitionRegistryPostProcessor;
import org.springframework.context.EnvironmentAware;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.stereotype.Component;

@Component
class AnnouncementSchedulerRegistrar implements BeanDefinitionRegistryPostProcessor, EnvironmentAware {

    static final String SCHEDULER_BEAN = "announcementTaskScheduler";

    private Environment environment;

    @Override
    public void setEnvironment(Environment environment) {
        this.environment = environment;
    }

    @Override
    public void postProcessBeanDefinitionRegistry(BeanDefinitionRegistry registry) throws BeansException {
        if (registry.containsBeanDefinition(SCHEDULER_BEAN)
                || !environment.acceptsProfiles(Profiles.of("worker"))
                || !environment.getProperty("thi360.announcement.scheduling-enabled", Boolean.class, true)) {
            return;
        }
        // Register after TaskSchedulingAutoConfiguration so Boot keeps its default taskScheduler for outbox/other jobs.
        BeanDefinition scheduler = BeanDefinitionBuilder.genericBeanDefinition(
                        ThreadPoolTaskScheduler.class,
                        () -> {
                            ThreadPoolTaskScheduler s = new ThreadPoolTaskScheduler();
                            s.setPoolSize(1);
                            s.setThreadNamePrefix("announcement-worker-");
                            s.setDaemon(true);
                            s.initialize();
                            return s;
                        })
                .getBeanDefinition();
        registry.registerBeanDefinition(SCHEDULER_BEAN, scheduler);
    }

    @Override
    public void postProcessBeanFactory(ConfigurableListableBeanFactory beanFactory) throws BeansException {
    }
}
