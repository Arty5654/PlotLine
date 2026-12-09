package com.plotline.backend.external;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** News and food search go through the server, which holds the API keys and caches results. */
class ExternalDataControllerTest {

    /** records requested URLs; answers with a canned body or fails */
    static class FakeClient extends ExternalDataClient {
        final List<String> urls = new ArrayList<>();
        String body = "{}";
        boolean fail = false;
        // answers by search, when set
        java.util.function.Function<String, String> answer;

        @Override
        public synchronized String get(String url) throws IOException {
            urls.add(url);
            if (fail) throw new IOException("HTTP 500 from example");
            return answer != null ? answer.apply(java.net.URLDecoder.decode(url, java.nio.charset.StandardCharsets.UTF_8)) : body;
        }
    }

    private static final String NEWS = """
            {"status":"ok","articles":[
              {"title":"Stocks rally","description":"Markets up","url":"https://news.example/1","source":{"name":"X"},"author":"Y"},
              {"title":"[Removed]","description":null,"url":"https://removed.example"},
              {"title":"No link","url":""}
            ]}""";

    @Test
    @DisplayName("News: the server adds its key, searches by the risk level when there are no holdings, and returns only title/description/url")
    void newsThroughServer() {
        FakeClient client = new FakeClient();
        client.body = NEWS;
        ExternalDataController controller = new ExternalDataController(client, "news-key", null);

        var response = controller.news("High");

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(client.urls).hasSize(1);
        assertThat(client.urls.get(0)).startsWith("https://newsapi.org/v2/everything?q=%22growth+stocks%22&")
                .contains("searchIn=title&").contains("pageSize=12").contains("apiKey=news-key");
        assertThat(response.getBody())
                .isEqualTo("{\"articles\":[{\"title\":\"Stocks rally\",\"description\":\"Markets up\",\"url\":\"https://news.example/1\",\"topic\":\"Growth stocks\"}]}");
    }

    @Test
    @DisplayName("News is cached per search, and unknown risk levels search like medium")
    void newsCached() {
        FakeClient client = new FakeClient();
        client.body = NEWS;
        ExternalDataController controller = new ExternalDataController(client, "news-key", null);

        controller.news("medium");
        controller.news("whatever");
        controller.news("MEDIUM");

        assertThat(client.urls).hasSize(1);
        assertThat(client.urls.get(0)).contains("q=%22S%26P+500%22+OR+%22Dow+Jones%22");
    }

    @Test
    @DisplayName("Without a news key the endpoint says so; provider failures return 502 and aren't cached")
    void newsFailures() {
        FakeClient client = new FakeClient();
        assertThat(new ExternalDataController(client, "", null).news("low").getStatusCode().value()).isEqualTo(503);
        assertThat(client.urls).isEmpty();

        client.fail = true;
        ExternalDataController controller = new ExternalDataController(client, "news-key", null);
        assertThat(controller.news("low").getStatusCode().value()).isEqualTo(502);
        client.fail = false;
        client.body = NEWS;
        assertThat(controller.news("low").getStatusCode().value()).isEqualTo(200);
        assertThat(client.urls).hasSize(2);
    }

