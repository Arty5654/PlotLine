package com.plotline.backend.features;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import com.plotline.backend.investing.TickerDirectory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Investing page: AI portfolio, edits and revert, rating, watchlist. */
class InvestingFeatureTest extends FeatureTestBase {

    private static final String PORTFOLIO = "VTI: 60%\nVXUS: 30%\nBND: 10%";

    @Test
    @DisplayName("Save an original portfolio, edit it, revert back to the original")
    void portfolioEditRevert() throws Exception {
        User me = newUser();
        ok(postJson(me, "/api/llm/portfolio/save-original", Map.of("username", me.name(),
                "portfolio", PORTFOLIO, "riskTolerance", "Medium", "account", "BROKERAGE")));
        assertThat(ok(getAs(me, "/api/llm/portfolio/{u}", me.name()).param("account", "BROKERAGE")).toString()).contains("VTI");

        ok(postJson(me, "/api/llm/portfolio/save", Map.of("username", me.name(),
                "portfolio", "VTI: 100%", "riskTolerance", "Medium", "account", "BROKERAGE")));
        assertThat(ok(getAs(me, "/api/llm/portfolio/{u}", me.name()).param("account", "BROKERAGE")).get("portfolio").asText())
                .isEqualTo("VTI: 100%");

        ok(as(me, post("/api/llm/portfolio/revert/{u}", me.name())).param("account", "BROKERAGE"));
        assertThat(ok(getAs(me, "/api/llm/portfolio/{u}", me.name()).param("account", "BROKERAGE")).get("portfolio").asText())
                .contains("VXUS");
    }

    @Test
    @DisplayName("A quiz portfolio saved with other amounts ($662) loads with amounts from today's budget line ($100)")
    void savedPortfolioFollowsBudget() throws Exception {
        User me = newUser();
        ok(postJson(me, "/api/budget", Map.of("username", me.name(), "type", "monthly",
                "budget", Map.of("Rent", 1200, "Brokerage", 100))));
        String stale = "**VTI - 40%%**\n- **Allocation:** $264.80\n- **Reason:** Broad.\n\n"
                + "**VXUS - 60%%**\n- **Allocation:** $397.20\n- **Reason:** World.";
        ok(postJson(me, "/api/llm/portfolio/save-original", Map.of("username", me.name(),
                "portfolio", stale, "riskTolerance", "Medium", "account", "BROKERAGE")));
        String shown = ok(getAs(me, "/api/llm/portfolio/{u}", me.name()).param("account", "BROKERAGE")).get("portfolio").asText();
        assertThat(shown).contains("**Allocation:** $40.00").contains("**Allocation:** $60.00").doesNotContain("264.80");

        // an edit keeps the amount the person chose
        String edited = "### Edited Portfolio:\n**VTI** - 100% - $250.00\n";
        ok(postJson(me, "/api/llm/portfolio/save", Map.of("username", me.name(),
                "portfolio", edited, "riskTolerance", "Edited", "account", "BROKERAGE")));
        assertThat(ok(getAs(me, "/api/llm/portfolio/{u}", me.name()).param("account", "BROKERAGE")).get("portfolio").asText())
                .isEqualTo(edited);
    }

    @Test
    @DisplayName("An edit without an account saves to Brokerage; a Roth IRA edit stays in the Roth IRA")
    void editEachAccount() throws Exception {
        User me = newUser();
        ok(postJson(me, "/api/llm/portfolio/save", Map.of("username", me.name(),
                "portfolio", "VTI: 100%", "riskTolerance", "Edited")));
        assertThat(ok(getAs(me, "/api/llm/portfolio/{u}", me.name()).param("account", "BROKERAGE")).get("portfolio").asText())
                .isEqualTo("VTI: 100%");

        ok(postJson(me, "/api/llm/portfolio/save", Map.of("username", me.name(),
                "portfolio", "VOO: 100%", "riskTolerance", "Edited", "account", "ROTH_IRA")));
        assertThat(ok(getAs(me, "/api/llm/portfolio/{u}", me.name()).param("account", "ROTH_IRA")).get("portfolio").asText())
                .isEqualTo("VOO: 100%");
        assertThat(ok(getAs(me, "/api/llm/portfolio/{u}", me.name()).param("account", "BROKERAGE")).get("portfolio").asText())
                .isEqualTo("VTI: 100%");
    }

    @Test
    @DisplayName("Retaking the Roth IRA quiz replaces the Roth IRA's edits and leaves Brokerage alone")
    void quizClearsOnlyItsAccount() throws Exception {
        when(openAIService.generateResponsePortfolio(anyString())).thenReturn(PORTFOLIO);
        User me = newUser();
        for (String acct : new String[] { "BROKERAGE", "ROTH_IRA" }) {
            ok(postJson(me, "/api/llm/portfolio/save-original", Map.of("username", me.name(),
                    "portfolio", PORTFOLIO, "riskTolerance", "Medium", "account", acct)));
            ok(postJson(me, "/api/llm/portfolio/save", Map.of("username", me.name(),
                    "portfolio", "Edited " + acct, "riskTolerance", "Edited", "account", acct)));
        }
        ok(postJson(me, "/api/llm/portfolio", Map.of("username", me.name(), "account", "ROTH_IRA",
                "goals", "Retirement", "riskTolerance", "High", "experience", "Beginner", "age", "22",
                "timeHorizon", "15+ years", "withdrawalFlexibility", "Very Unlikely", "taxPriority", "Tax Efficiency")));

        assertThat(ok(getAs(me, "/api/llm/portfolio/{u}", me.name()).param("account", "BROKERAGE")).get("portfolio").asText())
                .isEqualTo("Edited BROKERAGE");
        assertThat(ok(getAs(me, "/api/llm/portfolio/{u}", me.name()).param("account", "ROTH_IRA")).get("portfolio").asText())
                .isEqualTo(PORTFOLIO);
    }

