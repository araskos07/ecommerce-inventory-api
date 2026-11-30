package com.araskos.ecommerce.file;

import com.araskos.ecommerce.operability.S3Settings;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import software.amazon.awssdk.services.s3.S3Client;

@Configuration
public class ImageStoreConfig {
    private S3Client client;

    @Bean
    public ImageStore imageStore(Environment env) {
        S3Settings settings = S3Settings.read(env, "app.upload.s3");
        if (settings.bucket.isBlank()) return new LocalImageStore(env.getProperty("app.upload-dir", "uploads"));
        if (!settings.configured()) throw new IllegalStateException("Upload S3 credentials and region are required");
        client = settings.client();
        return new S3ImageStore(client, settings.bucket);
    }

    @jakarta.annotation.PreDestroy
    void close() { if (client != null) client.close(); }
}
