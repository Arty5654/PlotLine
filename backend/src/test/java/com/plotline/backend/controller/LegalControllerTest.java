package com.plotline.backend.controller;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class LegalControllerTest {

    @Test
    @DisplayName("An HTML file code from Google is served at its own address, with the line Google expects")
    void googleFileVerification() throws Exception {
        LegalController controller = new LegalController(" google1a2b3c4d.html ");

        var file = controller.googleVerificationFile("google1a2b3c4d.html");
        assertThat(file.getStatusCode().value()).isEqualTo(200);
        assertThat(file.getBody()).isEqualTo("google-site-verification: google1a2b3c4d.html");

        // any other google file name isn't ours
        assertThat(controller.googleVerificationFile("googleffff.html").getStatusCode().value()).isEqualTo(404);
        // and a file name isn't put in the homepage as a tag
        assertThat(controller.home().getBody()).doesNotContain("google-site-verification");
    }

    @Test
    @DisplayName("An HTML tag code goes in the homepage; no code or an unsafe one adds nothing")
    void googleTagVerification() throws Exception {
        assertThat(new LegalController("abc_DEF-123").home().getBody())
                .contains("<meta name=\"google-site-verification\" content=\"abc_DEF-123\">");
        assertThat(new LegalController("abc_DEF-123").googleVerificationFile("googleabc.html").getStatusCode().value())
                .isEqualTo(404);
        assertThat(new LegalController("").home().getBody()).doesNotContain("google-site-verification");
        assertThat(new LegalController("\"><script>").home().getBody()).doesNotContain("<script>");
    }
}
