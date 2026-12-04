package com.plotline.backend.controller;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/**
 * Public homepage, Terms of Service and Privacy Policy pages (src/main/resources/legal).
 * The app opens the legal pages, /privacy is the privacy policy URL for App Store Connect,
 * and / is the homepage for the Google OAuth consent screen.
 */
@RestController
public class LegalController {

    public static final String TERMS_VERSION = com.plotline.backend.util.LegalTerms.CURRENT_VERSION;

    /** Google Search Console's "HTML file" names look like google1a2b3c4d.html. */
    public static final String GOOGLE_FILE_PATTERN = "google[A-Za-z0-9_-]+\\.html";

    // Google Search Console's code, which proves this site is ours to Google. Either an "HTML tag"
    // code (goes in the homepage) or an "HTML file" name (served at /<that name>).
    private final String googleTagCode;
    private final String googleFileName;

    public LegalController(@Value("${GOOGLE_SITE_VERIFICATION:}") String googleSiteVerification) {
        String code = googleSiteVerification == null ? "" : googleSiteVerification.trim();
        // the code goes into a page, so only take the letters, digits, "-" and "_" Google uses
        this.googleFileName = code.matches(GOOGLE_FILE_PATTERN) ? code : "";
        this.googleTagCode = code.matches("[A-Za-z0-9_-]+") ? code : "";
    }

    @GetMapping(value = "/", produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> home() throws IOException {
        String html = new ClassPathResource("legal/home.html").getContentAsString(StandardCharsets.UTF_8);
        String tag = googleTagCode.isEmpty() ? ""
                : "<meta name=\"google-site-verification\" content=\"" + googleTagCode + "\">";
        return ResponseEntity.ok().contentType(MediaType.TEXT_HTML).body(html.replace("<!--GOOGLE_SITE_VERIFICATION-->", tag));
    }

    // the "HTML file" method: Google fetches /google1a2b3c4d.html and expects this exact line
    @GetMapping(value = "/{file:" + GOOGLE_FILE_PATTERN + "}", produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> googleVerificationFile(@PathVariable("file") String file) {
        if (googleFileName.isEmpty() || !googleFileName.equals(file)) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok().contentType(MediaType.TEXT_HTML).body("google-site-verification: " + googleFileName);
    }

    @GetMapping(value = "/terms", produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> terms() throws IOException {
        return page("legal/terms.html");
    }

    @GetMapping(value = "/privacy", produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> privacy() throws IOException {
        return page("legal/privacy.html");
    }

    private static ResponseEntity<String> page(String path) throws IOException {
        String html = new ClassPathResource(path).getContentAsString(StandardCharsets.UTF_8);
        return ResponseEntity.ok().contentType(MediaType.TEXT_HTML).body(html);
    }
}