    @Test
    @DisplayName("Quiz facts: the account's budget line and IRA limits; answers come back next time and carry over to the other quiz")
    void quizFacts() throws Exception {
        when(openAIService.generateResponsePortfolio(anyString())).thenReturn(PORTFOLIO);
        User me = newUser();
        JsonNode facts = ok(getAs(me, "/api/llm/portfolio/quiz/{u}", me.name()).param("account", "ROTH_IRA"));
        assertThat(facts.path("ira").path("limit").asDouble()).isEqualTo(7500);
        assertThat(facts.path("answers").size()).isZero();

        // a brand-new user has no emergency-fund note; the Roth quiz's answers are saved
        String text = ok(postJson(me, "/api/llm/portfolio", Map.of("username", me.name(), "account", "ROTH_IRA",
                "age", "24", "experience", "Beginner", "dropReaction", "Wait it out", "style", "One fund",
                "retireAge", "65", "workplacePlan", "Partial match"))).toString();
        assertThat(text).contains("Before you invest").contains("full 401(k) match").contains("VTI");

        assertThat(ok(getAs(me, "/api/llm/portfolio/quiz/{u}", me.name()).param("account", "ROTH_IRA"))
                .path("answers").path("retireAge").asText()).isEqualTo("65");
        JsonNode brokerage = ok(getAs(me, "/api/llm/portfolio/quiz/{u}", me.name()).param("account", "BROKERAGE")).path("answers");
        assertThat(brokerage.path("age").asText()).isEqualTo("24");
        assertThat(brokerage.has("retireAge")).isFalse();       // Roth-only answers stay with the Roth quiz

        call(getAs(me, "/api/llm/portfolio/quiz/{u}", newUser().name()), 403);
    }

    @Test
    @DisplayName("AI portfolio generation from the investing quiz")
    void generatePortfolio() throws Exception {
        when(openAIService.generateResponsePortfolio(anyString())).thenReturn(PORTFOLIO);
        User me = newUser();
        JsonNode result = ok(postJson(me, "/api/llm/portfolio", Map.of("username", me.name(), "account", "BROKERAGE",
                "goals", "Retirement", "riskTolerance", "Medium", "experience", "Beginner", "age", "22",
                "timeHorizon", "30 years", "withdrawalFlexibility", "Low", "taxPriorty", "Medium")));
        assertThat(result.toString()).contains("VTI");
    }

    @Test
    @DisplayName("Portfolio rating comes back from the AI")
    void ratePortfolio() throws Exception {
        when(tickerDirectory.check(anyList())).thenReturn(new TickerDirectory.Check(List.of(), List.of()));
        when(openAIService.ratePortfolio(anyString(), anyString(), anyList())).thenReturn("{\"score\": 8, \"feedback\": \"Well diversified\"}");
        User me = newUser();
        JsonNode result = ok(postJson(me, "/api/llm/portfolio/rate",
                Map.of("username", me.name(), "portfolio", PORTFOLIO, "account", "BROKERAGE")));
        assertThat(result.toString()).contains("Well diversified");
        verify(tickerDirectory).check(List.of("VTI", "VXUS", "BND"));
    }

    @Test
    @DisplayName("Rating the same holdings again gives the same rating without asking the AI; other holdings or the other account are rated afresh")
    void ratingIsKept() throws Exception {
        when(tickerDirectory.check(anyList())).thenReturn(new TickerDirectory.Check(List.of(), List.of()));
        when(openAIService.ratePortfolio(anyString(), anyString(), anyList()))
                .thenReturn("{\"overallScore\": 8, \"summary\": \"first\"}", "{\"overallScore\": 7, \"summary\": \"second\"}",
                        "{\"overallScore\": 6, \"summary\": \"third\"}", "{\"overallScore\": 5, \"summary\": \"fourth\"}");
        User me = newUser();
        String holdings = "Holdings:\n- VTI: 60%\n- VXUS: 40%\n";

        JsonNode first = ok(postJson(me, "/api/llm/portfolio/rate", Map.of("username", me.name(), "portfolio", holdings, "accountType", "BROKERAGE")));
        assertThat(first.get("letter").asText()).isEqualTo("B+");
        // spacing and case don't make it a different portfolio
        JsonNode again = ok(postJson(me, "/api/llm/portfolio/rate", Map.of("username", me.name(),
                "portfolio", "Holdings:\n- vti:  60%\n- VXUS: 40%", "accountType", "BROKERAGE")));
        assertThat(again).isEqualTo(first);
        verify(openAIService, org.mockito.Mockito.times(1)).ratePortfolio(anyString(), anyString(), anyList());

        // the same holdings in the Roth IRA, and changed holdings, are rated afresh
        assertThat(ok(postJson(me, "/api/llm/portfolio/rate", Map.of("username", me.name(), "portfolio", holdings, "accountType", "ROTH_IRA")))
                .get("summary").asText()).isEqualTo("second");
        assertThat(ok(postJson(me, "/api/llm/portfolio/rate", Map.of("username", me.name(),
                "portfolio", "Holdings:\n- VTI: 70%\n- VXUS: 30%\n", "accountType", "BROKERAGE"))).get("summary").asText()).isEqualTo("third");

        // someone else with the same holdings gets their own rating
        User other = newUser();
        assertThat(ok(postJson(other, "/api/llm/portfolio/rate", Map.of("username", other.name(), "portfolio", holdings, "accountType", "BROKERAGE")))
                .get("summary").asText()).isEqualTo("fourth");
    }

