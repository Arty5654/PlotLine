package com.plotline.backend.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.plaid.client.request.PlaidApi;
import com.plotline.backend.categorize.UserCategoryStore;
import com.plotline.backend.plaid.PlaidCursorStore;
import com.plotline.backend.plaid.TokenStore;
import com.plotline.backend.service.FriendsFeedService;
import com.plotline.backend.service.LongTermGoalsService;
import com.plotline.backend.service.S3Service;
import com.plotline.backend.service.SmsService;
import com.plotline.backend.service.WeeklyGoalsService;
import com.plotline.backend.testsupport.InMemoryS3Client;
import io.github.cdimascio.dotenv.Dotenv;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import software.amazon.awssdk.services.s3.S3Client;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/**
 * The whole backend (real controllers, services, auth filter and ownership checks) against an
 * in-memory S3. Only things that would reach AWS/Twilio/Plaid directly are mocked.
 * Walks through: sign up, use your data, get blocked from others', befriend, refresh, delete.
 */
@SpringBootTest(properties = {"plotline.ratelimit.enabled=false", "plotline.membership.required=false", // these have their own tests
        "GOOGLE_SITE_VERIFICATION=test-code_123"})
@AutoConfigureMockMvc
@Import(FullStackAuthFlowTest.InMemoryStorage.class)
class FullStackAuthFlowTest {

    @TestConfiguration
    static class InMemoryStorage {
        @Bean
        @Primary
        S3Client inMemoryS3() {
            return new InMemoryS3Client();
        }
    }

    // these build their own AWS/Twilio/Plaid clients, so keep them out of the test
    @MockitoBean private TokenStore tokenStore;
    @MockitoBean private PlaidCursorStore plaidCursorStore;
    @MockitoBean private UserCategoryStore userCategoryStore;
    @MockitoBean private S3Service s3Service;
    @MockitoBean private FriendsFeedService friendsFeedService;
    @MockitoBean private SmsService smsService;
    @MockitoBean private WeeklyGoalsService weeklyGoalsService;
    @MockitoBean private LongTermGoalsService longTermGoalsService;
    @MockitoBean private PlaidApi plaidApi;

    @Autowired private MockMvc mockMvc;
    @Autowired private com.plotline.backend.service.AuthService authService;
    private final ObjectMapper objectMapper = new ObjectMapper();

    // the API key filter is active if a key is configured locally
    private static final String API_KEY = resolveApiKey();

    private static String resolveApiKey() {
        String key = System.getenv("PLOTLINE_API_KEY");
        return key != null && !key.isBlank() ? key : Dotenv.configure().ignoreIfMissing().load().get("PLOTLINE_API_KEY");
    }

    private MockHttpServletRequestBuilder withKey(MockHttpServletRequestBuilder request) {
        return API_KEY == null || API_KEY.isBlank() ? request : request.header("X-API-Key", API_KEY);
    }

    private MockHttpServletRequestBuilder as(String token, MockHttpServletRequestBuilder request) {
        return withKey(request).header("Authorization", "Bearer " + token);
    }

    private JsonNode call(MockHttpServletRequestBuilder request, int expectedStatus) throws Exception {
        MvcResult result = mockMvc.perform(request).andReturn();
        assertThat(result.getResponse().getStatus())
                .as("%s %s", result.getRequest().getMethod(), result.getRequest().getRequestURI())
                .isEqualTo(expectedStatus);
        String body = result.getResponse().getContentAsString();
        return body.isBlank() || !body.trim().startsWith("{") ? null : objectMapper.readTree(body);
    }

