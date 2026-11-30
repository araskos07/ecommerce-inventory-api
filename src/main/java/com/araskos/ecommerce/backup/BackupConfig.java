package com.araskos.ecommerce.backup;

import com.araskos.ecommerce.operability.S3Settings;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import software.amazon.awssdk.services.s3.S3Client;

import java.time.Clock;

@Configuration
public class BackupConfig {
    private S3Client client;

    @Bean
    public BackupJob backupJob(Environment env) {
        S3Settings settings = S3Settings.read(env, "app.backup.s3");
        if (!settings.configured()) {
            org.slf4j.LoggerFactory.getLogger(BackupConfig.class).info("Database backups skipped: storage is not configured");
            // No scheduled bean when disabled, so even the ShedLock database call is skipped.
            return null;
        }
        client = settings.client();
        return new BackupJob(new PgDumpRunner(env.getRequiredProperty("spring.datasource.url"),
                env.getProperty("spring.datasource.username", ""), env.getProperty("spring.datasource.password", ""),
                env.getProperty("app.backup.pg-dump-path", "/usr/bin/pg_dump")),
                client, settings.bucket, env.getProperty("app.backup.retention-days", Integer.class, 30), Clock.systemUTC());
    }

    @jakarta.annotation.PreDestroy
    void close() { if (client != null) client.close(); }
}
