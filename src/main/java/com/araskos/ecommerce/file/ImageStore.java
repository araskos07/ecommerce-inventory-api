package com.araskos.ecommerce.file;

import java.io.IOException;
import org.springframework.web.multipart.MultipartFile;

/** Backend for already validated images. Keys are relative to /uploads/. */
public interface ImageStore {
    void put(String key, String contentType, MultipartFile file) throws IOException;
    void delete(String key);
}
