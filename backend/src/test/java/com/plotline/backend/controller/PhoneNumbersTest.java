package com.plotline.backend.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.plotline.backend.service.SmsService;

/** Phone numbers: what's accepted, what the logs show, what the app is told when a text can't go out. */
class PhoneNumbersTest {

    @Test
    @DisplayName("A US number with or without +1, spaces or dashes becomes its 10 digits")
    void tenDigits() {
        for (String typed : new String[] { "5555550123", "+15555550123", "15555550123", "(555) 555-0123", "+1 555-555-0123" }) {
            assertThat(SmsService.tenDigits(typed)).as(typed).isEqualTo("5555550123");
        }
        for (String bad : new String[] { "", "555555012", "55555501234", "25555550123", "+44 20 7946 0958" }) {
            assertThatThrownBy(() -> SmsService.tenDigits(bad)).as(bad).isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> SmsService.tenDigits(null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("Logs show only the last 4 digits")
    void mask() {
        assertThat(SmsService.mask("+15555550123")).isEqualTo("***-***-0123");
        assertThat(SmsService.mask(null)).isEqualTo("(no number)");
    }

    @Test
    @DisplayName("Twilio's refusals become a reason the user can act on")
    void twilioMessages() {
        assertThat(SmsController.twilioMessage(60200)).containsIgnoringCase("number");
        assertThat(SmsController.twilioMessage(60203)).startsWith("Too many");
        assertThat(SmsController.twilioMessage(60205)).contains("can't receive");
        assertThat(SmsController.twilioMessage(null)).startsWith("Couldn't send");
        assertThat(SmsController.twilioMessage(99999)).startsWith("Couldn't send");
    }

    @Test
    @DisplayName("The verify screen gets the account's number as 10 digits")
    void phoneForApp() {
        assertThat(AuthController.phoneForApp("5555550123")).isEqualTo("5555550123");
        assertThat(AuthController.phoneForApp("+1 (555) 555-0123")).isEqualTo("5555550123");
        assertThat(AuthController.phoneForApp("+44 20 7946 0958")).isEqualTo("442079460958");
    }
}
