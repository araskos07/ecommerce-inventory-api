package com.araskos.ecommerce.operability;

import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.PropertySource;
import org.springframework.core.env.Environment;

@Configuration
@PropertySource("classpath:operability.properties")
public class OperabilityConfig {
    public OperabilityConfig(Environment environment) {
        int management = environment.getProperty("management.server.port", Integer.class, -1);
        int application = environment.getProperty("server.port", Integer.class, 8080);
        if (management >= 0 && management == application) {
            throw new IllegalStateException("Management requires a separate port");
        }
    }
}
