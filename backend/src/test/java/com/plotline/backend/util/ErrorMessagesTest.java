package com.plotline.backend.util;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.plotline.backend.security.ForbiddenException;

class ErrorMessagesTest {

    @Test
    void onlyMessagesWrittenForPeoplePassThrough() {
        assertThat(ErrorMessages.forApp(new IllegalArgumentException("Enter a date."))).isEqualTo("Enter a date.");
        assertThat(ErrorMessages.forApp(new ForbiddenException("Not yours."))).isEqualTo("Not yours.");
        assertThat(ErrorMessages.forApp(new IllegalStateException("Couldn't read friends of amy"))).isEqualTo(ErrorMessages.GENERIC);
        assertThat(ErrorMessages.forApp(new Exception("The specified key does not exist. (Service: S3, users/amy/x.json)")))
                .isEqualTo(ErrorMessages.GENERIC);
        assertThat(ErrorMessages.forApp(new IllegalArgumentException())).isEqualTo(ErrorMessages.GENERIC);
    }
}
