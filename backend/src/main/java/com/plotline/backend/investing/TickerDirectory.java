package com.plotline.backend.investing;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Which tickers are real: every stock and ETF traded on a US exchange, from Nasdaq's free daily
 * symbol directory (loaded once a day). Mutual funds aren't in it; their tickers are five letters
 * ending in X (FXAIX, VTSAX), so those are left for the AI rating to check. If the directory can't
 * be loaded, nothing is refused (the rating works as before).
 */
@Component
public class TickerDirectory {
    private static final Logger log = LoggerFactory.getLogger(TickerDirectory.class);
    private static final String SOURCE = "https://www.nasdaqtrader.com/dynamic/SymDir/nasdaqtraded.txt";
    private static final Duration KEEP = Duration.ofHours(24);
    private static final Duration RETRY = Duration.ofMinutes(10);

    /** holdings that aren't exchange tickers but are fine in a portfolio */
    static final Set<String> NOT_LISTED = Set.of("CASH", "BTC", "ETH", "SOL");
    private static final Pattern FUND = Pattern.compile("[A-Z]{4}X");
    /** "- VTI: 60%" or "VTI: 60%" */
    private static final Pattern HOLDING = Pattern.compile("^\\s*[-*•]?\\s*([A-Za-z][A-Za-z0-9.\\-/]{0,9})\\s*:", Pattern.MULTILINE);

    private final Supplier<String> source;
    private volatile Set<String> symbols;
    private volatile Instant loadedAt = Instant.EPOCH;
    private volatile Instant triedAt = Instant.EPOCH;

    @Autowired
    public TickerDirectory() {
        this(TickerDirectory::download);
    }

    TickerDirectory(Supplier<String> source) {
        this.source = source;
    }

    /** what a portfolio's holdings check found */
    public record Check(List<String> unknown, List<String> funds) { }

    /** the holdings in a portfolio's text ("Holdings:" headings aren't holdings) */
    public static List<String> holdings(String portfolioText) {
        Set<String> found = new LinkedHashSet<>();
        Matcher m = HOLDING.matcher(portfolioText == null ? "" : portfolioText);
        while (m.find()) {
            String t = m.group(1).toUpperCase(Locale.ROOT);
            if (!t.equals("HOLDINGS") && !t.equals("PORTFOLIO")) found.add(t);
        }
        return new ArrayList<>(found);
    }

    /**
     * The holdings in a saved portfolio. The app saves "**VTI - 40%** … Allocation: $40" (from the quiz)
     * or "**VTI** - 40% - $40.00" (edited), not the "VTI: 40%" people type to rate one; that's read too.
     */
    public static List<String> savedHoldings(String portfolioText) {
        List<String> saved = InvestorFacts.tickers(portfolioText);
        return saved.isEmpty() ? holdings(portfolioText) : saved;
    }

    /** unknown: not a listed stock or ETF (empty if the directory couldn't be loaded); funds: for the AI to check */
    public Check check(List<String> tickers) {
        Set<String> known = symbols();
        List<String> unknown = new ArrayList<>(), funds = new ArrayList<>();
        for (String raw : tickers) {
            String t = normalize(raw);
            if (NOT_LISTED.contains(t)) continue;
            if (known != null && known.contains(t)) continue;
            if (FUND.matcher(t).matches()) { funds.add(t); continue; }
            if (known != null) unknown.add(t);
        }
        return new Check(unknown, funds);
    }

    /** BRK-B, BRK/B and brk.b are the same ticker */
    static String normalize(String ticker) {
        return ticker.trim().toUpperCase(Locale.ROOT).replace('-', '.').replace('/', '.');
    }

    private Set<String> symbols() {
        Instant now = Instant.now();
        boolean stale = symbols == null || loadedAt.plus(KEEP).isBefore(now);
        if (stale && triedAt.plus(RETRY).isBefore(now)) {
            synchronized (this) {
                if (triedAt.plus(RETRY).isBefore(Instant.now())) {
                    triedAt = Instant.now();
                    try {
                        symbols = parse(source.get());
                        loadedAt = Instant.now();
                        log.info("Ticker directory loaded: {} symbols", symbols.size());
                    } catch (Exception e) {
                        log.warn("Couldn't load the ticker directory (tickers aren't checked until it loads): {}", e.getMessage());
                    }
                }
            }
        }
        return symbols;
    }

    /** "Nasdaq Traded|Symbol|Security Name|…|Test Issue|…": real symbols, test issues left out */
    static Set<String> parse(String text) {
        Set<String> out = new HashSet<>();
        String[] lines = text.split("\\R");
        if (lines.length < 2 || !lines[0].contains("Symbol")) throw new IllegalStateException("Not the symbol directory");
        String[] header = lines[0].split("\\|");
        int symbol = indexOf(header, "Symbol"), test = indexOf(header, "Test Issue");
        for (int i = 1; i < lines.length; i++) {
            String[] cols = lines[i].split("\\|", -1);
            if (cols.length <= symbol || cols[symbol].isBlank()) continue;   // the "File Creation Time" footer
            if (test >= 0 && cols.length > test && "Y".equals(cols[test])) continue;
            out.add(normalize(cols[symbol]));
        }
        if (out.size() < 1000) throw new IllegalStateException("Only " + out.size() + " symbols");
        return out;
    }

    private static int indexOf(String[] header, String name) {
        for (int i = 0; i < header.length; i++) if (header[i].trim().equals(name)) return i;
        return -1;
    }

    private static String download() {
        try {
            HttpResponse<String> response = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build()
                .send(HttpRequest.newBuilder(URI.create(SOURCE)).timeout(Duration.ofSeconds(20)).GET().build(),
                      HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) throw new IllegalStateException("HTTP " + response.statusCode());
            return response.body();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        } catch (Exception e) {
            throw new IllegalStateException(e.getMessage(), e);
        }
    }
}
