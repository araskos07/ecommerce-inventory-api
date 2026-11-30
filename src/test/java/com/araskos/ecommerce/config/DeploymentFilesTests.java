package com.araskos.ecommerce.config;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The Compose files a self-hosted installation starts from. The normal file must never fall back to demo mode, which
 * would exempt published accounts from two-step sign-in and accept missing secrets; the public demo has its own file
 * and its own project, so it never shares a database with a real installation.
 */
class DeploymentFilesTests {

    @Test
    void theNormalComposeFileIsNoDemoAndNeedsBothSecrets() throws Exception {
        String compose = Files.readString(Path.of("docker-compose.yml"));
        assertThat(compose).contains("DEMO_MODE: ${DEMO_MODE:-false}")
                .contains("JWT_SECRET: ${JWT_SECRET:?").contains("TOTP_ENCRYPTION_KEY: ${TOTP_ENCRYPTION_KEY:?")
                .doesNotContain("DEMO_MODE: ${DEMO_MODE:-true}");
        String example = Files.readString(Path.of(".env.example"));
        assertThat(example).contains("JWT_SECRET=").contains("TOTP_ENCRYPTION_KEY=").contains("openssl rand -base64 32");
        assertThat(Files.readString(Path.of(".gitignore"))).containsPattern("(?m)^\\.env$");
    }

    @Test
    void theDemoHasItsOwnFileProjectAndScan() throws Exception {
        String demo = Files.readString(Path.of("docker-compose.demo.yml"));
        assertThat(demo).containsPattern("(?m)^name: depotly-demo$").contains("DEMO_MODE: \"true\"");
        String zap = Files.readString(Path.of(".github/workflows/zap.yml"));
        assertThat(zap).contains("docker compose -f docker-compose.demo.yml up -d --build")
                .doesNotContainPattern("run: docker compose (up|down|logs)");
    }
}
