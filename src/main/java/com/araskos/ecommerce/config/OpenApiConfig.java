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
                        .title("Depotly - Inventory & Sales Back Office API")
                        .version("3.0.0")
                        .description("""
                                Back-office API for a small shop: catalogue, price history, stock, purchases, orders, \
                                customers and reports, with four staff roles, an approval chain and an audit log. \
                                Sign in with POST /api/auth/login and paste the token into Authorize. \
                                Demo accounts: admin@ecommerce.local / Admin123! (owner), manager@ecommerce.local / Manager123!, \
                                warehouse@ecommerce.local / Warehouse123!, sales@ecommerce.local / Sales123!""")
                        .contact(new Contact().name("Aras Kos").url("https://github.com/araskos07")))
                .components(new Components().addSecuritySchemes(BEARER,
                        new SecurityScheme().type(SecurityScheme.Type.HTTP).scheme("bearer").bearerFormat("JWT")))
                .addSecurityItem(new SecurityRequirement().addList(BEARER));
    }
}