    @Test
    @DisplayName("News with a username: both accounts' holdings and the portfolio's risk pick the topics; each has its own search, articles say why they're there, and topics take turns")
    void newsForHoldings() throws Exception {
        FakeClient client = new FakeClient();
        client.answer = url -> {
            if (url.contains("\"S&P 500\"")) return """
                    {"articles":[{"title":"S&P 500 hits a record","url":"https://n/us1"},
                                 {"title":"Wall Street cheers","url":"https://n/us2"}]}""";
            if (url.contains("\"international stocks\"")) return """
                    {"articles":[{"title":"European shares slip","url":"https://n/intl1"}]}""";
            if (url.contains("\"bond market\"")) return """
                    {"articles":[{"title":"Bond yields slip","url":"https://n/bond1"},
                                 {"title":"Bond Yields Slip","url":"https://n/bond-dupe"}]}""";
            if (url.contains("\"emerging markets\"")) return """
                    {"articles":[{"title":"S&P 500 hits a record","url":"https://n/em-dupe"},
                                 {"title":"Emerging markets rebound","url":"https://n/em1"}]}""";
            if (url.contains("\"Federal Reserve\"")) throw new java.io.UncheckedIOException(new IOException("rate limited"));
            return "{\"articles\":[]}";
        };
        ExternalDataController controller = new ExternalDataController(client, "news-key", null);
        var portfolios = org.mockito.Mockito.mock(com.plotline.backend.service.PortfolioService.class);
        var brokerage = new com.plotline.backend.dto.SavedPortfolio();
        // as the app saves them: the quiz's format, and an edited one
        brokerage.setPortfolio("**Monthly Investment Plan**\n1. **VTI - 60%%**\n   - **Allocation:** $60\n   - **Reason:** Broad US market.\n"
                + "2. **VXUS - 30%**\n   - **Allocation:** $30\n");
        brokerage.setRiskTolerance("Low");
        var roth = new com.plotline.backend.dto.SavedPortfolio();
        roth.setPortfolio("**BND** - 100% - $50.00\n");
        org.mockito.Mockito.when(portfolios.loadOriginalPortfolio("kenny", com.plotline.backend.dto.SavedPortfolio.AccountType.BROKERAGE)).thenReturn(brokerage);
        org.mockito.Mockito.when(portfolios.loadOriginalPortfolio("kenny", com.plotline.backend.dto.SavedPortfolio.AccountType.ROTH_IRA)).thenReturn(roth);
        controller.portfolios = portfolios;

        var response = controller.news("high", "Kenny");

        // VTI, VXUS, BND, then emerging markets and interest rates next to them, then low risk's long-term investing
        assertThat(client.urls).hasSize(6);
        assertThat(String.join(" ", client.urls)).doesNotContain("growth+stocks");
        var articles = new com.fasterxml.jackson.databind.ObjectMapper().readTree(response.getBody()).path("articles");
        List<String> order = new ArrayList<>();
        articles.forEach(a -> order.add(a.path("url").asText() + " " + a.path("topic").asText()));
        // a turn each, then the US market's second; the repeats are dropped and the failed search is left out
        assertThat(order).containsExactly(
                "https://n/us1 US stock market · VTI",
                "https://n/intl1 International stocks · VXUS",
                "https://n/bond1 Bonds · BND",
                "https://n/em1 Emerging markets · VXUS",
                "https://n/us2 US stock market · VTI");
    }

    @Test
    @DisplayName("News: a summary that's really a website's bot check is dropped (the story stays); real summaries stay")
    void botCheckSummaries() throws Exception {
        assertThat(ExternalDataController.isBotCheck("Vercel Security Checkpoint cle1::1796476175-1yPBffuDsuFSQnh83HVpClZmquWLh-TH7")).isTrue();
        assertThat(ExternalDataController.isBotCheck("Just a moment... Enable JavaScript and cookies to continue")).isTrue();
        assertThat(ExternalDataController.isBotCheck("A softer-than-expected November jobs report may have taken some of the spark out of Wall Street's 2027 forecasts")).isFalse();
        assertThat(ExternalDataController.isBotCheck("Cheniere Energy Inc (NYSE:LNG) shares climbed 4.7% in after-hours trading")).isFalse();

        FakeClient client = new FakeClient();
        client.body = """
                {"articles":[{"title":"Strong demand lowers U.S. Treasury yields","url":"https://n/1","description":"Vercel Security Checkpoint cle1::abc"},
                             {"title":"Jobs report shakes up Fed rate bets","url":"https://n/2","description":"A softer jobs report."}]}""";
        var articles = new com.fasterxml.jackson.databind.ObjectMapper()
                .readTree(new ExternalDataController(client, "news-key", null).news("medium").getBody()).path("articles");
        assertThat(articles).hasSize(2);
        // the story with a real summary comes first
        assertThat(articles.get(0).path("description").asText()).isEqualTo("A softer jobs report.");
        assertThat(articles.get(1).path("title").asText()).isEqualTo("Strong demand lowers U.S. Treasury yields");
        assertThat(articles.get(1).has("description")).isFalse();
    }