    private String signUp(String username, String email) throws Exception {
        JsonNode response = call(withKey(post("/auth/signup")).contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("username", username, "email", email,
                        "phone", "5555550123", "password", "Password1", "acceptedTerms", true))), 200);
        assertThat(response.get("success").asBoolean()).as("sign up %s: %s", username, response).isTrue();
        return response.get("token").asText();
    }

    // what the real SmsService does when Twilio approves a code (SmsService is mocked here)
    private void markPhoneVerified(String username) {
        authService.updateUserRecord(username, r -> r.setIsVerified(true));
    }

    private MockHttpServletRequestBuilder json(String token, MockHttpServletRequestBuilder request, Object body) throws Exception {
        return as(token, request).contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(body));
    }

    @Test
    @DisplayName("Sign up, stay in your own lane, befriend, refresh, delete")
    void fullFlow() throws Exception {
        when(tokenStore.listAccessTokens(anyString())).thenReturn(Map.of());

        String alice = signUp("alice", "alice@mail.com");
        String bob = signUp("bob", "bob@mail.com");
        markPhoneVerified("alice");
        markPhoneVerified("bob");

        // your own data works; no token or someone else's data doesn't
        call(as(alice, get("/friends/get-friends").param("username", "alice")), 200);
        call(withKey(get("/friends/get-friends").param("username", "alice")), 401);
        call(as(bob, get("/friends/get-friends").param("username", "alice")), 403);
        call(as(alice, get("/profile/get-phone").param("username", "bob")), 403);

        // bob's grocery lists are bob's
        call(json(bob, post("/api/groceryLists/create-grocery-list"),
                Map.of("username", "bob", "name", "Bob's list", "items", java.util.List.of())), 200);
        call(as(alice, get("/api/groceryLists/get-grocery-lists/bob")), 403);
        call(json(alice, post("/api/groceryLists/create-grocery-list"),
                Map.of("username", "bob", "name", "Planted", "items", java.util.List.of())), 403);

        // bob fills in his profile; alice can't overwrite it
        call(json(bob, put("/profile/save-user"),
                Map.of("username", "bob", "name", "Bob Builder", "birthday", "2000-01-01", "city", "Boston")), 200);
        call(json(alice, put("/profile/save-user"),
                Map.of("username", "bob", "name", "Hacked", "birthday", "2000-01-01", "city", "Nowhere")), 403);

        // strangers only see a username
        JsonNode stranger = call(as(alice, get("/profile/get-user").param("username", "bob")), 200);
        assertThat(stranger.path("name").isMissingNode() || stranger.path("name").isNull()).isTrue();
        assertThat(stranger.path("city").isMissingNode() || stranger.path("city").isNull()).isTrue();

        // friendship: alice asks, can't accept for bob, bob accepts
        call(json(alice, put("/friends/request"),
                Map.of("senderUsername", "alice", "receiverUsername", "bob", "status", "PENDING")), 200);
        call(json(alice, put("/friends/request"),
                Map.of("senderUsername", "alice", "receiverUsername", "bob", "status", "ACCEPTED")), 403);
        call(json(bob, put("/friends/request"),
                Map.of("senderUsername", "alice", "receiverUsername", "bob", "status", "ACCEPTED")), 200);
        JsonNode friends = call(as(alice, get("/friends/get-friends").param("username", "alice")), 200);
        assertThat(friends.get("friends").toString()).contains("bob");
        // friends see the full profile
        JsonNode friendView = call(as(alice, get("/profile/get-user").param("username", "bob")), 200);
        assertThat(friendView.get("name").asText()).isEqualTo("Bob Builder");
        assertThat(friendView.get("city").asText()).isEqualTo("Boston");

        // refresh gives a working token
        JsonNode refreshed = call(as(alice, post("/auth/refresh")), 200);
        String aliceFresh = refreshed.get("token").asText();
        call(as(aliceFresh, get("/friends/get-friends").param("username", "alice")), 200);

        // delete alice: her tokens stop working, bob no longer lists her
        call(json(alice, post("/auth/delete-account"), Map.of()), 200);
        call(as(alice, get("/friends/get-friends").param("username", "alice")), 401);
        call(as(aliceFresh, post("/auth/refresh")), 401);
        JsonNode bobsFriends = call(as(bob, get("/friends/get-friends").param("username", "bob")), 200);
        assertThat(bobsFriends.get("friends").toString()).doesNotContain("alice");

        // someone new takes the name "alice": the old tokens still can't get in
        Thread.sleep(1100); // tokens record time to the second
        String newAlice = signUp("alice", "new-alice@mail.com");
        markPhoneVerified("alice");
        call(as(newAlice, get("/friends/get-friends").param("username", "alice")), 200);
        call(as(aliceFresh, get("/friends/get-friends").param("username", "alice")), 401);
    }

    private String signIn(String username, String password) throws Exception {
        JsonNode response = call(withKey(post("/auth/signin")).contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("username", username, "password", password))), 200);
        assertThat(response.get("success").asBoolean()).as("sign in %s", username).isTrue();
        return response.get("token").asText();
    }

    private void works(String token, String username) throws Exception {
        call(as(token, get("/friends/get-friends").param("username", username)), 200);
    }

    private void signedOut(String token, String username) throws Exception {
        call(as(token, get("/friends/get-friends").param("username", username)), 401);
        call(as(token, post("/auth/refresh")), 401); // and can't be swapped for a fresh one
    }

    @Test
    @DisplayName("Signing out, a new password and \"Sign out everywhere\" stop old login tokens")
    void oldTokensStopWorking() throws Exception {
        String phone = signUp("hank", "hank@mail.com");
        markPhoneVerified("hank");
        String ipad = signIn("hank", "Password1");
        String laptop = signIn("hank", "Password1");

        // signing out on the phone: only the phone's token stops working
        JsonNode out = call(as(phone, post("/auth/sign-out")), 200);
        assertThat(out.get("success").asBoolean()).isTrue();
        signedOut(phone, "hank");
        works(ipad, "hank");
        works(laptop, "hank");

        // a new password signs out every device; the one that changed it gets a fresh token
        JsonNode changed = call(json(ipad, post("/auth/change-password"),
                Map.of("username", "hank", "oldPassword", "Password1", "newPassword", "Password2")), 200);
        assertThat(changed.get("success").asBoolean()).isTrue();
        String ipadFresh = changed.get("token").asText();
        signedOut(ipad, "hank");
        signedOut(laptop, "hank");
        works(ipadFresh, "hank");

        // "Sign out everywhere": every token stops, this device's too; signing in again works
        String laptopAgain = signIn("hank", "Password2");
        JsonNode everywhere = call(as(ipadFresh, post("/auth/sign-out-everywhere")), 200);
        assertThat(everywhere.get("success").asBoolean()).isTrue();
        signedOut(ipadFresh, "hank");
        signedOut(laptopAgain, "hank");
        String afterwards = signIn("hank", "Password2");
        works(afterwards, "hank");

        // resetting a forgotten password with a texted code signs out every device too
        when(smsService.verifyCode(anyString(), anyString(), anyString())).thenReturn(true);
        JsonNode reset = call(withKey(post("/auth/change-password-code")).contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("username", "hank", "code", "123456", "newPassword", "Password3"))), 200);
        assertThat(reset.get("success").asBoolean()).isTrue();
        signedOut(afterwards, "hank");
        works(reset.get("token").asText(), "hank");
        works(signIn("hank", "Password3"), "hank");
    }

    @Test
    @DisplayName("An account still finishing setup can sign out")
    void signOutDuringSetup() throws Exception {
        String token = signUp("ivy", "ivy@mail.com"); // phone not verified yet
        call(as(token, get("/friends/get-friends").param("username", "ivy")), 403);
        call(as(token, post("/auth/sign-out")), 200);
        call(as(token, post("/auth/refresh")), 401);
    }

    @Test
    @DisplayName("Terms: public pages, required at sign-up, one-time acceptance for everyone else")
    void termsFlow() throws Exception {
        // the pages are public: no login token or API key (App Store Connect links to /privacy)
        MvcResult terms = mockMvc.perform(get("/terms")).andReturn();
        assertThat(terms.getResponse().getStatus()).isEqualTo(200);
        assertThat(terms.getResponse().getContentAsString()).contains("Terms of Service", "18");
        MvcResult privacy = mockMvc.perform(get("/privacy")).andReturn();
        assertThat(privacy.getResponse().getStatus()).isEqualTo(200);
        assertThat(privacy.getResponse().getContentAsString()).contains("Privacy Policy", "Plaid");
        // the homepage too (the Google OAuth consent screen links to it), with Google's site verification tag
        MvcResult home = mockMvc.perform(get("/")).andReturn();
        assertThat(home.getResponse().getStatus()).isEqualTo(200);
        assertThat(home.getResponse().getContentAsString()).contains("PlotLine", "Google Calendar", "href=\"/privacy\"",
                "<meta name=\"google-site-verification\" content=\"test-code_123\">");
        // Google's verification file address needs no login either (404: this test uses a tag code)
        assertThat(mockMvc.perform(get("/google1a2b3c4d.html")).andReturn().getResponse().getStatus()).isEqualTo(404);

        // sign-up without agreeing is refused
        JsonNode refused = call(withKey(post("/auth/signup")).contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("username", "carol", "email", "carol@mail.com",
                        "phone", "5555550123", "password", "Password1"))), 200);
        assertThat(refused.get("success").asBoolean()).isFalse();
        assertThat(refused.get("error").asText()).contains("Terms of Service");
        assertThat(authService.userExists("carol")).isFalse();

        // agreeing at sign-up is recorded, so sign-in doesn't ask again
        String carol = signUp("carol", "carol@mail.com");
        assertThat(authService.getUserRecord("carol").getTermsVersion())
                .isEqualTo(com.plotline.backend.controller.LegalController.TERMS_VERSION);
        assertThat(authService.getUserRecord("carol").getTermsAcceptedAt()).isNotNull();
        JsonNode signIn = call(withKey(post("/auth/signin")).contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"carol\",\"password\":\"Password1\"}"), 200);
        assertThat(signIn.get("needsTerms").asBoolean()).isFalse();

        // an existing account that never agreed (or agreed to an older version) is asked once
        authService.updateUserRecord("carol", r -> r.setTermsVersion("2025-01-01"));
        JsonNode refreshed = call(as(carol, post("/auth/refresh")), 200);
        assertThat(refreshed.get("needsTerms").asBoolean()).isTrue();

        JsonNode accepted = call(as(carol, post("/auth/accept-terms")), 200);
        assertThat(accepted.get("success").asBoolean()).isTrue();
        assertThat(call(as(carol, post("/auth/refresh")), 200).get("needsTerms").asBoolean()).isFalse();

        // accepting needs a signed-in user
        call(withKey(post("/auth/accept-terms")), 401);
    }

    @Test
    @DisplayName("Unfinished setup (phone verification, terms) blocks the app on the server, not just in the UI")
    void setupStepsAreEnforced() throws Exception {
        when(smsService.verifyCode(anyString(), anyString(), anyString())).thenReturn(true);
        String dave = signUp("dave", "dave@mail.com");

        // closing and reopening the app doesn't help: the server itself refuses until the phone is verified
        JsonNode blocked = call(as(dave, get("/friends/get-friends").param("username", "dave")), 403);
        assertThat(blocked.get("error").asText()).isEqualTo("Needs Verification");
        JsonNode refreshed = call(as(dave, post("/auth/refresh")), 200);
        assertThat(refreshed.get("error").asText()).isEqualTo("Needs Verification");
        // the verify screen is filled in with the number they signed up with, even after a restart
        assertThat(refreshed.path("phone").asText()).isEqualTo("5555550123");
        JsonNode signIn = call(withKey(post("/auth/signin")).contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("username", "dave", "password", "Password1"))), 200);
        assertThat(signIn.path("phone").asText()).isEqualTo("5555550123");

        // the verification step itself is reachable
        call(json(dave, post("/sms/verify-code"),
                Map.of("phoneNumber", "5555550123", "code", "123456", "username", "dave")), 200);
        markPhoneVerified("dave");
        call(as(dave, get("/friends/get-friends").param("username", "dave")), 200);
        JsonNode verified = call(as(dave, post("/auth/refresh")), 200);
        assertThat(verified.path("error").isNull()).isTrue();
        assertThat(verified.path("phone").isNull()).as("only sent while verification is needed").isTrue();

        // same for the terms: an outdated acceptance blocks everything except accepting them
        authService.updateUserRecord("dave", r -> r.setTermsVersion("2025-01-01"));
        JsonNode needsTerms = call(as(dave, get("/friends/get-friends").param("username", "dave")), 403);
        assertThat(needsTerms.get("error").asText()).isEqualTo("Needs Terms");
        call(as(dave, post("/auth/accept-terms")), 200);
        call(as(dave, get("/friends/get-friends").param("username", "dave")), 200);
    }

    @Test
    @DisplayName("Sign-up refuses usernames that break the rule (no account is created)")
    void signUpUsernameRule() throws Exception {
        for (String bad : new String[]{"bob/grocery", "ab", "john.smith", "x".repeat(31)}) {
            JsonNode response = call(withKey(post("/auth/signup")).contentType(MediaType.APPLICATION_JSON)
                    .content(objectMapper.writeValueAsString(Map.of("username", bad, "email", "u" + bad.hashCode() + "@mail.com",
                            "phone", "5555550123", "password", "Password1", "acceptedTerms", true))), 200);
            assertThat(response.get("success").asBoolean()).as(bad).isFalse();
            assertThat(response.get("error").asText()).isEqualTo(com.plotline.backend.service.AuthService.USERNAME_RULES);
        }
        assertThat(authService.userExists("bob/grocery")).isFalse();
    }

    @Test
    @DisplayName("Sign-up refuses weak passwords and malformed emails (no account is created)")
    void signUpPasswordAndEmailRules() throws Exception {
        record Attempt(String email, String password, String expectedError) { }
        for (Attempt attempt : new Attempt[]{
                new Attempt("weak@mail.com", "password", com.plotline.backend.service.AuthService.PASSWORD_RULES),
                new Attempt("weak@mail.com", "Pass1", com.plotline.backend.service.AuthService.PASSWORD_RULES),
                new Attempt("not-an-email", "Password1", com.plotline.backend.service.AuthService.EMAIL_RULES),
                new Attempt("me@example", "Password1", com.plotline.backend.service.AuthService.EMAIL_RULES)}) {
            JsonNode response = call(withKey(post("/auth/signup")).contentType(MediaType.APPLICATION_JSON)
                    .content(objectMapper.writeValueAsString(Map.of("username", "ruletester", "email", attempt.email(),
                            "phone", "5555550123", "password", attempt.password(), "acceptedTerms", true))), 200);
            assertThat(response.get("success").asBoolean()).as(attempt.toString()).isFalse();
            assertThat(response.get("error").asText()).isEqualTo(attempt.expectedError());
        }
        assertThat(authService.userExists("ruletester")).isFalse();
    }

    @Test
    @DisplayName("Changing your password to a weak one is refused")
    void changePasswordRule() throws Exception {
        String erin = signUp("erin", "erin@mail.com");
        markPhoneVerified("erin");

        JsonNode response = call(json(erin, post("/auth/change-password"),
                Map.of("username", "erin", "oldPassword", "Password1", "newPassword", "weak")), 200);

        assertThat(response.get("success").asBoolean()).isFalse();
        assertThat(response.get("error").asText()).isEqualTo(com.plotline.backend.service.AuthService.PASSWORD_RULES);
    }

    @Test
    @DisplayName("The new password can't be the current one (with the current password or a texted code); a different one works")
    void changePasswordMustDiffer() throws Exception {
        when(smsService.verifyCode(anyString(), anyString(), anyString())).thenReturn(true);
        String fay = signUp("fay", "fay@mail.com");
        markPhoneVerified("fay");

        JsonNode same = call(json(fay, post("/auth/change-password"),
                Map.of("username", "fay", "oldPassword", "Password1", "newPassword", "Password1")), 200);
        assertThat(same.get("success").asBoolean()).isFalse();
        assertThat(same.get("error").asText()).isEqualTo(com.plotline.backend.service.AuthService.SAME_PASSWORD);

        JsonNode sameByCode = call(withKey(post("/auth/change-password-code")).contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("username", "fay", "code", "123456", "newPassword", "Password1"))), 200);
        assertThat(sameByCode.get("error").asText()).isEqualTo(com.plotline.backend.service.AuthService.SAME_PASSWORD);

        // a wrong current password is still reported as wrong, not as "the same"
        JsonNode wrongOld = call(json(fay, post("/auth/change-password"),
                Map.of("username", "fay", "oldPassword", "Nope12345", "newPassword", "Nope12345")), 200);
        assertThat(wrongOld.get("error").asText()).isEqualTo("Incorrect old password");

        JsonNode changed = call(json(fay, post("/auth/change-password"),
                Map.of("username", "fay", "oldPassword", "Password1", "newPassword", "Different2")), 200);
        assertThat(changed.get("success").asBoolean()).isTrue();
    }
}
