package com.araskos.ecommerce.file;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import org.springframework.web.multipart.MultipartFile;

public class LocalImageStore implements ImageStore {
    private final Path root;

    public LocalImageStore(String directory) { root = Path.of(directory).toAbsolutePath().normalize(); }
    public Path root() { return root; }

    @Override public void put(String key, String contentType, MultipartFile file) throws IOException {
        Path target = root.resolve(key).normalize();
        if (!target.startsWith(root)) throw new IllegalArgumentException("Invalid image path");
        Files.createDirectories(target.getParent());
        try (InputStream in = file.getInputStream()) {
            Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    @Override public void delete(String key) {
        Path target = root.resolve(key).normalize();
        if (target.startsWith(root)) try { Files.deleteIfExists(target); }
        catch (IOException ignored) { /* An orphan no longer referenced by a product is harmless. */ }
    }
}
