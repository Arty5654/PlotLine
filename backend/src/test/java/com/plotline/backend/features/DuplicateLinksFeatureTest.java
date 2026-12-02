package com.plotline.backend.features;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.fasterxml.jackson.databind.JsonNode;
import com.plaid.client.model.AccountBase;
import com.plaid.client.model.AccountSubtype;
import com.plaid.client.model.AccountType;
import com.plaid.client.model.AccountsGetResponse;
import com.plaid.client.model.Item;
import com.plaid.client.model.ItemPublicTokenExchangeResponse;
import com.plaid.client.model.ItemRemoveResponse;
import com.plotline.backend.plaid.PlaidCursorStore;
import com.plotline.backend.plaid.TokenStore;

/** Linking the same cards twice keeps one link: no doubled accounts, no doubled charges. */
class DuplicateLinksFeatureTest extends FeatureTestBase {

    @Autowired TokenStore tokenStore;
    @Autowired PlaidCursorStore cursorStore;

    @SuppressWarnings("unchecked")
    private static <T> retrofit2.Call<T> answers(T body) throws Exception {
        retrofit2.Call<T> call = org.mockito.Mockito.mock(retrofit2.Call.class);
        when(call.execute()).thenReturn(retrofit2.Response.success(body));
        return call;
    }

    private static AccountBase card(String id, String mask) {
        return new AccountBase().accountId(id).name("Sapphire").mask(mask).type(AccountType.CREDIT).subtype(AccountSubtype.CREDIT_CARD);
    }

    /** what Plaid says about the accounts behind a token */
    private void bank(String token, String institution, AccountBase... accounts) throws Exception {
        var response = new AccountsGetResponse().item(new Item().institutionId(institution)).accounts(List.of(accounts));
        var call = answers(response);
        when(plaidApi.accountsGet(argThat(r -> r != null && token.equals(r.getAccessToken())))).thenReturn(call);
    }

    private void linkReturns(String itemId, String token) throws Exception {
        var call = answers(new ItemPublicTokenExchangeResponse().itemId(itemId).accessToken(token));
        when(plaidApi.itemPublicTokenExchange(any())).thenReturn(call);
    }

    @BeforeEach
    void plaidRemoves() throws Exception {
        var call = answers(new ItemRemoveResponse());
        when(plaidApi.itemRemove(any())).thenReturn(call);
    }

    @Test
    @DisplayName("Linking the same cards again keeps the first link (and its selection); the new one is removed at Plaid")
    void relinkSameCards() throws Exception {
        User me = newUser();
        String user = me.name().toLowerCase();
        tokenStore.saveAccessToken(user, "item-old", "token-old");
        tokenStore.saveSelectedAccounts(user, "item-old", List.of("acc-old"));
        bank("token-old", "ins_chase", card("acc-old", "1234"));
        bank("token-new", "ins_chase", card("acc-new", "1234"), card("acc-new2", "9876"));
        linkReturns("item-new", "token-new");

        JsonNode result = ok(postJson(me, "/api/plaid/exchange", Map.of("username", user, "public_token", "pt",
                "account_ids", List.of("acc-new"))));
        assertThat(result.get("duplicate").asBoolean()).isTrue();
        assertThat(result.get("item_id").asText()).isEqualTo("item-old");
        assertThat(tokenStore.listAccessTokens(user)).containsOnlyKeys("item-old");
        assertThat(tokenStore.getSelectedAccounts(user, "item-old")).containsExactly("acc-old");
        verify(plaidApi).itemRemove(argThat(r -> "token-new".equals(r.getAccessToken())));
        verify(plaidApi, never()).itemRemove(argThat(r -> "token-old".equals(r.getAccessToken())));
    }

    @Test
    @DisplayName("Another bank, or other cards at the same bank, link normally")
    void differentCards() throws Exception {
        User me = newUser();
        String user = me.name().toLowerCase();
        tokenStore.saveAccessToken(user, "item-a", "token-a");
        bank("token-a", "ins_chase", card("acc-a", "1234"));

        bank("token-b", "ins_amex", card("acc-b", "1234"));                // same last 4, other bank
        linkReturns("item-b", "token-b");
        assertThat(ok(postJson(me, "/api/plaid/exchange", Map.of("username", user, "public_token", "pt",
                "account_ids", List.of("acc-b")))).has("duplicate")).isFalse();

        bank("token-c", "ins_chase", card("acc-c", "5555"));               // same bank, another card (another login)
        linkReturns("item-c", "token-c");
        ok(postJson(me, "/api/plaid/exchange", Map.of("username", user, "public_token", "pt", "account_ids", List.of("acc-c"))));

        assertThat(tokenStore.listAccessTokens(user)).containsOnlyKeys("item-a", "item-b", "item-c");
        verify(plaidApi, never()).itemRemove(any());
    }

    @Test
    @DisplayName("Cards already linked twice: opening the accounts list removes the copy, keeping the one that was synced")
    void cleansUpExistingDuplicates() throws Exception {
        User me = newUser();
        String user = me.name().toLowerCase();
        tokenStore.saveAccessToken(user, "item-synced", "token-synced");
        tokenStore.saveAccessToken(user, "item-copy", "token-copy");
        tokenStore.saveSelectedAccounts(user, "item-copy", List.of("acc-copy"));
        cursorStore.saveCursor(user, "item-synced", "cursor-1");
        bank("token-synced", "ins_chase", card("acc-synced", "1234"));
        bank("token-copy", "ins_chase", card("acc-copy", "1234"));

        JsonNode accounts = ok(getAs(me, "/api/plaid/accounts").param("username", user));
        assertThat(accounts.size()).isEqualTo(1);
        assertThat(accounts.get(0).get("id").asText()).isEqualTo("acc-synced");
        assertThat(tokenStore.listAccessTokens(user)).containsOnlyKeys("item-synced");
        assertThat(tokenStore.getSelectedAccounts(user, "item-synced")).containsExactly("acc-synced");
        verify(plaidApi).itemRemove(argThat(r -> "token-copy".equals(r.getAccessToken())));
    }
}
