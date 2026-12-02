package com.plotline.backend.controller;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.plaid.client.request.PlaidApi;
import com.plaid.client.model.*;
import com.plotline.backend.plaid.TokenStore;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import io.github.cdimascio.dotenv.Dotenv;

import java.util.List;
import java.util.Map;

  @RestController
  @RequestMapping("/api/plaid")
  public class PlaidController {
    private static final Logger log = LoggerFactory.getLogger(PlaidController.class);

    private final PlaidApi plaid;
    private final TokenStore tokenStore;
    // the same cards linked twice (optional: web-layer tests have none)
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.plotline.backend.plaid.DuplicateLinks duplicates;

    public PlaidController(PlaidApi plaid, TokenStore tokenStore) {
      this.plaid = plaid;
      this.tokenStore = tokenStore;
    }

  @GetMapping("/link_token")
  public ResponseEntity<?> createLinkToken(@RequestParam String username) {
    try {
      var user = new LinkTokenCreateRequestUser().clientUserId(username);

      String redirectUri = System.getenv("PLAID_REDIRECT_URI");
      if (redirectUri == null || redirectUri.isBlank()) {
        Dotenv dotenv = Dotenv.configure().ignoreIfMissing().load();
        redirectUri = dotenv.get("PLAID_REDIRECT_URI");
      }

      log.debug("Creating link token for user: {}", username);
      log.debug("Redirect URI: {}", redirectUri);

      var req = new LinkTokenCreateRequest()
          .user(user)
          .clientName("PlotLine")
          .products(List.of(Products.TRANSACTIONS))
          .countryCodes(List.of(CountryCode.US))
          .language("en");

      // iOS OAuth: include redirect_uri
      if (redirectUri != null && !redirectUri.isBlank()) {
        req.redirectUri(redirectUri);
      }

      var response = plaid.linkTokenCreate(req).execute();

      if (!response.isSuccessful()) {
        String errorBody = response.errorBody() != null ? response.errorBody().string() : "No error body";
        log.error("Plaid error: {} - {}", response.code(), errorBody);
        return ResponseEntity.status(response.code())
            .body(Map.of("error", "Plaid API error", "details", errorBody));
      }

      var body = response.body();
      return ResponseEntity.ok(Map.of("link_token", body.getLinkToken()));
    } catch (Exception e) {
      log.error("Exception creating link token: {}", e.getMessage());
      log.error("createLinkToken failed", e);
      return ResponseEntity.status(500)
          .body(Map.of("error", "Failed to create link token", "message", e.getMessage()));
    }
  }


  public record ExchangeBody(String username, String public_token, List<String> account_ids) {}

  @PostMapping("/exchange")
  public ResponseEntity<?> exchange(@RequestBody ExchangeBody body) throws Exception {
    var exchangeReq = new ItemPublicTokenExchangeRequest().publicToken(body.public_token());
    var exchangeRes = plaid.itemPublicTokenExchange(exchangeReq).execute().body();

    var accessToken = exchangeRes.getAccessToken();
    var itemId      = exchangeRes.getItemId();

    // the same cards linked again: keep the earlier link (and its sync history), drop this one
    var fresh = duplicates != null ? duplicates.describe(itemId, accessToken) : null;
    var earlier = fresh != null ? duplicates.earlierLinkOf(body.username(), fresh) : null;
    if (earlier != null) {
      List<String> kept = duplicates.keepEarlier(body.username(), earlier, fresh, accessToken, body.account_ids());
      return ResponseEntity.ok(Map.of("ok", true, "duplicate", true, "item_id", earlier.itemId(),
          "selected_accounts", kept, "message", "These accounts are already linked."));
    }

    tokenStore.saveAccessToken(body.username(), itemId, accessToken);
    if (duplicates != null) duplicates.forget(body.username());

    List<String> selected = body.account_ids();
    if (selected == null || selected.isEmpty()) {
      // Fallback: pick the card automatically (e.g., PFB Credit Card / credit card type)
      AccountsGetResponse accs = plaid.accountsGet(
          new AccountsGetRequest().accessToken(accessToken)
      ).execute().body();

      selected = accs.getAccounts().stream()
          //.filter(a -> "credit".equalsIgnoreCase(a.getType()))
          //.filter(a -> a.getSubtype() != null && a.getSubtype().toLowerCase().contains("credit"))
          .filter(a -> a.getType() == AccountType.CREDIT)
          // prioritize "PFB Credit Card" name if present
          .sorted((a, b) -> {
            boolean an = a.getName() != null && a.getName().toLowerCase().contains("pfb");
            boolean bn = b.getName() != null && b.getName().toLowerCase().contains("pfb");
            return Boolean.compare(bn, an); // put PFB-like first
          })
          .map(AccountBase::getAccountId)
          .findFirst()
          .map(List::of)
          .orElseGet(List::of);
    }

    if (selected != null && !selected.isEmpty()) {
      tokenStore.saveSelectedAccounts(body.username(), itemId, selected);
    }

    return ResponseEntity.ok(Map.of("ok", true, "item_id", itemId, "selected_accounts", selected));
  }

  @PostMapping("/select_accounts")
  public ResponseEntity<?> setSelected(@RequestParam String username,
                                      @RequestParam String itemId,
                                      @RequestBody List<String> accountIds) {
    tokenStore.saveSelectedAccounts(username, itemId, accountIds);
    return ResponseEntity.ok(Map.of("ok", true));
  }

}
