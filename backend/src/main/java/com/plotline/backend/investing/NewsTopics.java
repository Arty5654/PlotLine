package com.plotline.backend.investing;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * What Stock News searches for: the person's holdings, the themes next to them (a tech ETF brings in
 * semiconductors, AI and quantum computing; VXUS brings in emerging markets), and their risk level.
 * Risk also decides how far it reaches: low risk leaves out speculative themes they don't hold
 * themselves, high risk adds growth stocks.
 *
 * Phrases are matched in headlines only (descriptions mention "Wall Street" or "global markets" in passing).
 * Each topic is its own small NewsAPI search, so a busy one (the S&P 500) can't push a quieter one
 * (international stocks) off the page; the server caches each topic's search for everyone who has it
 * (NewsAPI's free plan allows ~100 requests a day), and the page takes articles from each in turn.
 */
public final class NewsTopics {

    private NewsTopics() { }

    /** a theme: its label in the app, the phrases searched for (and matched to label an article) */
    public record Theme(String label, List<String> phrases, boolean speculative) { }

    /** a theme in the search, and the holding that brought it in (null: the risk level did) */
    public record Topic(Theme theme, String holding) {
        /** "International stocks · VXUS"; a stock searched by its own ticker is just "PLTR" */
        public String label() {
            return holding == null || holding.equals(theme.label()) ? theme.label() : theme.label() + " · " + holding;
        }
    }

    // at most this many searches for one person (their own holdings' themes come first)
    public static final int MAX_TOPICS = 8;

    // not a bare "stock market": that matched any country's market, and scam stories ("…loses Rs 27 lakh to stock market scam")
    static final Theme US_MARKET = theme("US stock market", "S&P 500", "Dow Jones", "Nasdaq Composite", "US stocks", "U.S. stocks",
            "US stock market", "U.S. stock market", "Wall Street stocks");
    static final Theme INTERNATIONAL = theme("International stocks", "international stocks", "global stocks", "European shares",
            "European stocks", "Asian shares", "Asian stocks", "Japanese stocks", "Nikkei 225", "Nikkei share average", "FTSE 100", "Stoxx 600");
    static final Theme EMERGING = theme("Emerging markets", "emerging markets", "emerging-market");
    static final Theme BONDS = theme("Bonds", "bond market", "bond yields", "Treasury yields", "Treasuries", "bond funds");
    static final Theme RATES = theme("Interest rates", "Federal Reserve", "Fed", "Fed rate", "interest rates");
    static final Theme DIVIDENDS = theme("Dividend stocks", "dividend stocks", "dividend stock", "dividend", "dividends");
    static final Theme VALUE = theme("Value stocks", "value stocks", "value investing", "undervalued stocks");
    static final Theme GROWTH = theme("Growth stocks", "growth stocks");
    static final Theme TECH = theme("Tech stocks", "tech stocks", "technology stocks");
    static final Theme SEMIS = theme("Semiconductors", "semiconductor", "chip stocks");
    static final Theme AI = theme("AI stocks", "AI stocks", "artificial intelligence stocks");
    static final Theme QUANTUM = new Theme("Quantum computing", List.of("quantum computing"), true);
    static final Theme CLEAN_ENERGY = theme("Clean energy", "clean energy", "solar stocks");
    static final Theme ENERGY = theme("Energy", "oil prices", "energy stocks");
    static final Theme REAL_ESTATE = theme("Real estate", "REITs", "real estate market");
    static final Theme SMALL_CAPS = theme("Small caps", "small-cap stocks", "small caps", "Russell 2000");
    static final Theme HEALTHCARE = theme("Healthcare", "healthcare stocks", "biotech");
    static final Theme BANKS = theme("Banks", "bank stocks", "financial stocks");
    static final Theme GOLD = theme("Gold", "gold prices");
    static final Theme CRYPTO = new Theme("Crypto", List.of("bitcoin", "crypto"), true);
    static final Theme LONG_TERM = theme("Long-term investing", "long-term investing", "index funds", "retirement savings");

    /** the risk level's own theme: low (and unknown) steady, medium the market, high growth */
    static Theme riskTheme(String risk) {
        return switch (risk == null ? "" : risk.trim().toLowerCase(Locale.ROOT)) {
            case "low" -> LONG_TERM;
            case "high" -> GROWTH;
            default -> US_MARKET;
        };
    }

    // the holding's own theme first, then the ones next to it
    private static final Map<String, List<Theme>> TICKERS = new LinkedHashMap<>();
    static {
        add(List.of(US_MARKET), "VTI", "VOO", "SPY", "IVV", "ITOT", "SCHB", "SCHX", "SPLG", "RSP", "VV",
                "FXAIX", "FSKAX", "SWTSX", "SWPPX", "VTSAX", "VFIAX");
        add(List.of(US_MARKET, INTERNATIONAL), "VT", "VTWAX");
        add(List.of(INTERNATIONAL, EMERGING), "VXUS", "IXUS", "VEU", "VTIAX", "FTIHX", "FZILX", "SWISX");
        add(List.of(INTERNATIONAL), "VEA", "IEFA", "EFA", "SCHF");
        add(List.of(EMERGING, INTERNATIONAL), "VWO", "IEMG", "EEM", "SCHE");
        add(List.of(BONDS, RATES), "BND", "AGG", "SCHZ", "VBTLX", "FXNAX", "BNDX", "IUSB", "BIV", "BSV",
                "VGIT", "IEF", "TLT", "SHY", "GOVT", "VTEB", "MUB");
        add(List.of(DIVIDENDS, VALUE), "DVY", "SCHD", "VYM", "VIG", "HDV", "DGRO", "NOBL", "SDY", "SPYD", "JEPI");
        add(List.of(VALUE), "VTV", "IWD", "SCHV");
        add(List.of(GROWTH, TECH), "VUG", "IWF", "SCHG", "MGK");
        add(List.of(TECH, SEMIS, AI, QUANTUM), "QQQ", "QQQM", "VGT", "XLK", "FTEC", "IYW", "ARKK");
        add(List.of(SEMIS, AI, TECH), "SMH", "SOXX", "SOXL");
        add(List.of(AI, TECH, QUANTUM), "BOTZ", "AIQ", "ROBO");
        add(List.of(QUANTUM, TECH), "QTUM");
        add(List.of(CLEAN_ENERGY, ENERGY), "ICLN", "TAN", "QCLN", "PBW");
        add(List.of(ENERGY), "XLE", "VDE");
        add(List.of(REAL_ESTATE, RATES), "VNQ", "SCHH", "XLRE", "VNQI");
        add(List.of(SMALL_CAPS), "VB", "IWM", "IJR", "VBR", "AVUV", "SCHA");
        add(List.of(HEALTHCARE), "XLV", "VHT", "IBB", "XBI");
        add(List.of(BANKS, RATES), "XLF", "VFH", "KRE");
        add(List.of(GOLD), "GLD", "IAU", "GLDM", "SLV");
        add(List.of(CRYPTO), "BTC", "ETH", "SOL", "IBIT", "FBTC", "GBTC", "BITO");
    }

    // single stocks searched by name (a ticker alone matches too much, or too little)
    private static final Map<String, Theme> COMPANIES = new LinkedHashMap<>();
    private static final Map<String, List<Theme>> COMPANY_THEMES = new LinkedHashMap<>();
    static {
        company("NVDA", "Nvidia", SEMIS, AI);
        company("AMD", "AMD", SEMIS, AI);
        company("AVGO", "Broadcom", SEMIS, AI);
        company("TSM", "TSMC", SEMIS, AI);
        company("INTC", "Intel", SEMIS);
        company("AAPL", "Apple", TECH);
        company("MSFT", "Microsoft", TECH, AI);
        company("GOOGL", "Alphabet", TECH, AI);
        company("GOOG", "Alphabet", TECH, AI);
        company("AMZN", "Amazon", TECH);
        company("META", "Meta", TECH, AI);
        company("TSLA", "Tesla", TECH);
        company("PLTR", "Palantir", AI, TECH);
        company("IONQ", "IonQ", QUANTUM);
        company("RGTI", "Rigetti", QUANTUM);
        company("QBTS", "D-Wave", QUANTUM);
        company("BRK.B", "Berkshire Hathaway", VALUE);
        company("JPM", "JPMorgan", BANKS);
        company("COIN", "Coinbase", CRYPTO);
        company("MSTR", "MicroStrategy", CRYPTO);
    }

    /**
     * The topics for these holdings at this risk level, in the order they take turns: each holding's own
     * theme (in the order they're held), then the themes next to them, then the risk level's.
     */
    public static List<Topic> plan(List<String> holdings, String risk) {
        boolean low = riskTheme(risk) == LONG_TERM;
        Map<Theme, String> own = new LinkedHashMap<>(), related = new LinkedHashMap<>();
        for (String raw : holdings == null ? List.<String>of() : holdings) {
            String ticker = raw.trim().toUpperCase(Locale.ROOT).replace('-', '.').replace('/', '.');
            if (ticker.isEmpty() || ticker.equals("CASH")) continue;
            List<Theme> themes = themesFor(ticker);
            if (themes.isEmpty()) continue;
            own.putIfAbsent(themes.get(0), ticker);
            for (Theme t : themes.subList(1, themes.size())) {
                // low risk: nothing speculative they don't hold themselves
                if (low && t.speculative()) continue;
                related.putIfAbsent(t, ticker);
            }
        }
        List<Topic> topics = new ArrayList<>();
        Set<Theme> seen = new LinkedHashSet<>();
        own.forEach((t, h) -> { if (seen.add(t)) topics.add(new Topic(t, h)); });
        related.forEach((t, h) -> { if (seen.add(t)) topics.add(new Topic(t, h)); });
        Theme riskTheme = riskTheme(risk);
        boolean addRisk = seen.add(riskTheme);
        // the risk level always gets a place, even with many holdings
        int room = addRisk ? MAX_TOPICS - 1 : MAX_TOPICS;
        List<Topic> out = new ArrayList<>(topics.subList(0, Math.min(room, topics.size())));
        if (addRisk) out.add(new Topic(riskTheme, null));
        return out;
    }

    // broad fund themes: a crypto story that mentions Treasuries or the Fed in its headline isn't about them
    // (a stablecoin story turned up under Bonds · BND)
    private static final Set<Theme> NO_CRYPTO = Set.of(US_MARKET, INTERNATIONAL, EMERGING, BONDS, RATES, DIVIDENDS,
            VALUE, GROWTH, LONG_TERM, BANKS, GOLD, REAL_ESTATE, SMALL_CAPS);
    private static final java.util.regex.Pattern CRYPTO_WORDS = java.util.regex.Pattern.compile(
            "\\b(crypto\\w*|bitcoin|btc|stablecoins?|ethereum|ether|blockchain|tokens?|tokenized|xrp|solana|dogecoin|defi|nfts?)\\b",
            java.util.regex.Pattern.CASE_INSENSITIVE);

    /** true when the headline is about crypto but the topic is a broad fund theme (Bonds, US stock market…) */
    public static boolean offTopic(Theme theme, String title) {
        return title != null && NO_CRYPTO.contains(theme) && CRYPTO_WORDS.matcher(title).find();
    }

    /** a theme's NewsAPI search: "\"bond market\" OR \"Treasury yields\" OR ..." */
    public static String query(Theme theme) {
        return String.join(" OR ", theme.phrases().stream().map(p -> "\"" + p + "\"").toList());
    }

    /**
     * Up to `limit` articles, taking turns between topics (each topic's newest first), so every holding
     * gets a share. An article two topics found goes to the first.
     */
    public static <A> List<A> takeTurns(List<List<A>> byTopic, java.util.function.Function<A, String> key, int limit) {
        List<A> out = new ArrayList<>();
        Set<String> seen = new java.util.HashSet<>();
        int[] next = new int[byTopic.size()];
        boolean any = true;
        while (any && out.size() < limit) {
            any = false;
            for (int i = 0; i < byTopic.size() && out.size() < limit; i++) {
                List<A> articles = byTopic.get(i);
                while (next[i] < articles.size()) {
                    A a = articles.get(next[i]++);
                    if (seen.add(key.apply(a))) { out.add(a); any = true; break; }
                }
                if (next[i] < articles.size()) any = true;
            }
        }
        return out;
    }

    private static List<Theme> themesFor(String ticker) {
        List<Theme> known = TICKERS.get(ticker);
        if (known != null) return known;
        Theme company = COMPANIES.get(ticker);
        if (company != null) {
            List<Theme> out = new ArrayList<>();
            out.add(company);
            out.addAll(COMPANY_THEMES.get(ticker));
            return out;
        }
        // any other stock: by its ticker, when it's long enough not to match ordinary words ("T", "F")
        return ticker.length() >= 3 && ticker.matches("[A-Z.]+") ? List.of(theme(ticker, ticker)) : List.of();
    }

    private static Theme theme(String label, String... phrases) {
        return new Theme(label, List.of(phrases), false);
    }

    private static void add(List<Theme> themes, String... tickers) {
        for (String t : tickers) TICKERS.put(t, themes);
    }

    private static void company(String ticker, String name, Theme... themes) {
        COMPANIES.put(ticker, theme(name, name));
        COMPANY_THEMES.put(ticker, List.of(themes));
    }
}
