package com.plotline.backend.plaid;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.plotline.backend.testsupport.InMemoryS3Client;

import software.amazon.awssdk.services.s3.model.GetObjectRequest;

class S3TokenStoreTest {

    private final InMemoryS3Client s3 = new InMemoryS3Client();
    private final String key = newKey();

    private static String newKey() {
        byte[] raw = new byte[32];
        new SecureRandom().nextBytes(raw);
        return Base64.getEncoder().encodeToString(raw);
    }

    // a fresh store has an empty cache, like a new server machine
    private S3TokenStore store(String withKey) {
        return new S3TokenStore(s3, new TokenCipher(withKey));
    }

    private String saved(String username) {
        return s3.getObjectAsBytes(GetObjectRequest.builder()
                .bucket("plotline-database-bucket").key("plaid/tokens/" + username + ".json").build())
                .asString(StandardCharsets.UTF_8);
    }

    @Test
    void tokensAreSavedEncrypted() {
        store(key).saveAccessToken("amy", "item-1", "access-sandbox-secret-1");
        store(key).saveAccessToken("amy", "item-2", "access-sandbox-secret-2");

        String file = saved("amy");
        assertFalse(file.contains("access-sandbox-secret"), file);
        assertTrue(file.contains("enc:v1:"), file);

        // a new machine opens them, and both banks are still there
        assertEquals(Map.of("item-1", "access-sandbox-secret-1", "item-2", "access-sandbox-secret-2"),
                store(key).listAccessTokens("amy"));
        assertEquals("amy", store(key).usernameForItem("item-1"));
    }

    @Test
    void oldPlainTokensStillWorkAndGetEncrypted() {
        s3.putRaw("plaid/tokens/bob.json", "{\"item-9\":\"access-sandbox-old\"}".getBytes(StandardCharsets.UTF_8));

        assertEquals("access-sandbox-old", store(key).getAccessToken("bob", "item-9"));
        assertFalse(saved("bob").contains("access-sandbox-old"), "re-saved encrypted after the first read");
        assertEquals("access-sandbox-old", store(key).getAccessToken("bob", "item-9"));
    }

    @Test
    void wrongOrMissingKeyCantOpenThem() {
        store(key).saveAccessToken("cat", "item-1", "access-sandbox-cat");

        assertNull(store(newKey()).getAccessToken("cat", "item-1"));
        assertNull(store(null).getAccessToken("cat", "item-1"));

        // a store that can't open a token leaves it saved when the user links another bank
        store(null).saveAccessToken("cat", "item-2", "access-sandbox-cat-2");
        assertEquals("access-sandbox-cat", store(key).getAccessToken("cat", "item-1"));
    }

    @Test
    void aTokenCopiedToAnotherUserWontOpen() {
        store(key).saveAccessToken("dan", "item-1", "access-sandbox-dan");
        s3.putRaw("plaid/tokens/eve.json", saved("dan").getBytes(StandardCharsets.UTF_8));

        assertNull(store(key).getAccessToken("eve", "item-1"));
        assertEquals("access-sandbox-dan", store(key).getAccessToken("dan", "item-1"));
    }

    @Test
    void savingKeepsOtherUsersItems() {
        store(key).saveAccessToken("fay", "item-f", "access-sandbox-fay");
        store(key).saveAccessToken("gus", "item-g", "access-sandbox-gus"); // different machine, empty cache

        assertEquals("fay", store(key).usernameForItem("item-f"));
        assertEquals("gus", store(key).usernameForItem("item-g"));
    }

    @Test
    void badKeyIsRefused() {
        assertThrows(IllegalStateException.class, () -> new TokenCipher("not base64!!"));
        assertThrows(IllegalStateException.class, () -> new TokenCipher(Base64.getEncoder().encodeToString(new byte[16])));
    }
}
