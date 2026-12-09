package com.plotline.backend.investing;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Which tickers in a portfolio are real (from Nasdaq's symbol directory). */
class TickerDirectoryTest {

    /** the directory's format: a header, a line per symbol, a footer */
    private static String directory(String... extra) {
        StringBuilder s = new StringBuilder("Nasdaq Traded|Symbol|Security Name|Listing Exchange|Market Category|ETF|Round Lot Size|Test Issue|Financial Status|CQS Symbol|NASDAQ Symbol|NextShares\n");
        for (String t : extra) s.append("Y|").append(t).append("|Name|P| |Y|100|N||").append(t).append("|").append(t).append("|N\n");
        for (int i = 0; i < 1200; i++) s.append("Y|Z").append(i).append("|Filler|N| |N|100|N||X|X|N\n");
        s.append("Y|ZTEST|Test issue|Q|G|N|100|Y||ZTEST|ZTEST|N\n");
        s.append("File Creation Time: 1202202605:00||||||||||\n");
        return s.toString();
    }

    @Test
    @DisplayName("Holdings are read from the portfolio text the app sends")
    void holdings() {
        assertThat(TickerDirectory.holdings("Holdings:\n- VTI: 60%\n- brk-b: 30%\nBND: 10%"))
            .containsExactly("VTI", "BRK-B", "BND");
    }

    @Test
    @DisplayName("A saved portfolio's holdings are read in the app's own formats (quiz and edited), and typed ones still work")
    void savedHoldings() {
        assertThat(TickerDirectory.savedHoldings("1. **VTI - 40%%**\n   - **Allocation:** $40\n   - **Reason:** Broad.\n2. **DVY - 10%**\n   - **Allocation:** $10"))
            .containsExactly("VTI", "DVY");
        assertThat(TickerDirectory.savedHoldings("**VTI** - 40% - $40.00\n**BRK.B** - 60% - $60.00")).containsExactly("VTI", "BRK.B");
        assertThat(TickerDirectory.savedHoldings("- VTI: 60%\n- BND: 40%")).containsExactly("VTI", "BND");
        assertThat(TickerDirectory.holdings("**VTI** - 40% - $40.00")).isEmpty(); // why the old reader found nothing
    }

    @Test
    @DisplayName("Listed stocks and ETFs pass (BRK-B = BRK.B); made-up ones don't; cash and crypto are fine; funds go to the AI")
    void check() {
        TickerDirectory tickers = new TickerDirectory(() -> directory("VTI", "BRK.B", "SPY"));
        var check = tickers.check(List.of("VTI", "BRK-B", "spy", "VTIQ", "CASH", "BTC", "FXAIX", "ZTEST"));
        assertThat(check.unknown()).containsExactly("VTIQ", "ZTEST");   // a test issue isn't a real ticker
        assertThat(check.funds()).containsExactly("FXAIX");
    }

    @Test
    @DisplayName("If Nasdaq's list can't be loaded, nothing is refused, and it isn't retried on every request")
    void unavailable() {
        AtomicInteger tries = new AtomicInteger();
        TickerDirectory tickers = new TickerDirectory(() -> { tries.incrementAndGet(); throw new IllegalStateException("offline"); });
        assertThat(tickers.check(List.of("VTIQ")).unknown()).isEmpty();
        assertThat(tickers.check(List.of("VTIQ")).unknown()).isEmpty();
        assertThat(tries.get()).isEqualTo(1);
    }
}
