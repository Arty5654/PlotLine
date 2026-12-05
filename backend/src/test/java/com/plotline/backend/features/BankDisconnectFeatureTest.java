package com.plotline.backend.features;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.fasterxml.jackson.databind.JsonNode;
import com.plaid.client.model.AccountBase;
import com.plaid.client.model.AccountSubtype;
import com.plaid.client.model.AccountType;
import com.plaid.client.model.AccountsGetResponse;
import com.plaid.client.model.Item;
import com.plaid.client.model.ItemRemoveResponse;
import com.plotline.backend.plaid.TokenStore;

/** Profile → Linked Banks & Cards: see each linked bank and disconnect one without deleting the account. */
class BankDisconnectFeatureTest extends FeatureTestBase {

    @Autowired TokenStore tokenStore;

    @SuppressWarnings("unchecked")
    private static <T> retrofit2.Call<T> answers(retrofit2.Response<T> response) throws Exception {
        retrofit2.Call<T> call = org.mockito.Mockito.mock(retrofit2.Call.class);
        when(call.execute()).thenReturn(response);
        return call;
    }

    private static <T> retrofit2.Response<T> plaidError(int status, String errorCode) {
        String json = "{\"error_type\":\"ITEM_ERROR\",\"error_code\":\"" + errorCode + "\"}";
        return retrofit2.Response.error(status, okhttp3.ResponseBody.create(json, okhttp3.MediaType.get("application/json")));
    }

    private void bank(String token, String institution, AccountBase... accounts) throws Exception {
        var body = new AccountsGetResponse().item(new Item().institutionName(institution)).accounts(List.of(accounts));
        var call = answers(retrofit2.Response.success(body));
        when(plaidApi.accountsGet(argThat(r -> r != null && token.equals(r.getAccessToken())))).thenReturn(call);
    }

    private void plaidRemoveAnswers(retrofit2.Response<ItemRemoveResponse> response) throws Exception {
        var call = answers(response);
        when(plaidApi.itemRemove(any())).thenReturn(call);
    }

    private static AccountBase account(String id, String name, String mask, AccountType type) {
        return new AccountBase().accountId(id).name(name).mask(mask).type(type)
                .subtype(type == AccountType.CREDIT ? AccountSubtype.CREDIT_CARD : AccountSubtype.CHECKING);
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder disconnect(User as, String username, String itemId) {
        return as(as, post("/api/plaid/disconnect").param("username", username).param("itemId", itemId));
    }

    @Test
    @DisplayName("Lists each linked bank with its name and accounts; one Plaid can't read is still listed")
    void listsLinkedBanks() throws Exception {
        User me = newUser();
        String user = me.name().toLowerCase();
        tokenStore.saveAccessToken(user, "item-chase", "token-chase");
        tokenStore.saveAccessToken(user, "item-amex", "token-amex");
        bank("token-chase", "Chase", account("acc-1", "Checking", "1111", AccountType.DEPOSITORY),
                account("acc-2", "Sapphire", "2222", AccountType.CREDIT));
        retrofit2.Call<AccountsGetResponse> broken = answers(BankDisconnectFeatureTest.<AccountsGetResponse>plaidError(400, "ITEM_LOGIN_REQUIRED"));
        when(plaidApi.accountsGet(argThat(r -> r != null && "token-amex".equals(r.getAccessToken())))).thenReturn(broken);

        JsonNode banks = ok(getAs(me, "/api/plaid/items?username=" + user));

        assertThat(banks).hasSize(2);
        JsonNode chase = banks.get(0).get("itemId").asText().equals("item-chase") ? banks.get(0) : banks.get(1);
        JsonNode amex = chase == banks.get(0) ? banks.get(1) : banks.get(0);
        assertThat(chase.get("institution").asText()).isEqualTo("Chase");
        assertThat(chase.get("needsAttention").asBoolean()).isFalse();
        assertThat(chase.get("accounts")).hasSize(2);
        assertThat(amex.get("needsAttention").asBoolean()).isTrue();
        assertThat(amex.get("accounts")).isEmpty();
        assertThat(banks.toString()).doesNotContain("token-");   // bank tokens never leave the server
    }

    @Test
    @DisplayName("Disconnecting one bank removes it at Plaid and here; the other bank stays linked")
    void disconnectsOneBank() throws Exception {
        User me = newUser();
        String user = me.name().toLowerCase();
        tokenStore.saveAccessToken(user, "item-chase", "token-chase");
        tokenStore.saveSelectedAccounts(user, "item-chase", List.of("acc-1"));
        tokenStore.saveAccessToken(user, "item-amex", "token-amex");
        plaidRemoveAnswers(retrofit2.Response.success(new ItemRemoveResponse()));

        JsonNode result = ok(disconnect(me, user, "item-chase"));

        assertThat(result.get("ok").asBoolean()).isTrue();
        verify(plaidApi).itemRemove(argThat(r -> "token-chase".equals(r.getAccessToken())));
        assertThat(tokenStore.listAccessTokens(user)).containsOnlyKeys("item-amex");
        assertThat(tokenStore.getSelectedAccounts(user, "item-chase")).isEmpty();
        assertThat(tokenStore.usernameForItem("item-chase")).isNull();
    }

    @Test
    @DisplayName("Nobody can disconnect someone else's bank")
    void cantDisconnectSomeoneElsesBank() throws Exception {
        User owner = newUser();
        User other = newUser();
        String ownerName = owner.name().toLowerCase();
        tokenStore.saveAccessToken(ownerName, "item-chase", "token-chase");
        plaidRemoveAnswers(retrofit2.Response.success(new ItemRemoveResponse()));

        call(disconnect(other, ownerName, "item-chase"), 403);                       // naming the owner
        call(disconnect(other, other.name().toLowerCase(), "item-chase"), 404);      // the owner's bank under their own name

        verify(plaidApi, never()).itemRemove(any());
        assertThat(tokenStore.listAccessTokens(ownerName)).containsOnlyKeys("item-chase");
    }

    @Test
    @DisplayName("If Plaid can't remove it right now, the bank stays linked so the user can try again")
    void plaidFailureKeepsTheLink() throws Exception {
        User me = newUser();
        String user = me.name().toLowerCase();
        tokenStore.saveAccessToken(user, "item-chase", "token-chase");
        plaidRemoveAnswers(plaidError(500, "INTERNAL_SERVER_ERROR"));

        JsonNode result = call(disconnect(me, user, "item-chase"), 502);

        assertThat(result.get("error").asText()).contains("Try again");
        assertThat(tokenStore.listAccessTokens(user)).containsOnlyKeys("item-chase");
    }

    @Test
    @DisplayName("A link Plaid already forgot is still removed here")
    void alreadyGoneAtPlaid() throws Exception {
        User me = newUser();
        String user = me.name().toLowerCase();
        tokenStore.saveAccessToken(user, "item-chase", "token-chase");
        plaidRemoveAnswers(plaidError(400, "ITEM_NOT_FOUND"));

        ok(disconnect(me, user, "item-chase"));

        assertThat(tokenStore.listAccessTokens(user)).isEmpty();
    }
}
