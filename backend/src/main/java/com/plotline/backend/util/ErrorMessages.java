package com.plotline.backend.util;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.plotline.backend.security.ForbiddenException;

/**
 * What the app is told when something fails. Messages written for people (bad input, not allowed)
 * pass through; anything else (a storage error, a bug) becomes a plain "try again", so file names,
 * library errors and other server details never reach the app. The real error belongs in the log.
 */
public final class ErrorMessages {

    private static final Logger log = LoggerFactory.getLogger(ErrorMessages.class);

    private ErrorMessages() {}

    public static final String GENERIC = "Something went wrong. Please try again.";

    public static String forApp(Throwable e) {
        if ((e instanceof IllegalArgumentException || e instanceof ForbiddenException)
                && e.getMessage() != null && !e.getMessage().isBlank()) {
            return e.getMessage();
        }
        log.warn("Request failed (the app was told to try again)", e);
        return GENERIC;
    }
}
