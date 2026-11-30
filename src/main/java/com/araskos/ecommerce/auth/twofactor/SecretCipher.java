package com.araskos.ecommerce.auth.twofactor;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * Encrypts authenticator secrets for storage with AES-256-GCM. Each value gets a fresh 12-byte nonce, and the
 * user id is bound in as associated data, so a secret copied into the row of another account does not decrypt.
 * Stored form: "v1:" + Base64(nonce, then ciphertext with tag).
 */
public class SecretCipher {

    private static final String PREFIX = "v1:";
    private static final int NONCE_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final SecretKey key;

    public SecretCipher(SecretKey key) {
        this.key = key;
    }

    public String encrypt(byte[] secret, long userId) {
        try {
            byte[] nonce = new byte[NONCE_BYTES];
            RANDOM.nextBytes(nonce);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, nonce));
            cipher.updateAAD(aad(userId));
            byte[] sealed = cipher.doFinal(secret);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            out.writeBytes(nonce);
            out.writeBytes(sealed);
            return PREFIX + Base64.getEncoder().encodeToString(out.toByteArray());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Could not encrypt the authenticator secret", e);
        }
    }

    /** The secret, or IllegalStateException when the value was not sealed with this key for this user. */
    public byte[] decrypt(String stored, long userId) {
        if (stored == null || !stored.startsWith(PREFIX)) {
            throw new IllegalStateException("Unknown authenticator secret format");
        }
        try {
            byte[] all = Base64.getDecoder().decode(stored.substring(PREFIX.length()));
            if (all.length < NONCE_BYTES + TAG_BITS / Byte.SIZE) {
                throw new IllegalStateException("The authenticator secret is too short to be a sealed value");
            }
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, all, 0, NONCE_BYTES));
            cipher.updateAAD(aad(userId));
            return cipher.doFinal(all, NONCE_BYTES, all.length - NONCE_BYTES);
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new IllegalStateException("The authenticator secret cannot be read with the configured key", e);
        }
    }

    private static byte[] aad(long userId) {
        return ("depotly-totp:" + userId).getBytes(StandardCharsets.UTF_8);
    }
}
