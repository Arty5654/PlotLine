package com.plotline.backend.plaid;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import io.github.cdimascio.dotenv.Dotenv;

/**
 * Encrypts Plaid bank tokens before they're saved, so someone who can read the storage bucket still
 * can't use them. The key lives only in the PLAID_TOKEN_KEY secret (32 random bytes, base64), never
 * next to the data.
 *
 * Saved form: "enc:v1:" + base64(12-byte nonce + AES-256-GCM ciphertext). Each token is tied to its
 * user and bank login, so a token copied into someone else's file won't open.
 *
 * Without a key (local runs, tests, or before the secret is set) tokens stay as they were and an
 * error is logged once; tokens saved before this change are plain text and still read.
 */
@Component
public class TokenCipher {
    private static final Logger log = LoggerFactory.getLogger(TokenCipher.class);

    static final String KEY_NAME = "PLAID_TOKEN_KEY";
    static final String PREFIX = "enc:v1:";
    private static final int NONCE_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final SecretKeySpec key; // null: no key set, tokens are saved as they are

    public TokenCipher() {
        this(readKey());
        if (key == null) {
            log.error("{} is not set: Plaid bank tokens will be saved unencrypted", KEY_NAME);
        }
    }

    /** base64 of a 32-byte key, or null/blank for none */
    public TokenCipher(String base64Key) {
        if (base64Key == null || base64Key.isBlank()) {
            this.key = null;
            return;
        }
        byte[] raw;
        try {
            raw = Base64.getDecoder().decode(base64Key.trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException(KEY_NAME + " must be base64", e);
        }
        if (raw.length != 32) {
            throw new IllegalStateException(KEY_NAME + " must be 32 bytes (base64 of `openssl rand 32`)");
        }
        this.key = new SecretKeySpec(raw, "AES");
    }

    private static String readKey() {
        String value = System.getenv(KEY_NAME);
        if (value != null && !value.isBlank()) return value;
        return Dotenv.configure().ignoreIfMissing().load().get(KEY_NAME);
    }

    public boolean hasKey() {
        return key != null;
    }

    public static boolean isSealed(String stored) {
        return stored != null && stored.startsWith(PREFIX);
    }

    /** the form to save: encrypted when there's a key, otherwise unchanged */
    public String seal(String token, String username, String itemId) {
        if (token == null || key == null || isSealed(token)) return token;
        try {
            byte[] nonce = new byte[NONCE_BYTES];
            RANDOM.nextBytes(nonce);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, nonce));
            cipher.updateAAD(context(username, itemId));
            byte[] sealed = cipher.doFinal(token.getBytes(StandardCharsets.UTF_8));
            byte[] out = new byte[nonce.length + sealed.length];
            System.arraycopy(nonce, 0, out, 0, nonce.length);
            System.arraycopy(sealed, 0, out, nonce.length, sealed.length);
            return PREFIX + Base64.getEncoder().encodeToString(out);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Couldn't encrypt the bank token", e);
        }
    }

    /** the usable token; plain text saved before encryption passes through; null if it can't be opened */
    public String open(String stored, String username, String itemId) {
        if (!isSealed(stored)) return stored;
        if (key == null) {
            log.error("A Plaid token for {} is encrypted but {} is not set", username, KEY_NAME);
            return null;
        }
        try {
            byte[] in = Base64.getDecoder().decode(stored.substring(PREFIX.length()));
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, in, 0, NONCE_BYTES));
            cipher.updateAAD(context(username, itemId));
            byte[] plain = cipher.doFinal(in, NONCE_BYTES, in.length - NONCE_BYTES);
            return new String(plain, StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            log.error("Couldn't decrypt a Plaid token for {} (item {}): wrong key or damaged", username, itemId);
            return null;
        }
    }

    private static byte[] context(String username, String itemId) {
        return ("plaid-token:" + username + ":" + itemId).getBytes(StandardCharsets.UTF_8);
    }
}
