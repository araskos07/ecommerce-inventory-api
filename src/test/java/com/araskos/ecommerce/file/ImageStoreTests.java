package com.araskos.ecommerce.file;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.*;
import org.springframework.mock.env.MockEnvironment;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.*;
import java.io.ByteArrayInputStream;
import java.nio.file.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class ImageStoreTests {
    @TempDir Path directory;
    final byte[] png = {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10, 1};

    @Test void defaultLocalBackendStillStoresAndDeletesValidatedImages() throws Exception {
        var backend = new ImageStoreConfig().imageStore(new MockEnvironment().withProperty("app.upload-dir", directory.toString()));
        assertThat(backend).isInstanceOf(LocalImageStore.class);
        var service = new ImageStorageService(backend);
        String url = service.storeProductImage(42L, image(png));
        Path file = directory.resolve(url.substring("/uploads/".length()));
        assertThat(Files.readAllBytes(file)).isEqualTo(png);
        var response = new MockHttpServletResponse();
        new S3ImageController(backend).image(file.getFileName().toString(), response);
        assertThat(response.getContentAsByteArray()).isEqualTo(png);
        assertThat(response.getHeader("X-Content-Type-Options")).isEqualTo("nosniff");
        service.delete(url);
        assertThat(Files.exists(file)).isFalse();
    }

    @Test void s3UploadsPrivatelyWithDetectedContentTypeAndDeletesTheSameKey() throws Exception {
        var client = mock(S3Client.class);
        var service = new ImageStorageService(new S3ImageStore(client, "images"));
        String url = service.storeProductImage(7L, image(png));
        var request = ArgumentCaptor.forClass(PutObjectRequest.class);
        var body = ArgumentCaptor.forClass(RequestBody.class);
        verify(client).putObject(request.capture(), body.capture());
        assertThat(request.getValue().bucket()).isEqualTo("images");
        assertThat(request.getValue().key()).isEqualTo(url.substring("/uploads/".length()));
        assertThat(request.getValue().contentType()).isEqualTo("image/png");
        assertThat(request.getValue().acl()).isNull();
        service.delete(url);
        verify(client).deleteObject(DeleteObjectRequest.builder().bucket("images").key(request.getValue().key()).build());
        service.delete("/uploads/products/../../secret");
        verify(client, times(1)).deleteObject(any(DeleteObjectRequest.class));
    }

    @Test void invalidEmptyAndOversizedImagesNeverReachS3() {
        var client = mock(S3Client.class);
        var service = new ImageStorageService(new S3ImageStore(client, "images"));
        assertThatThrownBy(() -> service.storeProductImage(1L, image("<svg/>".getBytes())))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.storeProductImage(1L, image(new byte[0])))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.storeProductImage(1L, image(new byte[3 * 1024 * 1024 + 1])))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(client);
    }

    @Test void controllerStreamsS3ObjectAndPreservesSafeHeaders() throws Exception {
        var client = mock(S3Client.class);
        var stream = spy(new ResponseInputStream<>(GetObjectResponse.builder().contentType("image/png")
                .contentLength((long) png.length).build(), new ByteArrayInputStream(png)));
        when(client.getObject(any(GetObjectRequest.class))).thenReturn(stream);
        var controller = new S3ImageController(new S3ImageStore(client, "images"));
        var response = new MockHttpServletResponse();
        controller.image("1-abcd1234.png", response);
        assertThat(response.getContentAsByteArray()).isEqualTo(png);
        assertThat(response.getContentType()).isEqualTo("image/png");
        assertThat(response.getHeader("X-Content-Type-Options")).isEqualTo("nosniff");
        verify(stream).close();
        assertThatThrownBy(() -> controller.image("../secret", new MockHttpServletResponse()))
                .isInstanceOf(com.araskos.ecommerce.common.ResourceNotFoundException.class);
    }

    @Test void missingS3ObjectsReturn404() {
        var client = mock(S3Client.class);
        when(client.getObject(any(GetObjectRequest.class))).thenThrow(NoSuchKeyException.builder().statusCode(404).build());
        assertThatThrownBy(() -> new S3ImageController(new S3ImageStore(client, "images"))
                .image("1-abcd1234.png", new MockHttpServletResponse()))
                .isInstanceOfSatisfying(org.springframework.web.server.ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode().value()).isEqualTo(404));
    }

    MockMultipartFile image(byte[] data) { return new MockMultipartFile("file", "untrusted.jpg", "text/plain", data); }
}
