package com.araskos.ecommerce.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

    private static final String BEARER = "bearer-jwt";

    @Bean
    public OpenAPI ecommerceOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("Stockroom - E-commerce & Inventory API")
                        .version("2.0.0")
                        .description("""
                                REST API for categories, products, price history, stock, purchases, orders, customers \
                                and the customer storefront. Sign in with POST /api/auth/login and use the token \
                                with the Authorize button. Demo admin: admin@ecommerce.local / Admin123!""")
                        .contact(new Contact().name("Aras Kos").url("https://github.com/araskos07")))
                .components(new Components().addSecuritySchemes(BEARER,
                        new SecurityScheme().type(SecurityScheme.Type.HTTP).scheme("bearer").bearerFormat("JWT")))
                .addSecurityItem(new SecurityRequirement().addList(BEARER));
    }
}
