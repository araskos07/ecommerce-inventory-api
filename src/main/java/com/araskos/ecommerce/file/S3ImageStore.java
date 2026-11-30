package com.araskos.ecommerce.file;

import java.io.IOException;
import org.springframework.web.multipart.MultipartFile;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.*;

public class S3ImageStore implements ImageStore {
    private final S3Client s3;
    private final String bucket;

    public S3ImageStore(S3Client s3, String bucket) { this.s3 = s3; this.bucket = bucket; }

    static boolean validKey(String key) {
        return key != null && key.matches("products/[0-9]+-[a-zA-Z0-9-]+\\.(jpg|png|webp)");
    }

    @Override public void put(String key, String contentType, MultipartFile file) throws IOException {
        if (!validKey(key)) throw new IllegalArgumentException("Invalid image path");
        try (var stream = file.getInputStream()) {
            // No public ACL. The bucket must block public access; object ownership enforced buckets need no ACL.
            s3.putObject(PutObjectRequest.builder().bucket(bucket).key(key).contentType(contentType).build(),
                    RequestBody.fromInputStream(stream, file.getSize()));
        } catch (software.amazon.awssdk.core.exception.SdkException e) {
            throw new IllegalStateException("Image storage is unavailable");
        }
    }

    @Override public void delete(String key) {
        if (validKey(key)) {
            try { s3.deleteObject(DeleteObjectRequest.builder().bucket(bucket).key(key).build()); }
            catch (software.amazon.awssdk.core.exception.SdkException ignored) {
                // An orphan no longer referenced by a product is harmless.
            }
        }
    }

    public ResponseInputStream<GetObjectResponse> open(String key) {
        if (!validKey(key)) throw new com.araskos.ecommerce.common.ResourceNotFoundException("Image not found");
        return s3.getObject(GetObjectRequest.builder().bucket(bucket).key(key).build());
    }
}
