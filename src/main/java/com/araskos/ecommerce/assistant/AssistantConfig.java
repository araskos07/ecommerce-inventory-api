package com.araskos.ecommerce.assistant;

import com.araskos.ecommerce.assistant.guard.AbuseThrottle;
import com.araskos.ecommerce.assistant.provider.HttpTransport;
import com.araskos.ecommerce.audit.AuditService;
import com.araskos.ecommerce.throttle.CounterStore;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Clock;
import java.time.Duration;
import com.araskos.ecommerce.assistant.provider.JdkHttpTransport;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties(AssistantProperties.class)
public class AssistantConfig {

    @Bean
    public AbuseThrottle assistantAbuseThrottle(CounterStore counters, AuditService audit,
                                                PlatformTransactionManager transactionManager, AssistantProperties properties) {
        AssistantProperties.Guard guard = properties.guard();
        return new AbuseThrottle(counters, audit, transactionManager, guard.refusalLimit(),
                Duration.ofMinutes(Math.max(1, guard.refusalWindowMinutes())), Duration.ofMinutes(Math.max(1, guard.pauseMinutes())),
                Clock.systemUTC());
    }

    @Bean
    public HttpTransport assistantHttpTransport() {
        return new JdkHttpTransport();
    }
}
