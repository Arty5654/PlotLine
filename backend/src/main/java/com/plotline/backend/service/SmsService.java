package com.plotline.backend.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;

import org.springframework.stereotype.Service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.plotline.backend.dto.S3UserRecord;
import com.twilio.Twilio;
import com.twilio.rest.verify.v2.service.VerificationCheck;
import com.twilio.rest.verify.v2.service.Verification;

import io.github.cdimascio.dotenv.Dotenv;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.core.sync.RequestBody;

import static com.plotline.backend.util.UsernameUtils.normalize;

@Service
public class SmsService {
    private static final Logger log = LoggerFactory.getLogger(SmsService.class);

  // codes go out through Twilio Verify, which sends from Twilio's own numbers,
  // so no phone number of our own is needed
  private final String verifyServiceSid;
  private final S3Client s3Client;
  private final String bucketName = "plotline-database-bucket";
  private final ObjectMapper objectMapper;

  private final boolean twilioConfigured;

  private static String resolveEnv(Dotenv dotenv, String key) {
    String env = System.getenv(key);
    if (env != null && !env.isBlank()) {
      return env;
    }
    return dotenv.get(key);
  }

  public SmsService(S3Client s3Client) {
    Dotenv dotenv = Dotenv.configure().ignoreIfMissing().load();
    String sid = resolveEnv(dotenv, "TWILIO_ACCOUNT_SID");
    String authToken = resolveEnv(dotenv, "TWILIO_AUTH_TOKEN");
    this.verifyServiceSid = resolveEnv(dotenv, "TWILIO_VERIFY_SERVICE_SID");
    this.twilioConfigured = sid != null && authToken != null && verifyServiceSid != null;

    if (twilioConfigured) {
      Twilio.init(sid, authToken);
    } else {
      log.warn("Twilio credentials are not fully configured; SMS features are disabled.");
    }
    this.s3Client = s3Client;
    this.objectMapper = new ObjectMapper();
  }

  private void ensureTwilioConfigured() {
    if (!twilioConfigured) {
      throw new IllegalStateException("Twilio is not configured. Set TWILIO_ACCOUNT_SID, TWILIO_AUTH_TOKEN, and TWILIO_VERIFY_SERVICE_SID.");
    }
  }

  /**
   * A US number as its 10 digits: "(555) 123-4567", "5551234567", "+1 555 123 4567" and
   * "15551234567" all become "5551234567". Anything else is refused.
   */
  public static String tenDigits(String raw) {
    String digits = raw == null ? "" : raw.replaceAll("\\D", "");
    if (digits.length() == 11 && digits.startsWith("1")) digits = digits.substring(1);
    if (digits.length() != 10) throw new IllegalArgumentException("Not a 10-digit US phone number");
    return digits;
  }

  /** for logs: only the last 4 digits */
  public static String mask(String phone) {
    String digits = phone == null ? "" : phone.replaceAll("\\D", "");
    return digits.length() < 4 ? "(no number)" : "***-***-" + digits.substring(digits.length() - 4);
  }

  /** sends a code to a US number (any format tenDigits accepts); Twilio's errors are thrown as they are */
  public void sendVerificationCode(String rawNumber) {
    ensureTwilioConfigured();
    String to = "+1" + tenDigits(rawNumber);
    Verification verification = Verification.creator(verifyServiceSid, to, "sms").create();
    log.info("Sent a verification code to {} (Twilio status: {})", mask(to), verification.getStatus());
  }

  public boolean verifyCode(String rawNumber, String code, String username) {
    ensureTwilioConfigured();

    if (rawNumber == null || code == null || username == null) {
      log.warn("Code check missing a field (phone set: {}, code set: {}, username: {})",
          rawNumber != null, code != null, username);
      return false;
    }
    String toNumber = tenDigits(rawNumber);

    // verify code with twilio (an expired or already used code: Twilio answers 404)
    VerificationCheck verificationCheck;
    try {
      verificationCheck = VerificationCheck.creator(verifyServiceSid).setTo("+1" + toNumber).setCode(code).create();
    } catch (com.twilio.exception.ApiException e) {
      log.warn("Code check for {} ({}) refused by Twilio: code {} \"{}\" (HTTP {})",
          username, mask(toNumber), e.getCode(), e.getMessage(), e.getStatusCode());
      return false;
    }

    // if approved update isVerified in user account
    if ("approved".equals(verificationCheck.getStatus())) {

      try {
        String normUser = normalize(username);

        GetObjectRequest getObjectRequest = GetObjectRequest.builder()
        .bucket(bucketName)
        .key("users/" + normUser + "/account.json")
        .build();

        ResponseBytes<GetObjectResponse> objectBytes = s3Client.getObjectAsBytes(getObjectRequest);
        String userJson = new String(objectBytes.asByteArray(), StandardCharsets.UTF_8);

        S3UserRecord userRecord = objectMapper.readValue(userJson, S3UserRecord.class);
        String before = userRecord.getPhone();
        userRecord.setIsVerified(true);
        userRecord.setPhone(toNumber);   // the number they verified is the account's number

        String updatedUserJson = objectMapper.writeValueAsString(userRecord);

        PutObjectRequest putObjectRequest = PutObjectRequest.builder()
          .bucket(bucketName)
          .key("users/" + normUser + "/account.json")
          .contentType("application/json")
          .build();

        s3Client.putObject(putObjectRequest, RequestBody.fromString(updatedUserJson));


        boolean changed = before != null && !before.isBlank() && !toNumber.equals(safeDigits(before));
        log.info("{} verified {}{}", username, mask(toNumber), changed ? " (changed from " + mask(before) + ")" : "");

      } catch (Exception e) {
        log.error("Verified {} but couldn't save it to {}'s account", mask(toNumber), username, e);
      }

    } else {
      log.info("Code check for {} ({}): {}", username, mask(toNumber), verificationCheck.getStatus());
    }
    return "approved".equals(verificationCheck.getStatus());
  }



  /** digits of a stored number, or the number itself when it isn't a usable US number */
  private static String safeDigits(String phone) {
    try { return tenDigits(phone); } catch (IllegalArgumentException e) { return phone; }
  }
}
