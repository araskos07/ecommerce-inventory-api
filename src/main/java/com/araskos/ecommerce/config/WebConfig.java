package com.araskos.ecommerce.config;

import com.araskos.ecommerce.file.ImageStore;
import com.araskos.ecommerce.file.LocalImageStore;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
@RequiredArgsConstructor
public class WebConfig implements WebMvcConfigurer {

    private final ImageStore imageStorage;

    /** Uploaded images are served from the upload folder at /uploads/**. */
    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        if (imageStorage instanceof LocalImageStore local) {
            registry.addResourceHandler("/uploads/**")
                    .addResourceLocations(local.root().toUri().toString());
        }
    }
}
