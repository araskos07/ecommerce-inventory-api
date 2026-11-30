package com.araskos.ecommerce.assistant;

import com.araskos.ecommerce.assistant.provider.HttpTransport;
import com.araskos.ecommerce.assistant.provider.JdkHttpTransport;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties(AssistantProperties.class)
public class AssistantConfig {

    @Bean
    public HttpTransport assistantHttpTransport() {
        return new JdkHttpTransport();
    }
}
