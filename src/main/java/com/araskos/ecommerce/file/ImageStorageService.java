package com.araskos.ecommerce.file;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Map;
import java.util.UUID;

/**
 * Stores uploaded product images on the local disk and returns their public URL.
 * Only real images are accepted: the file's first bytes are checked, not just its name.
 */
@Service
public class ImageStorageService {

    private static final long MAX_BYTES = 3 * 1024 * 1024;
    private static final Map<String, String> EXTENSIONS = Map.of(
            "image/jpeg", "jpg", "image/png", "png", "image/webp", "webp");

    private final Path root;

    public ImageStorageService(@Value("${app.upload-dir:uploads}") String uploadDir) {
        this.root = Path.of(uploadDir).toAbsolutePath().normalize();
    }

    public String storeProductImage(Long productId, MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("Choose an image to upload");
        }
        if (file.getSize() > MAX_BYTES) {
            throw new IllegalArgumentException("Images can be at most 3 MB");
        }
        String type = detectType(file);
        String extension = type == null ? null : EXTENSIONS.get(type);
        if (extension == null) {
            throw new IllegalArgumentException("Only JPG, PNG and WebP images are supported");
        }
        String fileName = productId + "-" + UUID.randomUUID().toString().substring(0, 8) + "." + extension;
        try {
            Path folder = root.resolve("products");
            Files.createDirectories(folder);
            try (InputStream in = file.getInputStream()) {
                Files.copy(in, folder.resolve(fileName), StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Could not save the image", e);
        }
        return "/uploads/products/" + fileName;
    }

    public void delete(String publicUrl) {
        if (publicUrl == null || !publicUrl.startsWith("/uploads/products/")) {
            return;
        }
        Path file = root.resolve(publicUrl.substring("/uploads/".length())).normalize();
        if (file.startsWith(root)) {
            try {
                Files.deleteIfExists(file);
            } catch (IOException ignored) {
                // An orphaned file is harmless; the product no longer points to it
            }
        }
    }

    public Path root() {
        return root;
    }

    /** Looks at the file signature ("magic bytes") to find the real image type. */
    private String detectType(MultipartFile file) {
        byte[] head = new byte[12];
        try (InputStream in = file.getInputStream()) {
            int read = in.readNBytes(head, 0, head.length);
            if (read >= 3 && (head[0] & 0xFF) == 0xFF && (head[1] & 0xFF) == 0xD8 && (head[2] & 0xFF) == 0xFF) {
                return "image/jpeg";
            }
            if (read >= 8 && (head[0] & 0xFF) == 0x89 && head[1] == 'P' && head[2] == 'N' && head[3] == 'G') {
                return "image/png";
            }
            if (read >= 12 && head[0] == 'R' && head[1] == 'I' && head[2] == 'F' && head[3] == 'F'
                    && head[8] == 'W' && head[9] == 'E' && head[10] == 'B' && head[11] == 'P') {
                return "image/webp";
            }
            return null;
        } catch (IOException e) {
            return null;
        }
    }
}
