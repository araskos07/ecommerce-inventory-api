package com.araskos.ecommerce.operability;

import org.springframework.core.env.Environment;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;

import java.net.URI;
import java.time.Duration;

/** Deliberately has no toString: configuration contains credentials. */
public final class S3Settings {
    public final String endpoint, bucket, region;
    private final String accessKey, secretKey;
    private final boolean pathStyle;

    public S3Settings(String endpoint, String bucket, String region, String accessKey, String secretKey, boolean pathStyle) {
        this.endpoint = endpoint; this.bucket = bucket; this.region = region;
        this.accessKey = accessKey; this.secretKey = secretKey; this.pathStyle = pathStyle;
    }

    public static S3Settings read(Environment env, String prefix) {
        return new S3Settings(env.getProperty(prefix + ".endpoint", ""), env.getProperty(prefix + ".bucket", ""),
                env.getProperty(prefix + ".region", "us-east-1"), env.getProperty(prefix + ".access-key", ""),
                env.getProperty(prefix + ".secret-key", ""), env.getProperty(prefix + ".path-style", Boolean.class, true));
    }

    public boolean configured() {
        return !bucket.isBlank() && !region.isBlank() && !accessKey.isBlank() && !secretKey.isBlank();
    }

    public S3Client client() {
        var builder = S3Client.builder().region(Region.of(region))
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create(accessKey, secretKey)))
                .forcePathStyle(pathStyle)
                .overrideConfiguration(c -> c.apiCallTimeout(Duration.ofMinutes(10))
                        .apiCallAttemptTimeout(Duration.ofMinutes(3)));
        if (!endpoint.isBlank()) builder.endpointOverride(URI.create(endpoint));
        return builder.build();
    }
}
