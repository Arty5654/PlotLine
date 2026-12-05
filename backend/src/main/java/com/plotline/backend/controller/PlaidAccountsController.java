package com.plotline.backend.controller;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.plaid.client.model.*;
import com.plaid.client.request.PlaidApi;
import com.plotline.backend.plaid.TokenStore;
import org.springframework.web.bind.annotation.*;

import java.util.*;

@RestController
@RequestMapping("/api/plaid")
public class PlaidAccountsController {
    private static final Logger log = LoggerFactory.getLogger(PlaidAccountsController.class);

  private final PlaidApi plaid;
  private final TokenStore tokenStore;

  // the same cards linked twice (optional: web-layer tests have none)
  @org.springframework.beans.factory.annotation.Autowired(required = false)
  private com.plotline.backend.plaid.DuplicateLinks duplicates;

  public PlaidAccountsController(PlaidApi plaid, TokenStore tokenStore) {
    this.plaid = plaid;
    this.tokenStore = tokenStore;
  }

  /** `current`: what's in it (depository/investment) or owed on it (credit/loan), as Plaid last saw it */
  public static record AccountOut(
      String id, String name, String mask, String type, String subtype, String itemId,
      Double current, Double available, String currency
  ) {}

  @GetMapping("/accounts")
  public List<AccountOut> list(@RequestParam String username) throws Exception {
    if (duplicates != null) duplicates.cleanUp(username);   // cards linked twice before linking checked for it
    Map<String,String> items = tokenStore.listAccessTokens(username);
    if (items.isEmpty()) {
      log.debug("No items for {}", username);
      return List.of();
    }

    List<AccountOut> out = new ArrayList<>();

    for (var e : items.entrySet()) {
      AccountsGetResponse accs = plaid.accountsGet(
          new AccountsGetRequest().accessToken(e.getValue())
      ).execute().body();
      if (accs != null) out.addAll(accountsOf(e.getKey(), accs));
    }
    log.debug("accounts returned: {}", out.size());
    return out;
  }

  private static List<AccountOut> accountsOf(String itemId, AccountsGetResponse accs) {
    List<AccountOut> out = new ArrayList<>();
    if (accs.getAccounts() == null) return out;
    for (AccountBase a : accs.getAccounts()) {
      String type    = a.getType()    != null ? a.getType().getValue()    : null;
      String subtype = a.getSubtype() != null ? a.getSubtype().getValue() : null;
      var balances = a.getBalances();
      out.add(new AccountOut(
          a.getAccountId(),
          a.getName(),
          a.getMask(),
          type,
          subtype,
          itemId,
          balances != null ? balances.getCurrent() : null,
          balances != null ? balances.getAvailable() : null,
          balances != null ? balances.getIsoCurrencyCode() : null
      ));
    }
    return out;
  }

  /**
   * One bank or card company the user linked (a Plaid "item": one login, which can hold several
   * accounts). needsAttention: Plaid couldn't read it right now (e.g. the bank wants the user to
   * sign in again); it's listed anyway so it can still be disconnected.
   */
  public static record LinkedBank(String itemId, String institution, List<AccountOut> accounts, boolean needsAttention) {}

  /** the user's linked banks and cards, for Profile → Linked Banks & Cards */
  @GetMapping("/items")
  public List<LinkedBank> items(@RequestParam String username) {
    List<LinkedBank> out = new ArrayList<>();
    for (var e : tokenStore.listAccessTokens(username).entrySet()) {
      String itemId = e.getKey();
      try {
        var response = plaid.accountsGet(new AccountsGetRequest().accessToken(e.getValue())).execute();
        AccountsGetResponse accs = response.body();
        if (!response.isSuccessful() || accs == null) {
          log.warn("Couldn't read linked item {} for {} (HTTP {})", itemId, username, response.code());
          out.add(new LinkedBank(itemId, null, List.of(), true));
          continue;
        }
        String institution = accs.getItem() != null ? accs.getItem().getInstitutionName() : null;
        out.add(new LinkedBank(itemId, institution, accountsOf(itemId, accs), false));
      } catch (Exception ex) {
        log.warn("Couldn't read linked item {} for {} ({})", itemId, username, ex.toString());
        out.add(new LinkedBank(itemId, null, List.of(), true));
      }
    }
    return out;
  }

  static final String DISCONNECT_FAILED = "Couldn't disconnect this bank right now. Try again in a minute.";
  static final String NOT_LINKED = "That bank isn't linked anymore.";

  /**
   * Disconnects one linked bank or card company: removed at Plaid (so PlotLine can't read it
   * anymore), then forgotten here. Transactions already brought into PlotLine stay.
   */
  @PostMapping("/disconnect")
  public org.springframework.http.ResponseEntity<Map<String, Object>> disconnect(@RequestParam String username,
                                                                                @RequestParam String itemId) {
    String token = tokenStore.getAccessToken(username, itemId);
    if (token == null) {
      return org.springframework.http.ResponseEntity.status(404).body(Map.of("ok", false, "error", NOT_LINKED));
    }
    try {
      var response = plaid.itemRemove(new ItemRemoveRequest().accessToken(token)).execute();
      if (!response.isSuccessful() && !alreadyGoneAtPlaid(response)) {
        log.warn("Plaid refused to remove item {} for {} (HTTP {})", itemId, username, response.code());
        return org.springframework.http.ResponseEntity.status(502).body(Map.of("ok", false, "error", DISCONNECT_FAILED));
      }
    } catch (Exception e) {
      log.warn("Removing item {} for {} at Plaid failed ({})", itemId, username, e.toString());
      return org.springframework.http.ResponseEntity.status(502).body(Map.of("ok", false, "error", DISCONNECT_FAILED));
    }
    tokenStore.removeItem(username, itemId);
    if (duplicates != null) duplicates.forget(username);
    log.info("{} disconnected linked item {}", username, itemId);
    return org.springframework.http.ResponseEntity.ok(Map.of("ok", true));
  }

  // Plaid no longer has this link (removed before, or its token is dead): nothing left to remove there
  private static boolean alreadyGoneAtPlaid(retrofit2.Response<?> response) {
    try (var body = response.errorBody()) {
      String text = body != null ? body.string() : "";
      return text.contains("\"ITEM_NOT_FOUND\"") || text.contains("\"INVALID_ACCESS_TOKEN\"");
    } catch (Exception e) {
      return false;
    }
  }
}