    @Test
    @DisplayName("News summaries: one that only repeats the headline is replaced by the story's first lines, or dropped")
    void summaryRepeatingTheHeadline() throws Exception {
        assertThat(ExternalDataController.repeatsTitle("Nvidia stock falls after earnings", "Nvidia stock falls after earnings.")).isTrue();
        assertThat(ExternalDataController.repeatsTitle("Nvidia stock falls after earnings", "Nvidia stock falls after earnings report")).isTrue();
        assertThat(ExternalDataController.repeatsTitle("Stocks rally", "Markets up")).isFalse();
        assertThat(ExternalDataController.cleanContent("Shares fell 4% as data-center sales <b>slowed</b>\r\nfor a second quarter… [+2381 chars]"))
                .isEqualTo("Shares fell 4% as data-center sales slowed for a second quarter…");

        FakeClient client = new FakeClient();
        client.body = """
                {"articles":[
                  {"title":"Nvidia stock falls after earnings","url":"https://n/1","description":"Nvidia stock falls after earnings",
                   "content":"Shares fell 4% as data-center sales slowed for a second quarter… [+2381 chars]"},
                  {"title":"Fed holds rates","url":"https://n/2","description":"Fed holds rates.","content":"Fed holds rates [+100 chars]"}]}""";
        var articles = new com.fasterxml.jackson.databind.ObjectMapper()
                .readTree(new ExternalDataController(client, "news-key", null).news("medium").getBody()).path("articles");
        assertThat(articles.get(0).path("description").asText()).isEqualTo("Shares fell 4% as data-center sales slowed for a second quarter…");
        assertThat(articles.get(1).has("description")).isFalse();
    }

    @Test
    @DisplayName("An AI answer with an extra or missing summary still fills the articles it names")
    void aiSummariesMatchedByNumber() throws Exception {
        FakeClient client = new FakeClient();
        client.body = """
                {"articles":[
                  {"title":"Nvidia stock falls after earnings","url":"https://n/1","description":"Shares fell 4% after earnings."},
                  {"title":"Fed holds rates","url":"https://n/2","description":"The Fed kept rates at 4.25% and hinted at a cut in March."}]}""";
        var ai = org.mockito.Mockito.mock(com.plotline.backend.service.OpenAIService.class);
        // 3 entries for 2 articles: one repeated, one numbered past the end
        org.mockito.Mockito.when(ai.estimateJson(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyInt()))
                .thenReturn("{\"summaries\": [{\"n\": 2, \"summary\": \"Rates stay at 4.25%, with a cut hinted for March.\"},"
                        + " {\"n\": 2, \"summary\": \"A second try.\"}, {\"n\": 3, \"summary\": \"Not an article.\"}]}");
        ExternalDataController controller = new ExternalDataController(client, "news-key", null);
        controller.openAI = ai;
        var articles = new com.fasterxml.jackson.databind.ObjectMapper().readTree(controller.news("medium").getBody()).path("articles");
        assertThat(articles.get(0).path("description").asText()).isEqualTo("Shares fell 4% after earnings.");   // not named: kept
        assertThat(articles.get(1).path("description").asText()).isEqualTo("Rates stay at 4.25%, with a cut hinted for March.");
    }

    @Test
    @DisplayName("News: within a topic, stories with a summary come before ones without (each group newest first)")
    void storiesWithSummaryFirst() throws Exception {
        FakeClient client = new FakeClient();
        client.body = """
                {"articles":[
                  {"title":"Treasury yields edge lower","url":"https://n/1"},
                  {"title":"Jobs report shakes up Fed rate bets","url":"https://n/2","description":"A softer jobs report."},
                  {"title":"Dollar slips against the yen","url":"https://n/3","description":"Dollar slips against the yen."},
                  {"title":"Oil climbs on supply worries","url":"https://n/4","description":"Brent rose 2% after output cuts."}]}""";
        var articles = new com.fasterxml.jackson.databind.ObjectMapper()
                .readTree(new ExternalDataController(client, "news-key", null).news("low").getBody()).path("articles");
        List<String> titles = new ArrayList<>();
        articles.forEach(a -> titles.add(a.path("title").asText()));
        assertThat(titles).containsExactly("Jobs report shakes up Fed rate bets", "Oil climbs on supply worries",
                "Treasury yields edge lower", "Dollar slips against the yen");
    }

    @Test
    @DisplayName("A description that starts with the headline shows only the story after it")
    void headlineGluedOnTheFront() {
        String title = "$10,000 in This WisdomTree ETF Buys $9,000 of International Stocks and Adds $6,000 of Treasury Exposure";
        // as NewsAPI sent it on 2026-12-07: the headline, a newline, then the story (in "content", glued on)
        assertThat(ExternalDataController.withoutTitle(title, title + "\nPlenty of retirement portfolios hold international stocks."))
                .isEqualTo("Plenty of retirement portfolios hold international stocks.");
        assertThat(ExternalDataController.withoutTitle(title, title + "Plenty of retirement portfolios…"))
                .isEqualTo("Plenty of retirement portfolios…");
        assertThat(ExternalDataController.withoutTitle("Fed holds rates", "The Fed kept rates at 4.25%."))
                .isEqualTo("The Fed kept rates at 4.25%.");
    }