    @Test
    @DisplayName("An error from the AI isn't kept: the next try asks again")
    void errorNotKept() throws Exception {
        when(tickerDirectory.check(anyList())).thenReturn(new TickerDirectory.Check(List.of(), List.of()));
        when(openAIService.ratePortfolio(anyString(), anyString(), anyList()))
                .thenReturn("{\"error\": \"Something went wrong\"}", "{\"overallScore\": 9, \"summary\": \"ok\"}");
        User me = newUser();
        Map<String, String> body = Map.of("username", me.name(), "portfolio", "Holdings:\n- VOO: 100%\n", "accountType", "BROKERAGE");
        assertThat(ok(postJson(me, "/api/llm/portfolio/rate", body)).has("error")).isTrue();
        assertThat(ok(postJson(me, "/api/llm/portfolio/rate", body)).get("summary").asText()).isEqualTo("ok");
        assertThat(ok(postJson(me, "/api/llm/portfolio/rate", body)).get("summary").asText()).isEqualTo("ok");
        verify(openAIService, org.mockito.Mockito.times(2)).ratePortfolio(anyString(), anyString(), anyList());
    }

    @Test
    @DisplayName("A ticker that doesn't exist: the app is told which, and the AI isn't asked to rate it")
    void unknownTicker() throws Exception {
        when(tickerDirectory.check(anyList())).thenReturn(new TickerDirectory.Check(List.of("VTIQ"), List.of()));
        User me = newUser();
        JsonNode result = call(postJson(me, "/api/llm/portfolio/rate",
                Map.of("username", me.name(), "portfolio", "Holdings:\n- VTIQ: 100%", "account", "BROKERAGE")), 400);
        assertThat(result.get("error").asText()).isEqualTo("We couldn't find the ticker VTIQ. Check the spelling and try again.");
        verify(openAIService, never()).ratePortfolio(anyString(), anyString(), anyList());
    }

    @Test
    @DisplayName("A mutual fund the AI doesn't recognize is refused; one it does is rated")
    void unknownFund() throws Exception {
        when(tickerDirectory.check(anyList())).thenReturn(new TickerDirectory.Check(List.of(), List.of("FXAIX", "ZZZZX")));
        when(openAIService.ratePortfolio(anyString(), anyString(), eq(List.of("FXAIX", "ZZZZX"))))
                .thenReturn("{\"overallScore\": 7, \"unknownTickers\": [\"zzzzx\", \"VTI\"]}");
        User me = newUser();
        JsonNode result = call(postJson(me, "/api/llm/portfolio/rate",
                Map.of("username", me.name(), "portfolio", "- FXAIX: 50%\n- ZZZZX: 50%", "account", "ROTH_IRA")), 400);
        // only the funds it was asked about count (a wrong "VTI" from the AI is ignored)
        assertThat(result.get("error").asText()).isEqualTo("We couldn't find the ticker ZZZZX. Check the spelling and try again.");
    }

    @Test
    @DisplayName("Watchlist: add, list, remove")
    void watchlist() throws Exception {
        User me = newUser();
        ok(postJson(me, "/api/watchlist/add", Map.of("username", me.name(), "symbol", "AAPL")));
        ok(postJson(me, "/api/watchlist/add", Map.of("username", me.name(), "symbol", "MSFT")));
        assertThat(ok(getAs(me, "/api/watchlist/{u}", me.name())).toString()).contains("AAPL", "MSFT");

        ok(postJson(me, "/api/watchlist/remove", Map.of("username", me.name(), "symbol", "AAPL")));
        assertThat(ok(getAs(me, "/api/watchlist/{u}", me.name())).toString()).doesNotContain("AAPL").contains("MSFT");
    }

    @Test
    @DisplayName("Another user's portfolio is off limits")
    void ownDataOnly() throws Exception {
        User me = newUser();
        User other = newUser();
        call(getAs(me, "/api/llm/portfolio/{u}", other.name()).param("account", "BROKERAGE"), 403);
    }
}
