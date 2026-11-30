package com.araskos.ecommerce.file;

import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import software.amazon.awssdk.services.s3.model.S3Exception;

@RestController
@io.swagger.v3.oas.annotations.tags.Tag(name = "Product")
public class S3ImageController {
    private final ImageStore store;
    public S3ImageController(ImageStore store) { this.store = store; }

    @io.swagger.v3.oas.annotations.Operation(summary = "Download a product image")
    @GetMapping("/uploads/products/{fileName}")
    public void image(@PathVariable String fileName, HttpServletResponse response) throws IOException {
        if (!(store instanceof S3ImageStore s3)) {
            String key = "products/" + fileName;
            if (!(store instanceof LocalImageStore local) || !S3ImageStore.validKey(key)) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND);
            }
            var path = local.root().resolve(key).normalize();
            if (!path.startsWith(local.root()) || !java.nio.file.Files.isRegularFile(path)) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND);
            }
            response.setContentType(fileName.endsWith(".jpg") ? "image/jpeg"
                    : fileName.endsWith(".png") ? "image/png" : "image/webp");
            response.setHeader("X-Content-Type-Options", "nosniff");
            response.setContentLengthLong(java.nio.file.Files.size(path));
            try (var stream = java.nio.file.Files.newInputStream(path)) {
                stream.transferTo(response.getOutputStream());
            }
            return;
        }
        try (var stream = s3.open("products/" + fileName)) {
            String type = stream.response().contentType();
            if (!Set.of("image/jpeg", "image/png", "image/webp").contains(type == null ? "" : type)) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND);
            }
            response.setContentType(type);
            response.setHeader("X-Content-Type-Options", "nosniff");
            if (stream.response().contentLength() != null) response.setContentLengthLong(stream.response().contentLength());
            stream.transferTo(response.getOutputStream());
        } catch (S3Exception e) {
            if (e.statusCode() == 404) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        } catch (software.amazon.awssdk.core.exception.SdkException e) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        }
    }
}
