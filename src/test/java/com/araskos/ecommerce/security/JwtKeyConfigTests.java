package com.araskos.ecommerce.security;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import javax.crypto.SecretKey;

import static org.assertj.core.api.Assertions.assertThat;

/** Outside the public demo the application does not start without a signing key. */
class JwtKeyConfigTests {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(JwtKeyConfig.class);

    @Test
    void refusesToStartWithoutJwtSecretOutsideTheDemo() {
        runner.withPropertyValues("app.jwt.secret=", "app.demo-mode=false").run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).rootCause()
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("JWT_SECRET is not set");
        });
        runner.withPropertyValues("app.demo-mode=false").run(context -> assertThat(context).hasFailed());
    }

    @Test
    void refusesAShortSecret() {
        runner.withPropertyValues("app.jwt.secret=too-short", "app.demo-mode=true").run(context ->
                assertThat(context.getStartupFailure()).rootCause().hasMessageContaining("at least 32 characters"));
    }

    @Test
    void theDemoStartsWithARandomKeyAndAConfiguredSecretIsUsedAsIs() {
        runner.withPropertyValues("app.jwt.secret=", "app.demo-mode=true").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(SecretKey.class).getEncoded()).hasSize(48);
        });
        String secret = "a-configured-secret-of-enough-length-0123";
        runner.withPropertyValues("app.jwt.secret=" + secret, "app.demo-mode=false").run(context ->
                assertThat(new String(context.getBean(SecretKey.class).getEncoded())).isEqualTo(secret));
    }
}
