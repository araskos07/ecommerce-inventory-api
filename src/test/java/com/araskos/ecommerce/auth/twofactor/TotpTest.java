package com.araskos.ecommerce.auth.twofactor;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TotpTest {

    // The SHA-1 seed of RFC 6238, appendix B
    private static final byte[] SEED = "12345678901234567890".getBytes(StandardCharsets.US_ASCII);

    @Test
    void matchesTheRfc6238TestVectorsCutToSixDigits() {
        // RFC values (8 digits): 94287082, 07081804, 14050471, 89005924, 69279037, 65353130
        assertThat(Totp.code(SEED, Totp.step(Instant.ofEpochSecond(59)))).isEqualTo("287082");
        assertThat(Totp.code(SEED, Totp.step(Instant.ofEpochSecond(1111111109)))).isEqualTo("081804");
        assertThat(Totp.code(SEED, Totp.step(Instant.ofEpochSecond(1111111111)))).isEqualTo("050471");
        assertThat(Totp.code(SEED, Totp.step(Instant.ofEpochSecond(1234567890)))).isEqualTo("005924");
        assertThat(Totp.code(SEED, Totp.step(Instant.ofEpochSecond(2000000000)))).isEqualTo("279037");
        assertThat(Totp.code(SEED, Totp.step(Instant.ofEpochSecond(20000000000L)))).isEqualTo("353130");
    }

    @Test
    void acceptsOneStepEitherSideAndNothingFurther() {
        long now = Totp.step(Instant.ofEpochSecond(1_700_000_000L));
        for (long offset = -1; offset <= 1; offset++) {
            assertThat(Totp.matchingStep(SEED, Totp.code(SEED, now + offset), now, 0)).isEqualTo(now + offset);
        }
        assertThat(Totp.matchingStep(SEED, Totp.code(SEED, now - 2), now, 0)).isEqualTo(-1);
        assertThat(Totp.matchingStep(SEED, Totp.code(SEED, now + 2), now, 0)).isEqualTo(-1);
    }

    @Test
    void aStepThatWasUsedOrAnEarlierOneIsNeverAcceptedAgain() {
        long now = 56_666_666L;
        String code = Totp.code(SEED, now);
        assertThat(Totp.matchingStep(SEED, code, now, now - 1)).isEqualTo(now);
        assertThat(Totp.matchingStep(SEED, code, now, now)).isEqualTo(-1);
        assertThat(Totp.matchingStep(SEED, Totp.code(SEED, now - 1), now, now)).isEqualTo(-1);
        assertThat(Totp.matchingStep(SEED, Totp.code(SEED, now + 1), now, now)).isEqualTo(now + 1);
    }

    @Test
    void ignoresSpacesAndRefusesMalformedCodes() {
        long now = 1000;
        String code = Totp.code(SEED, now);
        assertThat(Totp.matchingStep(SEED, code.substring(0, 3) + " " + code.substring(3), now, 0)).isEqualTo(now);
        for (String bad : new String[]{null, "", "12345", "1234567", "abcdef", "12345a"}) {
            assertThat(Totp.matchingStep(SEED, bad, now, 0)).as(String.valueOf(bad)).isEqualTo(-1);
        }
    }

    @Test
    void writesBase32AndTheAuthenticatorAddress() {
        // RFC 4648 test vectors, without padding
        assertThat(Totp.base32("f".getBytes())).isEqualTo("MY");
        assertThat(Totp.base32("fooba".getBytes())).isEqualTo("MZXW6YTB");
        assertThat(Totp.base32("foobar".getBytes())).isEqualTo("MZXW6YTBOI");
        assertThat(Totp.uri("Depotly", "ana kowalska@shop.test", SEED)).isEqualTo(
                "otpauth://totp/Depotly:ana%20kowalska%40shop.test?secret=GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ"
                        + "&issuer=Depotly&algorithm=SHA1&digits=6&period=30");
        assertThat(Totp.newSecret()).hasSize(20).isNotEqualTo(Totp.newSecret());
    }

    @Test
    void qrCodeIsAnSvgDataAddressWithoutScript() {
        String uri = QrCodes.svgDataUri("otpauth://totp/Depotly:a?secret=ABC");
        assertThat(uri).startsWith("data:image/svg+xml;base64,");
        String svg = new String(Base64.getDecoder().decode(uri.substring(uri.indexOf(',') + 1)), StandardCharsets.UTF_8);
        assertThat(svg).startsWith("<svg").contains("<path").doesNotContain("<script", "href");
    }

    @Test
    void secretsAreEncryptedPerUserAndOnlyReadableWithTheSameKey() {
        SecretCipher cipher = new SecretCipher(new SecretKeySpec(TwoFactorKeyConfig.keyBytes("k".repeat(32), false), "AES"));
        String stored = cipher.encrypt(SEED, 7);
        assertThat(stored).startsWith("v1:").doesNotContain(Totp.base32(SEED));
        assertThat(cipher.encrypt(SEED, 7)).isNotEqualTo(stored);
        assertThat(cipher.decrypt(stored, 7)).isEqualTo(SEED);
        assertThatThrownBy(() -> cipher.decrypt(stored, 8)).isInstanceOf(IllegalStateException.class);
        SecretCipher other = new SecretCipher(new SecretKeySpec(TwoFactorKeyConfig.keyBytes("x".repeat(32), false), "AES"));
        assertThatThrownBy(() -> other.decrypt(stored, 7)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> cipher.decrypt("plain", 7)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void truncatedSealedValuesAreRefusedBeforeDecryption() {
        SecretCipher cipher = new SecretCipher(new SecretKeySpec(TwoFactorKeyConfig.keyBytes("k".repeat(32), false), "AES"));
        for (int length : new int[] {0, 5, 12, 27}) {
            String stored = "v1:" + Base64.getEncoder().encodeToString(new byte[length]);
            assertThatThrownBy(() -> cipher.decrypt(stored, 7)).isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("too short");
        }
    }

    @Test
    void refusesToStartWithoutAnEncryptionKeyOutsideTheDemo() {
        ApplicationContextRunner runner = new ApplicationContextRunner().withUserConfiguration(TwoFactorKeyConfig.class);
        runner.withPropertyValues("app.demo-mode=false").run(context -> assertThat(context.getStartupFailure())
                .rootCause().hasMessageContaining("TOTP_ENCRYPTION_KEY is not set"));
        runner.withPropertyValues("app.demo-mode=false", "app.two-factor.encryption-key=short").run(context ->
                assertThat(context.getStartupFailure()).rootCause().hasMessageContaining("at least 32 characters"));
        runner.withPropertyValues("app.demo-mode=true").run(context -> assertThat(context).hasSingleBean(SecretCipher.class));
        runner.withPropertyValues("app.demo-mode=false", "app.two-factor.encryption-key=" + "k".repeat(40))
                .run(context -> assertThat(context).hasSingleBean(SecretCipher.class));
    }
}
