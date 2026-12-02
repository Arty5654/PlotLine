package com.plotline.backend.controller;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;

import com.plotline.backend.dto.SmsRequest;
import com.plotline.backend.dto.SmsResponse;
import com.plotline.backend.dto.VerificationRequest;
import com.plotline.backend.service.AuthService;
import com.plotline.backend.service.SmsService;

import com.twilio.twiml.voice.Sms;

import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;

@RestController
@RequestMapping("/sms")
public class SmsController {
    private static final Logger log = LoggerFactory.getLogger(SmsController.class);


  @Autowired
  private final SmsService smsService;
  private final AuthService authService;
  public SmsController(SmsService smsService, AuthService authService) {
    this.authService = authService;
    this.smsService = smsService;
  }

  @PostMapping("/send-verification")
  public ResponseEntity<SmsResponse> sendVerification(@RequestBody String rawBody) {
    String raw = null;
    try {
        JsonNode jsonNode = new ObjectMapper().readTree(rawBody);
        raw = jsonNode.path("toNumber").asText("");
        if (raw.isBlank()) {
            log.warn("Code request without a phone number");
            return ResponseEntity.badRequest().body(new SmsResponse("Enter your phone number.", false));
        }
        smsService.sendVerificationCode(raw);
        return ResponseEntity.ok(new SmsResponse("Verification code sent", true));

    } catch (IllegalArgumentException e) {
        log.warn("Code request for a number that isn't 10 US digits: {}", SmsService.mask(raw));
        return ResponseEntity.badRequest().body(new SmsResponse("Enter a 10-digit US phone number.", false));
    } catch (com.twilio.exception.ApiException e) {
        // Twilio's own reason, so a failed send can be explained from the logs
        log.warn("Twilio refused a code for {}: code {} \"{}\" (HTTP {})",
            SmsService.mask(raw), e.getCode(), e.getMessage(), e.getStatusCode());
        return ResponseEntity.badRequest().body(new SmsResponse(twilioMessage(e.getCode()), false));
    } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
        log.warn("Code request with a body that isn't JSON: {}", e.getOriginalMessage());
        return ResponseEntity.badRequest().body(new SmsResponse("Couldn't read the request.", false));
    } catch (Exception e) {
        log.error("Sending a code to {} failed", SmsService.mask(raw), e);
        return ResponseEntity.badRequest().body(new SmsResponse("Couldn't send the code right now. Try again in a minute.", false));
    }
  }

  /** what the app shows for Twilio's error codes (twilio.com/docs/api/errors) */
  static String twilioMessage(Integer code) {
    if (code == null) return "Couldn't send the code right now. Try again in a minute.";
    return switch (code) {
        case 60200, 21211, 21217 -> "That phone number isn't valid. Check it and try again.";
        case 60203 -> "Too many codes were sent to this number. Try again in 10 minutes.";
        case 60205, 21614, 21408 -> "That number can't receive text messages. Use a mobile number.";
        case 60410, 60605, 60220, 21610 -> "Texts to this number are blocked. Try a different number.";
        case 20429 -> "Too many requests right now. Try again in a minute.";
        default -> "Couldn't send the code right now. Try again in a minute.";
    };
  }

  @PostMapping("/verify-code")
  public ResponseEntity<SmsResponse> verifyCode(@RequestBody VerificationRequest verificationRequest) {

    boolean isValid;
    try {
      isValid = smsService.verifyCode(verificationRequest.getPhoneNumber(), verificationRequest.getCode(), verificationRequest.getUsername());
    } catch (IllegalArgumentException e) {
      log.warn("Code check for a number that isn't 10 US digits: {}", SmsService.mask(verificationRequest.getPhoneNumber()));
      return ResponseEntity.ok(new SmsResponse("Enter a 10-digit US phone number.", false));
    } catch (Exception e) {
      log.error("Code check for {} failed", verificationRequest.getUsername(), e);
      return ResponseEntity.ok(new SmsResponse("Couldn't check the code right now. Try again in a minute.", false));
    }

    if (isValid) {
      // the account is now verified: drop the cached status so the app unlocks right away
      authService.evictAccountCache(verificationRequest.getUsername());
      return ResponseEntity.ok(new SmsResponse("Verification successful", true));
    } else {
      return ResponseEntity.ok(new SmsResponse("Incorrect Verification Code", false));
    }
  }

  
}
