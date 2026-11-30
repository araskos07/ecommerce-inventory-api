package com.araskos.ecommerce.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springdoc.core.customizers.OperationCustomizer;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.responses.ApiResponse;

import java.util.List;
import java.util.Map;

@Configuration
public class OpenApiConfig {

    private static final String BEARER = "bearer-jwt";

    // These areas keep their documentation here so their controllers remain untouched.
    private static final Map<String, String> EXTERNAL_SUMMARIES = Map.ofEntries(
            Map.entry("AuthController.login", "Sign in and issue a bearer token"),
            Map.entry("AuthController.logout", "End the current session"),
            Map.entry("AuthController.sessions", "List your active sessions"),
            Map.entry("AuthController.endOtherSessions", "End your other sessions"),
            Map.entry("AuthController.me", "Get your profile and permissions"),
            Map.entry("AuthController.changePassword", "Change your password"),
            Map.entry("SecurityController.overview", "Get the security overview"),
            Map.entry("SecurityController.signIns", "Search sign-in history"),
            Map.entry("SecurityController.endSession", "End a session"),
            Map.entry("SecurityController.endAllSessions", "End all sessions for a user"),
            Map.entry("SettingsController.get", "Get approval rules"),
            Map.entry("SettingsController.update", "Update approval rules"));

    private static final Map<String, String> ERRORS = Map.of(
            "400", "Invalid request", "401", "Authentication required", "403", "Access denied",
            "404", "Resource not found", "409", "Request conflicts with current state", "429", "Too many requests");

    @Bean
    public OperationCustomizer commonOperationDocumentation() {
        return (operation, handler) -> {
            String controller = handler.getBeanType().getSimpleName();
            String summary = EXTERNAL_SUMMARIES.get(controller + "." + handler.getMethod().getName());
            if (summary != null) {
                operation.setSummary(summary);
                operation.setTags(List.of(switch (controller) {
                    case "AuthController" -> "Authentication";
                    case "SecurityController" -> "Security";
                    default -> "Settings";
                }));
            }
            if ((controller.equals("AuthController") && handler.getMethod().getName().equals("login"))
                    || controller.equals("HealthController")) {
                operation.setSecurity(List.of());
            }
            ERRORS.forEach((code, description) -> operation.getResponses().addApiResponse(code,
                    new ApiResponse().$ref("#/components/responses/Error" + code)));
            return operation;
        };
    }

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
                .components(errorComponents().addSecuritySchemes(BEARER,
                        new SecurityScheme().type(SecurityScheme.Type.HTTP).scheme("bearer").bearerFormat("JWT")))
                .addSecurityItem(new SecurityRequirement().addList(BEARER));
    }

    private Components errorComponents() {
        Schema<?> problem = new Schema<>().type("object")
                .addProperty("type", new Schema<>().type("string").format("uri").example("about:blank"))
                .addProperty("title", new Schema<>().type("string"))
                .addProperty("status", new Schema<>().type("integer").format("int32"))
                .addProperty("detail", new Schema<>().type("string"))
                .addProperty("instance", new Schema<>().type("string").format("uri"))
                .addProperty("errors", new Schema<>().type("object").additionalProperties(new Schema<>().type("string"))
                        .description("Field validation messages, when validation fails"))
                .addProperty("reference", new Schema<>().type("string").description("Request reference, when available"));
        Components components = new Components().addSchemas("Problem", problem);
        ERRORS.forEach((code, description) -> components.addResponses("Error" + code,
                new ApiResponse().description(description).content(new Content().addMediaType(
                        "application/problem+json", new MediaType().schema(new Schema<>().$ref("#/components/schemas/Problem"))))));
        return components;
    }
}
