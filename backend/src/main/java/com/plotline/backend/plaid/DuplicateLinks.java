package com.plotline.backend.plaid;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.plaid.client.model.AccountBase;
import com.plaid.client.model.AccountsGetRequest;
import com.plaid.client.model.AccountsGetResponse;
import com.plaid.client.model.ItemRemoveRequest;
import com.plaid.client.request.PlaidApi;

/**
 * The same cards linked twice (linking the same bank login again) would show every account twice
 * and, once both were synced, import every charge twice (each link gets its own transaction ids).
 * A link is a duplicate when it's at the same bank as one already linked and shares an account
 * (same type and last 4 digits). The one already linked is kept, with its sync history; the
 * duplicate is removed at Plaid and forgotten here.
 */
@Component
public class DuplicateLinks {
    private static final Logger log = LoggerFactory.getLogger(DuplicateLinks.class);

    private final PlaidApi plaid;
    private final TokenStore tokens;
    private final PlaidCursorStore cursors;
    /** users whose links were already checked since the server started (or since they last linked) */
    private final Set<String> checked = ConcurrentHashMap.newKeySet();

    public DuplicateLinks(PlaidApi plaid, TokenStore tokens, PlaidCursorStore cursors) {
        this.plaid = plaid;
        this.tokens = tokens;
        this.cursors = cursors;
    }

    /** a linked login: its bank and accounts ("credit|credit card|1234" → account id) */
    public record Linked(String itemId, String institutionId, Map<String, String> accounts) {
        public boolean sameCardsAs(Linked other) {
            if (institutionId == null || !institutionId.equals(other.institutionId)) return false;
            for (String key : accounts.keySet()) if (other.accounts.containsKey(key)) return true;
            return false;
        }
    }

    public Linked describe(String itemId, String token) throws Exception {
        AccountsGetResponse response = plaid.accountsGet(new AccountsGetRequest().accessToken(token)).execute().body();
        if (response == null) throw new IllegalStateException("No answer from Plaid for item " + itemId);
        String institution = response.getItem() != null ? response.getItem().getInstitutionId() : null;
        Map<String, String> accounts = new HashMap<>();
        for (AccountBase a : response.getAccounts()) accounts.put(key(a), a.getAccountId());
        return new Linked(itemId, institution, accounts);
    }

    static String key(AccountBase a) {
        String type = a.getType() != null ? a.getType().getValue() : "";
        String subtype = a.getSubtype() != null ? a.getSubtype().getValue() : "";
        String mask = a.getMask() != null ? a.getMask() : (a.getName() != null ? a.getName().toLowerCase() : "");
        return type + "|" + subtype + "|" + mask;
    }

    /** a link just made: the earlier link of the same cards, or null if it's new */
    public Linked earlierLinkOf(String username, Linked fresh) {
        for (var e : tokens.listAccessTokens(username).entrySet()) {
            if (e.getKey().equals(fresh.itemId())) continue;
            try {
                Linked existing = describe(e.getKey(), e.getValue());
                if (fresh.sameCardsAs(existing)) return existing;
            } catch (Exception ex) {
                log.warn("Couldn't check linked item {} for {}: {}", e.getKey(), username, ex.getMessage());
            }
        }
        return null;
    }

    /**
     * Linked again: keep the earlier link, remove the new one at Plaid, and select on the earlier
     * link the accounts that were picked this time. Returns the earlier link's selected accounts.
     */
    public List<String> keepEarlier(String username, Linked earlier, Linked fresh, String freshToken, List<String> picked) {
        remove(username, fresh.itemId(), freshToken);
        Set<String> selected = new LinkedHashSet<>(tokens.getSelectedAccounts(username, earlier.itemId()));
        Map<String, String> pickedKeys = new HashMap<>();
        fresh.accounts().forEach((k, id) -> pickedKeys.put(id, k));
        for (String id : picked == null ? List.<String>of() : picked) {
            String match = earlier.accounts().get(pickedKeys.get(id));
            if (match != null) selected.add(match);
        }
        List<String> result = new ArrayList<>(selected);
        if (!result.isEmpty()) tokens.saveSelectedAccounts(username, earlier.itemId(), result);
        log.info("{} linked the same cards again: kept item {}, removed {}", username, earlier.itemId(), fresh.itemId());
        return result;
    }

    /**
     * Duplicates linked before this check existed: once per user (per server start), any login
     * whose cards another login already has is removed. Kept: the one that has been synced (its
     * history of imported charges); if both or neither were, the first.
     */
    public void cleanUp(String username) {
        Map<String, String> linked = tokens.listAccessTokens(username);
        if (linked.size() < 2 || !checked.add(username)) return;
        List<Linked> all = new ArrayList<>();
        for (var e : new HashMap<>(linked).entrySet()) {
            try {
                all.add(describe(e.getKey(), e.getValue()));
            } catch (Exception ex) {
                log.warn("Couldn't check linked item {} for {}: {}", e.getKey(), username, ex.getMessage());
                checked.remove(username);   // try again next time
            }
        }
        // the synced ones first, so they're the ones kept
        all.sort((a, b) -> Boolean.compare(synced(username, b), synced(username, a)));
        Set<String> removed = new HashSet<>();
        for (int i = 0; i < all.size(); i++) {
            Linked keep = all.get(i);
            if (removed.contains(keep.itemId())) continue;
            for (int j = i + 1; j < all.size(); j++) {
                Linked other = all.get(j);
                if (removed.contains(other.itemId()) || !other.sameCardsAs(keep)) continue;
                if (synced(username, other)) {
                    log.warn("{} has the same cards linked twice and both were synced (items {} and {}): charges may be doubled",
                        username, keep.itemId(), other.itemId());
                }
                keepEarlier(username, keep, other, linked.get(other.itemId()), tokens.getSelectedAccounts(username, other.itemId()));
                removed.add(other.itemId());
            }
        }
    }

    /** a new link was made: check this user's links again next time */
    public void forget(String username) {
        checked.remove(username);
    }

    private boolean synced(String username, Linked item) {
        return cursors.getCursor(username, item.itemId()) != null;
    }

    private void remove(String username, String itemId, String token) {
        try {
            if (token != null) plaid.itemRemove(new ItemRemoveRequest().accessToken(token)).execute();
        } catch (Exception e) {
            log.warn("Couldn't remove item {} at Plaid (it's forgotten here anyway): {}", itemId, e.getMessage());
        }
        tokens.removeItem(username, itemId);
    }
}
