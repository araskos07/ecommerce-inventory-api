package com.araskos.ecommerce.config;

import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.provider.jdbctemplate.JdbcTemplateLockProvider;
import net.javacrumbs.shedlock.spring.annotation.EnableSchedulerLock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Scheduled jobs marked with {@code @SchedulerLock} run on one instance at a time: the instance that runs one
 * holds a row in the shedlock table. The database clock decides when a lock ends, so instances whose clocks
 * differ still agree.
 */
@Configuration
@EnableSchedulerLock(defaultLockAtMostFor = "PT30M")
public class SchedulerLockConfig {

    @Bean
    public LockProvider lockProvider(JdbcTemplate jdbc,
                                     @Value("${spring.jpa.properties.hibernate.default_schema:}") String schema) {
        String table = schema == null || schema.isBlank() ? "shedlock" : schema.trim() + ".shedlock";
        return new JdbcTemplateLockProvider(JdbcTemplateLockProvider.Configuration.builder()
                .withJdbcTemplate(jdbc)
                .withTableName(table)
                .usingDbTime()
                .build());
    }
}
