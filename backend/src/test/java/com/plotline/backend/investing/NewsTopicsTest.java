package com.plotline.backend.investing;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;

/** Stock News: holdings, the themes next to them, and the risk level pick what's searched. */
class NewsTopicsTest {

    private static List<String> labels(List<NewsTopics.Topic> topics) {
        return topics.stream().map(NewsTopics.Topic::label).toList();
    }

    @Test
    @DisplayName("Each holding's own theme first, then the themes next to them, then the risk level's")
    void holdingsThenRelatedThenRisk() {
        assertThat(labels(NewsTopics.plan(List.of("VTI", "VXUS", "BND", "DVY"), "Medium"))).containsExactly(
                "US stock market · VTI", "International stocks · VXUS", "Bonds · BND", "Dividend stocks · DVY",
                "Emerging markets · VXUS", "Interest rates · BND", "Value stocks · DVY");
    }

    @Test
    @DisplayName("A tech ETF brings in semiconductors, AI and quantum computing; low risk leaves out quantum unless it's held")
    void techReachesFurtherWithRisk() {
        assertThat(labels(NewsTopics.plan(List.of("QQQ"), "high"))).containsExactly(
                "Tech stocks · QQQ", "Semiconductors · QQQ", "AI stocks · QQQ", "Quantum computing · QQQ", "Growth stocks");
        assertThat(labels(NewsTopics.plan(List.of("QQQ"), "low"))).containsExactly(
                "Tech stocks · QQQ", "Semiconductors · QQQ", "AI stocks · QQQ", "Long-term investing");
        assertThat(labels(NewsTopics.plan(List.of("QTUM"), "low"))).startsWith("Quantum computing · QTUM");
    }

    @Test
    @DisplayName("Stocks are searched by company name, other tickers by the ticker; cash and one-letter tickers aren't")
    void stocks() {
        assertThat(labels(NewsTopics.plan(List.of("nvda", "PLTR", "SOFI", "CASH", "T"), "medium"))).containsExactly(
                "Nvidia · NVDA", "Palantir · PLTR", "SOFI", "Semiconductors · NVDA", "AI stocks · NVDA",
                "Tech stocks · PLTR", "US stock market");
    }

    @Test
    @DisplayName("No holdings: the risk level alone (low steady, medium the market, high growth)")
    void riskAlone() {
        assertThat(labels(NewsTopics.plan(List.of(), "low"))).containsExactly("Long-term investing");
        assertThat(labels(NewsTopics.plan(null, "whatever"))).containsExactly("US stock market");
        assertThat(NewsTopics.query(NewsTopics.plan(List.of(), "HIGH").get(0).theme())).isEqualTo("\"growth stocks\"");
    }

    @Test
    @DisplayName("At most 8 searches, the first holdings' themes kept, and the risk level always has a place")
    void searchLimit() {
        var topics = NewsTopics.plan(List.of("VTI", "VXUS", "BND", "DVY", "QQQ", "VNQ", "IWM", "XLV", "XLF", "GLD"), "high");
        assertThat(topics).hasSize(NewsTopics.MAX_TOPICS);
        assertThat(labels(topics)).startsWith("US stock market · VTI", "International stocks · VXUS", "Bonds · BND")
                .endsWith("Growth stocks");
    }

    @Test
    @DisplayName("Topics take turns, each newest first; a story two topics found shows once")
    void takeTurns() {
        var out = NewsTopics.takeTurns(List.of(
                List.of("us1", "us2", "us3"),
                List.of(),
                List.of("US1", "em1")), String::toLowerCase, 4);
        assertThat(out).containsExactly("us1", "em1", "us2", "us3");
        assertThat(NewsTopics.takeTurns(List.<List<String>>of(), Function.identity(), 5)).isEmpty();
    }

    @Test
    @DisplayName("US market news needs a US market phrase in the headline, not just \"stock market\" (any country's, or a scam story)")
    void usMarketIsUs() {
        String query = NewsTopics.query(NewsTopics.US_MARKET);
        assertThat(query).contains("\"S&P 500\"", "\"Dow Jones\"", "\"US stocks\"", "\"U.S. stock market\"");
        assertThat(query).doesNotContain(" \"stock market\"").doesNotStartWith("\"stock market\"");
    }
}
