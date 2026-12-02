package com.plotline.backend.social;

import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** what the app shows when a like, reaction or comment can't be saved */
@RestControllerAdvice
public class SocialErrors {

    @ExceptionHandler(PostDeletedException.class)
    public ResponseEntity<Map<String, Object>> deleted(PostDeletedException e) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", e.getMessage(), "success", false));
    }

    @ExceptionHandler(CommentThread.Refused.class)
    public ResponseEntity<Map<String, Object>> refused(CommentThread.Refused e) {
        return ResponseEntity.status(e.status).body(Map.of("error", e.getMessage(), "success", false));
    }
}