    @Test
    @DisplayName("News summaries from the AI: one sentence each, from what the news service sent; an empty one or a failure falls back")
    void aiSummaries() throws Exception {
        FakeClient client = new FakeClient();
        client.body = """
                {"articles":[
                  {"title":"Nvidia stock falls after earnings","url":"https://n/1","description":"Nvidia stock falls after earnings",
                   "content":"Shares fell 4% as data-center sales slowed for a second quarter… [+2381 chars]"},
                  {"title":"Fed holds rates","url":"https://n/2","description":"The Fed kept rates at 4.25% and hinted at a cut in March."}]}""";
        var ai = org.mockito.Mockito.mock(com.plotline.backend.service.OpenAIService.class);
        org.mockito.Mockito.when(ai.estimateJson(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyInt()))
                .thenReturn("{\"summaries\": [{\"n\": 1, \"summary\": \"Data-center sales slowed for a second quarter, sending shares down 4%.\"},"
                        + " {\"n\": 2, \"summary\": \"\"}]}");
        ExternalDataController controller = new ExternalDataController(client, "news-key", null);
        controller.openAI = ai;
        var articles = new com.fasterxml.jackson.databind.ObjectMapper().readTree(controller.news("medium").getBody()).path("articles");
        assertThat(articles.get(0).path("description").asText()).isEqualTo("Data-center sales slowed for a second quarter, sending shares down 4%.");
        // the AI found nothing past the headline: the news service's own summary stays (demo 4: a story showed none)
        assertThat(articles.get(1).path("description").asText()).isEqualTo("The Fed kept rates at 4.25% and hinted at a cut in March.");
        // the AI was given the story's text, not asked to make it up
        var question = org.mockito.ArgumentCaptor.forClass(String.class);
        org.mockito.Mockito.verify(ai).estimateJson(org.mockito.ArgumentMatchers.anyString(), question.capture(), org.mockito.ArgumentMatchers.anyInt());
        assertThat(question.getValue()).contains("1. Headline: Nvidia stock falls after earnings").contains("Shares fell 4%")
                .contains("2. Headline: Fed holds rates").contains("hinted at a cut in March");

        // a failure keeps the news service's own (the description, or the story's first lines)
        org.mockito.Mockito.when(ai.estimateJson(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyInt())).thenThrow(new java.io.IOException("OpenAI answered 500"));
        ExternalDataController failing = new ExternalDataController(client, "news-key", null);
        failing.openAI = ai;
        var kept = new com.fasterxml.jackson.databind.ObjectMapper().readTree(failing.news("low").getBody()).path("articles");
        assertThat(kept.get(0).path("description").asText()).startsWith("Shares fell 4%");
        assertThat(kept.get(1).path("description").asText()).isEqualTo("The Fed kept rates at 4.25% and hinted at a cut in March.");
    }

    @Test
    @DisplayName("Food search: the server adds its key (USDA's demo key if none), passes USDA's answer through, and caches by query")
    void foodSearch() {
        FakeClient client = new FakeClient();
        client.body = "{\"foods\":[{\"description\":\"Banana, raw\",\"foodNutrients\":[]}]}";
        ExternalDataController controller = new ExternalDataController(client, null, null);

        var first = controller.foodSearch("  Banana ");
        var again = controller.foodSearch("banana");

        assertThat(first.getBody()).isEqualTo(client.body);
        assertThat(again.getBody()).isEqualTo(client.body);
        assertThat(client.urls).hasSize(1);
        assertThat(client.urls.get(0)).isEqualTo("https://api.nal.usda.gov/fdc/v1/foods/search?query=banana&pageSize=25&api_key=DEMO_KEY");

        assertThat(controller.foodSearch("   ").getBody()).isEqualTo("{\"foods\":[]}");
        assertThat(client.urls).hasSize(1);

        assertThat(new ExternalDataController(client, null, "usda-key").foodSearch("rice").getStatusCode().value()).isEqualTo(200);
        assertThat(client.urls.get(1)).endsWith("api_key=usda-key");
    }
}
