package com.plotline.backend.external;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.plotline.backend.dto.SavedPortfolio;
import com.plotline.backend.dto.SavedPortfolio.AccountType;
import com.plotline.backend.investing.NewsTopics;
import com.plotline.backend.investing.TickerDirectory;
import com.plotline.backend.service.PortfolioService;
import com.plotline.backend.util.UsernameUtils;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;

import io.github.cdimascio.dotenv.Dotenv;

/**
 * Market news (NewsAPI) and food search (USDA FoodData Central), fetched by the server so their
 * API keys stay on the server (Fly secrets NEWS_API_KEY and USDA_FDC_API_KEY) instead of shipping
 * inside the app. Results are cached: news is the same for everyone (and NewsAPI's free plan
 * allows ~100 requests a day), and food searches repeat a lot.
 */
@RestController
public class ExternalDataController {

    private static final Logger log = LoggerFactory.getLogger(ExternalDataController.class);

    // articles fetched for each topic's search; the page shows 30, taking turns between topics
    static final int NEWS_PER_TOPIC = 12;
    static final int NEWS_SHOWN = 30;

    private final ExternalDataClient client;
    private final String newsApiKey;
    private final String usdaApiKey;
    private final ObjectMapper mapper = new ObjectMapper();

    // each topic's articles, shared by everyone whose news includes that topic
    private final Cache<String, List<Map<String, String>>> newsCache = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofHours(2))
            .build();
    private final Cache<String, String> foodCache = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofDays(1))
            .maximumSize(5_000)
            .build();

    @Autowired
    public ExternalDataController(ExternalDataClient client) {
        this(client, env("NEWS_API_KEY"), env("USDA_FDC_API_KEY"));
    }

    // for tests
    ExternalDataController(ExternalDataClient client, String newsApiKey, String usdaApiKey) {
        this.client = client;
        this.newsApiKey = newsApiKey;
        // USDA's shared demo key works (with low limits) until a real one is set
        this.usdaApiKey = usdaApiKey == null || usdaApiKey.isBlank() ? "DEMO_KEY" : usdaApiKey;
        if (newsApiKey == null || newsApiKey.isBlank()) log.warn("NEWS_API_KEY not set; market news is disabled");
    }

    private static String env(String name) {
        String value = System.getenv(name);
        return value != null && !value.isBlank() ? value : Dotenv.configure().ignoreIfMissing().load().get(name);
    }

    // the person's portfolios (optional: tests without one search by risk level alone)
    @Autowired(required = false)
    PortfolioService portfolios;

    /** for tests: the risk level alone */
    ResponseEntity<String> news(String risk) {
        return news(risk, null);
    }

    /**
     * {"articles": [{"title", "description", "url", "topic"}]}: news about the person's holdings (both accounts),
     * the themes next to them and their risk level (see {@link NewsTopics}). "topic" says why an article is
     * there ("International stocks · VXUS"). Without a username (older apps), or when their portfolio can't be
     * read, the risk level picks the news: low, medium (default) or high.
     */
    @GetMapping("/api/news")
    public ResponseEntity<String> news(@RequestParam(defaultValue = "medium") String risk,
                                       @RequestParam(required = false) String username) {
        if (newsApiKey == null || newsApiKey.isBlank()) {
            return error(HttpStatus.SERVICE_UNAVAILABLE, "News isn't available right now.");
        }
        List<String> holdings = new ArrayList<>();
        String portfolioRisk = null;
        if (username != null && !username.isBlank() && portfolios != null) {
            try {
                String user = UsernameUtils.normalize(username);
                for (AccountType account : AccountType.values()) {
                    SavedPortfolio p = portfolios.loadEditedPortfolio(user, account);
                    if (p == null) p = portfolios.loadOriginalPortfolio(user, account);
                    if (p == null) continue;
                    for (String t : TickerDirectory.savedHoldings(p.getPortfolio())) if (!holdings.contains(t)) holdings.add(t);
                    if (portfolioRisk == null) portfolioRisk = riskOf(user, account, p);
                }
            } catch (Exception e) {
                log.warn("Couldn't read the portfolio for news; using the risk level alone", e);
            }
        }
        List<NewsTopics.Topic> topics = NewsTopics.plan(holdings, portfolioRisk != null ? portfolioRisk : risk);
        // each topic's own search (in parallel; a topic that fails is left out, unless they all do)
        List<List<Map<String, String>>> byTopic = new ArrayList<>(topics.parallelStream().map(topic -> {
            try {
                List<Map<String, String>> labelled = new ArrayList<>();
                for (Map<String, String> a : newsCache.get(NewsTopics.query(topic.theme()), this::fetchNews)) {
                    if (NewsTopics.offTopic(topic.theme(), a.get("title"))) continue;
                    Map<String, String> article = new LinkedHashMap<>(a);
                    article.put("topic", topic.label());
                    labelled.add(article);
                }
                return withSummaryFirst(labelled);
            } catch (UncheckedIOException e) {
                log.warn("News fetch failed for {}: {}", topic.theme().label(), e.getCause().toString());
                return (List<Map<String, String>>) null;
            }
        }).toList());
        if (byTopic.stream().allMatch(java.util.Objects::isNull)) {
            return error(HttpStatus.BAD_GATEWAY, "Couldn't load news. Please try again.");
        }
        byTopic.replaceAll(l -> l == null ? List.of() : l);
        try {
            return json(mapper.writeValueAsString(Map.of("articles",
                    NewsTopics.takeTurns(byTopic, a -> a.get("title").trim().toLowerCase(), NEWS_SHOWN))));
        } catch (IOException e) {
            return error(HttpStatus.INTERNAL_SERVER_ERROR, "Couldn't load news. Please try again.");
        }
    }

    /** a topic's stories that have a summary come first (each group stays newest first) */
    static List<Map<String, String>> withSummaryFirst(List<Map<String, String>> articles) {
        List<Map<String, String>> out = new ArrayList<>(articles);
        out.sort(java.util.Comparator.comparing(a -> a.get("description") == null || a.get("description").isBlank()));
        return out;
    }

    /** the quiz's risk level ("Edited" portfolios keep the original's) */
    private String riskOf(String user, AccountType account, SavedPortfolio p) {
        String risk = p.getRiskTolerance();
        if (risk == null || risk.equalsIgnoreCase("Edited")) {
            SavedPortfolio original = portfolios.loadOriginalPortfolio(user, account);
            risk = original == null ? null : original.getRiskTolerance();
        }
        return risk == null || risk.equalsIgnoreCase("Edited") ? null : risk;
    }

    private List<Map<String, String>> fetchNews(String query) {
        try {
            String url = "https://newsapi.org/v2/everything?q=" + encode(query)
                    + "&searchIn=title&sortBy=publishedAt&language=en&pageSize=" + NEWS_PER_TOPIC
                    + "&apiKey=" + encode(newsApiKey);
            JsonNode body = mapper.readTree(client.get(url));
            List<Map<String, String>> articles = new ArrayList<>();
            List<String> sourceTexts = new ArrayList<>();
            Set<String> titles = new HashSet<>();
            for (JsonNode a : body.path("articles")) {
                String title = a.path("title").asText("");
                String link = a.path("url").asText("");
                if (title.isBlank() || link.isBlank() || "[Removed]".equals(title)) continue;
                if (!titles.add(title.trim().toLowerCase())) continue; // the same story from two outlets
                String description = withoutTitle(title, a.path("description").asText(""));
                if (isBotCheck(description)) description = "";
                String content = withoutTitle(title, cleanContent(a.path("content").asText("")));
                if (isBotCheck(content)) content = "";
                Map<String, String> article = new LinkedHashMap<>();
                article.put("title", title);
                String summary = fallbackSummary(title, description, content);
                if (summary != null) article.put("description", summary);
                article.put("url", link);
                articles.add(article);
                sourceTexts.add((description + " " + content).trim());
            }
            summarize(articles, sourceTexts);
            return articles;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // writes the line under each headline (optional: tests and setups without OpenAI use the news service's own)
    @Autowired(required = false)
    com.plotline.backend.service.OpenAIService openAI;

    static final String SUMMARY_INSTRUCTIONS = """
            You write the one-line summary shown under a news headline in a personal finance app.
            For each numbered article you get its headline and the text the news service gave
            (a short description and the first lines of the story).
            Write one plain sentence, at most 30 words, that says what happened or why it matters,
            adding something the headline doesn't already say. Use only facts from that text: no numbers,
            names or claims that aren't there, no opinions and no investment advice.
            If the text adds nothing beyond the headline, use an empty string.
            Respond with JSON: {"summaries": [{"n": 1, "summary": "..."}, {"n": 2, "summary": "..."}]},
            one entry per article, where n is the article's number.
            """;

    /**
     * Many stories' descriptions just repeat the headline. The AI writes one sentence from what the news
     * service sent (temperature 0, and once per search: the result is cached with the articles). If it
     * fails, each article keeps {@link #fallbackSummary}.
     */
    void summarize(List<Map<String, String>> articles, List<String> sourceTexts) {
        if (openAI == null || articles.isEmpty()) return;
        StringBuilder question = new StringBuilder();
        for (int i = 0; i < articles.size(); i++) {
            String text = sourceTexts.get(i);
            question.append(i + 1).append(". Headline: ").append(articles.get(i).get("title")).append("\n")
                    .append("Text: ").append(text.isBlank() ? "(none)" : text.length() > 700 ? text.substring(0, 700) : text)
                    .append("\n\n");
        }
        try {
            String answer = openAI.estimateJson(SUMMARY_INSTRUCTIONS, question.toString(), 90 * articles.size() + 100);
            if (answer == null) return;
            JsonNode summaries = mapper.readTree(answer).path("summaries");
            if (!summaries.isArray()) return;
            // each summary names its article, so an extra or missing one (the model once sent 11 for 10)
            // only leaves that article with the news service's own line
            Set<Integer> done = new HashSet<>();
            for (int k = 0; k < summaries.size(); k++) {
                JsonNode entry = summaries.get(k);
                int i = entry.isObject() ? entry.path("n").asInt(0) - 1
                        : summaries.size() == articles.size() ? k : -1;      // a plain list, in order
                if (i < 0 || i >= articles.size() || !done.add(i)) continue;
                String line = (entry.isObject() ? entry.path("summary") : entry).asText("").strip();
                Map<String, String> article = articles.get(i);
                // an empty or headline-only line keeps the news service's own summary (already free of repeats)
                if (!line.isEmpty() && !repeatsTitle(article.get("title"), line)) article.put("description", line);
            }
            if (done.size() < articles.size()) {
                log.warn("News summaries came back for {} of {} articles; the rest keep the news service's", done.size(), articles.size());
            }
        } catch (Exception e) {
            log.warn("News summaries failed; using the news service's: {}", e.toString());
        }
    }

    /** the description, or else the story's first lines, unless it only repeats the headline */
    static String fallbackSummary(String title, String description, String content) {
        for (String text : new String[] { description, content }) {
            if (text != null && !text.isBlank() && !repeatsTitle(title, text)) return text.strip();
        }
        return null;
    }

    /**
     * Some outlets start the description with the headline itself ("$10,000 in This WisdomTree ETF Buys ...
     * Treasury Exposure\nPlenty of retirement portfolios..."; in "content" even glued on: "ExposurePlenty"):
     * the text after it is the actual story.
     */
    static String withoutTitle(String title, String text) {
        if (text == null) return "";
        String t = text.strip(), head = title == null ? "" : title.strip();
        if (head.isEmpty() || !t.regionMatches(true, 0, head, 0, head.length())) return t;
        return t.substring(head.length()).replaceFirst("^[\\s\\p{Punct}–—]+", "").strip();
    }

    /** NewsAPI's "content": the story's first ~200 characters, cut off with "… [+1234 chars]" */
    static String cleanContent(String content) {
        if (content == null) return "";
        return content.replaceAll("\\[\\+\\d+ chars]$", "").replaceAll("<[^>]+>", " ")
                .replaceAll("[\\r\\n]+", " ").replaceAll("\\s{2,}", " ").strip();
    }

    /** a summary that says nothing the headline doesn't: nearly all of its words are the headline's */
    static boolean repeatsTitle(String title, String text) {
        List<String> words = words(text);
        if (words.isEmpty()) return true;
        Set<String> titleWords = new HashSet<>(words(title));
        long shared = words.stream().filter(titleWords::contains).count();
        return shared == words.size() || (double) shared / words.size() >= 0.8;
    }

    private static List<String> words(String text) {
        List<String> out = new ArrayList<>();
        for (String w : (text == null ? "" : text.toLowerCase()).split("[^a-z0-9&$%.]+")) {
            String t = w.replaceAll("^\\.+|\\.+$", "");
            if (!t.isEmpty()) out.add(t);
        }
        return out;
    }

    // a news site's bot check, picked up as the story's summary ("Vercel Security Checkpoint cle1::…")
    private static final java.util.regex.Pattern BOT_CHECK = java.util.regex.Pattern.compile(
            "(?i)security checkpoint|just a moment\\.\\.\\.|attention required|checking your browser|verify(ing)? you are (a )?human"
            + "|are you a robot|enable javascript|access denied|captcha|\\bcle1::");

    /** a summary that's really a website's bot check, not the story: the story is shown without one */
    static boolean isBotCheck(String description) {
        return BOT_CHECK.matcher(description).find();
    }

    /** USDA FoodData Central search results, as USDA returns them (25 per page) */
    @GetMapping("/api/nutrition/food-search")
    public ResponseEntity<String> foodSearch(@RequestParam(name = "q", defaultValue = "") String query) {
        String q = query.trim().toLowerCase();
        if (q.isEmpty()) return json("{\"foods\":[]}");
        if (q.length() > 100) q = q.substring(0, 100);
        try {
            return json(foodCache.get(q, this::fetchFoods));
        } catch (UncheckedIOException e) {
            log.warn("Food search failed: {}", e.getCause().toString());
            return error(HttpStatus.BAD_GATEWAY, "Couldn't search foods. Please try again.");
        }
    }

    private String fetchFoods(String q) {
        try {
            return client.get("https://api.nal.usda.gov/fdc/v1/foods/search?query=" + encode(q)
                    + "&pageSize=25&api_key=" + encode(usdaApiKey));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static ResponseEntity<String> json(String body) {
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(body);
    }

    private ResponseEntity<String> error(HttpStatus status, String message) {
        try {
            return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON)
                    .body(mapper.writeValueAsString(Map.of("success", false, "error", message)));
        } catch (IOException e) {
            return ResponseEntity.status(status).build();
        }
    }
}
