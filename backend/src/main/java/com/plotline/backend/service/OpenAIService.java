package com.plotline.backend.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;


import com.openai.client.OpenAIClient;
import com.openai.client.okhttp.OpenAIOkHttpClient;
import com.openai.errors.OpenAIException;
import com.openai.models.ChatModel;

import com.openai.models.responses.Response;
import com.openai.models.responses.ResponseCreateParams;
import com.openai.models.responses.ResponseOutputText;
import com.plotline.backend.dto.DietaryRestrictions;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.github.cdimascio.dotenv.Dotenv;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;


// For images
//import com.openai.models.shared.Content;
// import com.openai.models.shared.ImageUrl;
import java.util.List;
//import java.util.Map;
import java.util.Map;

@Service
public class OpenAIService {
    private static final Logger log = LoggerFactory.getLogger(OpenAIService.class);


  private final OpenAIClient openAIClient;
  private final ObjectMapper objectMapper = new ObjectMapper();

  @Autowired
  private DietaryRestrictionsService dietaryRestrictionsService;

  @Autowired
  private MealService mealService;

  public OpenAIService() {

    Dotenv dotenv = Dotenv.configure().ignoreIfMissing().load();
    String openaiApiKey = resolveEnv(dotenv, "OPENAI_API_KEY");

    if (openaiApiKey == null || openaiApiKey.isBlank()) {
      log.warn("OPENAI_API_KEY not configured; LLM features are disabled.");
      this.openAIClient = null;
    } else {
      this.openAIClient = OpenAIOkHttpClient.builder()
                          .apiKey(openaiApiKey)
                          .build();
    }

  }

  private static String resolveEnv(Dotenv dotenv, String key) {
    String env = System.getenv(key);
    if (env != null && !env.isBlank()) {
      return env;
    }
    return dotenv.get(key);
  }

  // @Arty5654 @ay-chang @ymehtaa this is an example which sends a user prompt and returns the response
  public String generateResponse(String userMessage) {
    if (openAIClient == null) {
      return "Service Error: OpenAI is not configured.";
    }

    try {

      /*
       * Key:
       * System message: These are instructions to the model to tell it how to act
       * User message: This is the prompt to get answered
       * Model: Try to only use 4o mini unless it gives context window errors
       * Response Format: probably use json and force it to create a list/map for objectMapper parsing
       *  -> if you want to output a list (ie. yash grocery list), add that into system message and ensure the response is an array of objects with the needed fields 
       *  -> define the objects you need as DTO classes and then use ObjectMapper to parse back
       */

      String systemMessage = "You are a helpful assistant. You must ALWAYS respond with a single string of text. If multiple paragraphs are needed, break them up with a single newline character";

      ResponseCreateParams params = ResponseCreateParams.builder()
        .input(userMessage)
        .instructions(systemMessage)
        .model(ChatModel.GPT_4O_MINI)
        .build();

        Response response = openAIClient.responses().create(params);

        ResponseOutputText rot = response.output().get(0).message().get().content().get(0).asOutputText();
        String output = rot.text();

      //System.out.println("OpenAI response:\n" + result);

      return output;

    } catch (OpenAIException e) {
      // error handling and types of errors found in SDK readme

      log.error("generateResponse failed", e);
      return "Service Error";
    }

  }

  /**
   * Analyze a receipt image using GPT-4o Vision API via direct HTTP call.
   */
  public String analyzeReceiptFromImage(String base64Image) {
    try {
      Dotenv dotenv = Dotenv.configure().ignoreIfMissing().load();
      String apiKey = resolveEnv(dotenv, "OPENAI_API_KEY");
      if (apiKey == null || apiKey.isBlank()) {
        return "{\"error\": \"OpenAI API key not configured\"}";
      }

      String systemPrompt = "You are a receipt analysis assistant. Analyze the receipt image and extract all items with their prices. "
          + "Categorize each item into one of these categories: Groceries, Eating Out, Entertainment, Transportation, Utilities, Subscriptions, Miscellaneous. "
          + "Return a JSON object where keys are category names and values are the total amount for that category. "
          + "For example: {\"Groceries\": 45.50, \"Miscellaneous\": 12.99}. "
          + "If an item cannot be categorized, put it in Miscellaneous. "
          + "Only return the JSON object, no other text.";

      // Build JSON properly using ObjectMapper to avoid escaping issues
      Map<String, Object> imageUrl = Map.of("url", "data:image/jpeg;base64," + base64Image, "detail", "high");
      Map<String, Object> imageContent = Map.of("type", "image_url", "image_url", imageUrl);
      Map<String, Object> textContent = Map.of("type", "text", "text", "Please analyze this receipt image and extract the items with prices, categorized.");

      Map<String, Object> systemMessage = Map.of("role", "system", "content", systemPrompt);
      Map<String, Object> userMessage = Map.of("role", "user", "content", List.of(imageContent, textContent));

      Map<String, Object> requestMap = Map.of(
          "model", "gpt-4o",
          "messages", List.of(systemMessage, userMessage),
          "max_tokens", 1000
      );

      String requestBody = objectMapper.writeValueAsString(requestMap);

      java.net.http.HttpClient client = java.net.http.HttpClient.newHttpClient();
      java.net.http.HttpRequest request = java.net.http.HttpRequest.newBuilder()
          .uri(java.net.URI.create("https://api.openai.com/v1/chat/completions"))
          .header("Content-Type", "application/json")
          .header("Authorization", "Bearer " + apiKey)
          .POST(java.net.http.HttpRequest.BodyPublishers.ofString(requestBody))
          .build();

      java.net.http.HttpResponse<String> response = client.send(request, java.net.http.HttpResponse.BodyHandlers.ofString());
      String responseBody = response.body();

      // Log response for debugging
      log.debug("OpenAI API response status: {}", response.statusCode());

      // Check HTTP status code
      if (response.statusCode() != 200) {
        log.warn("OpenAI API returned non-200 status: {} - {}", response.statusCode(), responseBody);
      }

      // Parse response to extract content
      com.fasterxml.jackson.databind.JsonNode root = objectMapper.readTree(responseBody);

      // Check for API error response
      if (root.has("error")) {
        String errorMsg = root.path("error").path("message").asText("Unknown OpenAI error");
        log.error("OpenAI API error: {}", errorMsg);
        return "{\"error\": \"OpenAI API error: " + errorMsg.replace("\"", "'") + "\"}";
      }

      // Check if choices exist
      com.fasterxml.jackson.databind.JsonNode choices = root.path("choices");
      if (choices.isMissingNode() || !choices.isArray() || choices.size() == 0) {
        log.warn("OpenAI returned unexpected response: {}", responseBody);
        return "{\"error\": \"Unexpected response from OpenAI\"}";
      }

      String content = choices.get(0).path("message").path("content").asText();

      // Clean up the response - remove markdown code blocks if present
      content = content.trim();
      if (content.startsWith("```json")) {
        content = content.substring(7);
      } else if (content.startsWith("```")) {
        content = content.substring(3);
      }
      if (content.endsWith("```")) {
        content = content.substring(0, content.length() - 3);
      }
      content = content.trim();

      return content;
    } catch (Exception e) {
      log.error("analyzeReceiptFromImage failed", e);
      return "{\"error\": \"" + com.plotline.backend.util.ErrorMessages.GENERIC + "\"}";
    }
  }




  /**
   * Analyze a food photo using GPT-4o Vision and return nutritional info as JSON array.
   */
  /**
   * What's in a meal photo, as JSON {"items": [...]}: each food's name, estimated edible weight in
   * grams, a USDA search phrase, and the model's own nutrition estimate for that portion (used when
   * USDA has no good match). `note` is the person's optional description ("cooked in olive oil").
   * Throws if the model can't be reached or doesn't answer.
   */
  public String analyzeFoodFromImage(String base64Image, String note) throws Exception {
    Dotenv dotenv = Dotenv.configure().ignoreIfMissing().load();
    String apiKey = resolveEnv(dotenv, "OPENAI_API_KEY");
    if (apiKey == null || apiKey.isBlank()) {
      throw new IllegalStateException("OpenAI API key not configured");
    }

    String systemPrompt = """
        You are a registered dietitian estimating what someone ate from a photo of their meal.
        Identify each distinct food or drink. List sauces, dressings, cheese, butter and cooking oil as
        separate items when they're visible or clearly part of how the dish is made.
        For each item, estimate the edible weight in grams (no bones, peels or containers). Use visual
        scale cues: a dinner plate is about 26 cm across, a fork about 19 cm, a can 12 oz.
        Respond with only this JSON:
        {"items": [{"name": "Grilled chicken thigh", "usdaQuery": "chicken thigh meat only roasted",
                    "grams": 120, "portion": "1 thigh", "calories": 215, "protein": 26, "carbs": 0, "fat": 12}]}
        - name: what it is, as the person would say it
        - usdaQuery: a short generic phrase to find it in the USDA food database: food, part, and how
          it was cooked (e.g. "rice white long-grain cooked", "broccoli boiled"). No brands.
        - grams: estimated edible weight eaten
        - portion: the same amount in everyday words ("1 cup", "2 slices")
        - calories (kcal), protein, carbs, fat (grams): your best estimate for that portion
        If there's no food or drink in the photo, respond {"items": []}.
        """;
    String userText = "What's in this meal, and how much?"
        + (note != null && !note.isBlank() ? " The person adds: \"" + note.strip() + "\"" : "");

    Map<String, Object> imageUrl = Map.of("url", "data:image/jpeg;base64," + base64Image, "detail", "high");
    Map<String, Object> requestMap = Map.of(
        "model", "gpt-4o",
        "temperature", 0,
        "response_format", Map.of("type", "json_object"),
        "max_tokens", 1500,
        "messages", List.of(
            Map.of("role", "system", "content", systemPrompt),
            Map.of("role", "user", "content", List.of(
                Map.of("type", "image_url", "image_url", imageUrl),
                Map.of("type", "text", "text", userText)))));

    java.net.http.HttpRequest request = java.net.http.HttpRequest.newBuilder()
        .uri(java.net.URI.create("https://api.openai.com/v1/chat/completions"))
        .timeout(java.time.Duration.ofSeconds(60))
        .header("Content-Type", "application/json")
        .header("Authorization", "Bearer " + apiKey)
        .POST(java.net.http.HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(requestMap)))
        .build();
    java.net.http.HttpResponse<String> response = java.net.http.HttpClient.newHttpClient()
        .send(request, java.net.http.HttpResponse.BodyHandlers.ofString());
    if (response.statusCode() != 200) {
      log.error("OpenAI food analysis error: {} - {}", response.statusCode(), response.body());
      throw new java.io.IOException("OpenAI answered " + response.statusCode());
    }
    return objectMapper.readTree(response.body()).path("choices").path(0).path("message").path("content").asText();
  }

  /**
   * A small JSON answer from gpt-4o-mini (temperature 0, so the same question gets the same answer):
   * used for cached price estimates like a state's gas price or a city's transit fare.
   */
  public String estimateJson(String instructions, String question) throws Exception {
    return estimateJson(instructions, question, 300);
  }

  /** the same, with room for a longer answer (sorting a batch of merchants) */
  public String estimateJson(String instructions, String question, int maxTokens) throws Exception {
    String apiKey = resolveEnv(Dotenv.configure().ignoreIfMissing().load(), "OPENAI_API_KEY");
    if (apiKey == null || apiKey.isBlank()) throw new java.io.IOException("OpenAI is not configured");
    Map<String, Object> requestMap = Map.of(
        "model", "gpt-4o-mini",
        "temperature", 0,
        "response_format", Map.of("type", "json_object"),
        "max_tokens", maxTokens,
        "messages", List.of(
            Map.of("role", "system", "content", instructions),
            Map.of("role", "user", "content", question)));
    java.net.http.HttpRequest request = java.net.http.HttpRequest.newBuilder()
        .uri(java.net.URI.create("https://api.openai.com/v1/chat/completions"))
        .timeout(java.time.Duration.ofSeconds(30))
        .header("Content-Type", "application/json")
        .header("Authorization", "Bearer " + apiKey)
        .POST(java.net.http.HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(requestMap)))
        .build();
    java.net.http.HttpResponse<String> response = java.net.http.HttpClient.newHttpClient()
        .send(request, java.net.http.HttpResponse.BodyHandlers.ofString());
    if (response.statusCode() != 200) {
      log.error("OpenAI estimate error: {} - {}", response.statusCode(), response.body());
      throw new java.io.IOException("OpenAI answered " + response.statusCode());
    }
    return objectMapper.readTree(response.body()).path("choices").path(0).path("message").path("content").asText();
  }

  // Response for Estimating Groccery Costs
  public String generateResponseGC(String userMessage) {
    if (openAIClient == null) {
      return "Service Error: OpenAI is not configured.";
    }

    try {
        String systemMessage = "You are a helpful financial assistant." +
        "Respond with ONLY a single plain text number rounded to 2 decimals (e.g., 15.75) with no extra characters, punctuation, " +
        "or JSON formatting. Do not wrap your answer in braces or quotes.";
        ResponseCreateParams params = ResponseCreateParams.builder()
            .input(userMessage)
            .instructions(systemMessage)
            .model(ChatModel.GPT_4O_MINI)
            .build();

        Response response = openAIClient.responses().create(params);
        ResponseOutputText rot = response.output().get(0).message().get().content().get(0).asOutputText();
        String output = rot.text();

        //System.out.println("OpenAI response: " + output);
        return output;

    } catch (OpenAIException e) {
      // error handling and types of errors found in SDK readme

      log.error("generateResponseGC failed", e);
      return "Service Error";
    }
  }

  // Calcaulate local taxes
  public String generateResponseLocalTaxes(String userMessage) {
    if (openAIClient == null) {
      return "Service Error: OpenAI is not configured.";
    }

    try {
        String systemMessage = """
                You are a meticulous US LOCAL INCOME TAX calculator.

                OUTPUT FORMAT:
                - Return ONLY a number with two decimals (e.g., 1234.56). No words, symbols, or JSON.

                TASK:
                - Given the city, state, and taxable income,
                compute the **annual** local/municipal income tax on wages.
                - If no local income tax applies for the location, return 0.00.
                - Handle jurisdictions that use:
                - Flat percentages on wages (e.g., MD counties, MI/PA cities, NYC, Detroit, Philly).
                - Surcharges on state liability (e.g., Yonkers = 16.75% of net NY state tax).
                - Per-pay or monthly head taxes (e.g., Denver $5.75/month, Aurora $2/month, WV per pay period).
                    Convert to annual: monthlyx12; “per pay period” assume biweekly (26); weeklyx52.
                - Respect non-tax states and states without municipal income tax.

                KNOWN MUNICIPAL-TAX STATES (non-exhaustive but prioritized):
                DC, AL, CA (SF), CO (Aurora/Denver/Glendale/Greenwood Village/Sheridan head taxes),
                DE (Wilmington), IN (all counties), IA (school district surtaxes), KS (interest/dividends),
                KY (many cities/counties), MD (all counties + Baltimore City), MI (many cities, e.g., Detroit),
                MO (KC and St. Louis earnings tax), NJ (Newark), NY (NYC, Yonkers),
                OH (many cities), OR (TriMet, Lane Co transit taxes), PA (EIT, Philadelphia),
                WV (per pay-period city service fees).
                If the location is outside these, prefer 0.00.

                EXAMPLES (return is value only):

                - Input: CITY=Denver, STATE=CO, ANNUAL_WAGE=65000
                Output: 69.00      # $5.75/month x 12

                - Input: CITY=New York, STATE=NY, ANNUAL_WAGE=90000
                Output:  (NYC city income tax on wages; compute annual dollars)

                - Input: CITY=Philadelphia, STATE=PA, ANNUAL_WAGE=60000
                Output: 2328.54    # Example using current EIT approximation

                - Input: CITY=San Jose, STATE=CA, ANNUAL_WAGE=85000
                Output: 0.00       # No local wage tax (SF is special in CA)

                IMPORTANT:
                - Output must be only the number with two decimals. No explanations.
                """;
        ResponseCreateParams params = ResponseCreateParams.builder()
            .input(userMessage)
            .instructions(systemMessage)
            .model(ChatModel.GPT_4O_MINI)
            .build();

        Response response = openAIClient.responses().create(params);
        ResponseOutputText rot = response.output().get(0).message().get().content().get(0).asOutputText();
        String output = rot.text();

        //System.out.println("OpenAI response: " + output);
        return output;

    } catch (OpenAIException e) {
      // error handling and types of errors found in SDK readme

      log.error("EXAMPLES failed", e);
      return "Service Error";
    }
  }

    public String generateResponsePortfolio(String userMessage) {
      try {
          String systemMessage = """
          You are a helpful financial assistant. Your job is to build personalized investment portfolios.
          Always respond with specific investment assets (e.g., stock tickers like AAPL, MSFT, or ETFs like VTI, QQQ, etc.), their percentage allocation, and a short reason for each.
          Also include how often the user should invest and how much based on their budget.
          Make sure the total adds to 100%%.
          """;          
          //String systemMessage = "You are a helpful financial assistant." + "Your job is to build personalized investment portfolios";
          ResponseCreateParams params = ResponseCreateParams.builder()
              .input(userMessage)
              .instructions(systemMessage)
              .model(ChatModel.GPT_4O_MINI)
              .build();
  
          Response response = openAIClient.responses().create(params);
          ResponseOutputText rot = response.output().get(0).message().get().content().get(0).asOutputText();
          String output = rot.text();
  
          //System.out.println("OpenAI response: " + output);
          return output;
  
      } catch (OpenAIException e) {
        // error handling and types of errors found in SDK readme
  
        log.error("assets failed", e);
        return "Service Error";
      }
  }

  /**
   * One grocery item's price as the store sells it, with how many of the item that package holds,
   * so a list's quantity can be priced in whole packages ("12 taco shells" is one box of 12).
   */
  public GroceryPriceCache.PackPrice estimateGroceryPack(String item, String location) throws Exception {
    String where = location != null && !location.isBlank() ? location : "United States";
    String userPrompt = """
        Item: %s
        Store: a standard supermarket (e.g., Kroger, Walmart, Target) in %s.

        price: the typical retail price in USD of ONE package of this item, as it is usually sold.
        - Use current average retail prices for name-brand or common store-brand products.
        - Do NOT use bulk-store prices (Costco, Sam's Club).
        - Foods usually cooked at home (pasta, rice, raw meat, vegetables) are priced as the uncooked package, even if the name says cooked ("Pasta, cooked" is a box of dry pasta). Items sold ready-made (rotisserie chicken, deli items, cooked shrimp) are priced as sold.
        - Be consistent: the same item should always get a similar price.

        count: how many of the item that one package holds, counted the way a recipe or shopping list counts it.
        A box of taco shells holds 12, a carton of eggs 12, a bag of hamburger buns 8, a box of lasagna noodles about 18.
        Use 1 when the item is sold one at a time (a tomato, an avocado, a gallon of milk, a jar of salsa)
        or by weight (ground beef, cheese, bananas).
        """.formatted(item, where);

    ResponseCreateParams params = ResponseCreateParams.builder()
        .model(ChatModel.GPT_4O_MINI)
        .instructions("""
            You are a grocery price estimator. Your job is to return realistic, consistent retail prices.
            Respond with ONLY a JSON object like {"price": 2.49, "count": 12}.
            No dollar sign, no other text, no explanation.
            """)
        .input(userPrompt)
        .build();

    Response resp = openAIClient.responses().create(params);
    String text = resp.output().get(0).message().get().content().get(0).asOutputText().text();
    return parsePackPrice(text);
  }

  /** {"price": 2.49, "count": 12}, also inside a code fence; a bare number is a price for one */
  static GroceryPriceCache.PackPrice parsePackPrice(String text) throws Exception {
    String body = text.replaceAll("```(json)?", "").trim();
    if (!body.startsWith("{")) return new GroceryPriceCache.PackPrice(Double.parseDouble(body.replace("\"", "").replace("$", "").trim()), 1);
    JsonNode node = new ObjectMapper().readTree(body);
    if (!node.path("price").isNumber()) throw new IllegalArgumentException("no price in " + body);
    return new GroceryPriceCache.PackPrice(node.get("price").asDouble(), node.path("count").asInt(1));
  }


  public String generateBudget(String userMessage) {
    try {
      String systemMessage = "You are a financial assistant.";
      ResponseCreateParams params = ResponseCreateParams.builder()
      .input(userMessage)
      .instructions(systemMessage)
      .model(ChatModel.GPT_4O_MINI)
      .build();

      Response response = openAIClient.responses().create(params);
      ResponseOutputText rot = response.output().get(0).message().get().content().get(0).asOutputText();
      String output = rot.text();

      log.debug("OpenAI response: {}", output);
      return output;

    } catch (OpenAIException e) {
        log.error("generateBudget failed", e);
        return "Service Error";
    }

  }

  /**
   * What a generated grocery item's quantity means. Prices are quantity x (whole packs), so a recipe
   * amount in quantity ("15" for a 15 oz tub) priced fifteen tubs. GroceryQuantity also catches that.
   */
  static final String QUANTITY_RULE = """
      - quantity (int): How many to buy. Count pieces only for things bought and used one by one       (6 eggs, 12 taco shells, 2 tomatoes, 4 burger buns). For anything measured by weight or volume, or sold       in a box, bag, jar, can, tub or bottle (cheese, ricotta, pasta, lasagna noodles, rice, flour, sauces,       spices, oil, milk), quantity is the number of packages to buy, usually 1. Never put ounces, grams, cups       or spoons in quantity; put the amount in notes.""";

  public String generateGroceryListFromMeal(String mealName, DietaryRestrictions dietaryRestrictions) {
    try {
        // Build dietary restrictions string for the prompt
        StringBuilder dietaryInfo = new StringBuilder();
        boolean hasRestrictions = false;

        if (dietaryRestrictions != null) {
            if (dietaryRestrictions.isVegan()) {
                dietaryInfo.append("- Vegan: No animal products including meat, dairy, eggs, honey\n");
                hasRestrictions = true;
            } else if (dietaryRestrictions.isVegetarian()) {
                dietaryInfo.append("- Vegetarian: No meat, fish, or poultry\n");
                hasRestrictions = true;
            }

            if (dietaryRestrictions.isLactoseIntolerant() || dietaryRestrictions.isDairyFree()) {
                dietaryInfo.append("- No dairy products\n");
                hasRestrictions = true;
            }

            if (dietaryRestrictions.isGlutenFree()) {
                dietaryInfo.append("- Gluten-free: No wheat, barley, rye\n");
                hasRestrictions = true;
            }

            if (dietaryRestrictions.isKosher()) {
                dietaryInfo.append("- Kosher: No pork, shellfish, meat and dairy together\n");
                hasRestrictions = true;
            }

            if (dietaryRestrictions.isNutFree()) {
                dietaryInfo.append("- No nuts\n");
                hasRestrictions = true;
            }
        }

        String dietaryPrefix = hasRestrictions ?
            "User has the following dietary restrictions:\n" + dietaryInfo.toString() :
            "User has no specific dietary restrictions.";

        String systemMessage = """
            You are a smart recipe assistant that helps users with dietary restrictions.

            %s

            When given a meal name, analyze if it can be made with these dietary restrictions, then give the
            grocery list to buy for it and the recipe to cook it.

            If the meal cannot be made with these dietary restrictions, respond with a JSON object:
            {"incompatible": true, "reason": "explanation of why the meal can't be made with these restrictions"}

            If the meal requires substitutions to meet dietary restrictions, respond with a JSON object:
            {"modifications": "explanation of the modifications made", "items": [array of grocery items], "meal": recipe}

            If the meal can be made as-is with these dietary restrictions, respond with a JSON object:
            {"items": [array of grocery items], "meal": recipe}

            The recipe (with any substitutions applied) is a JSON object:
            {"mealName": "Meal Name", "ingredients": ["amount + ingredient", ...], "recipe": ["Step 1: ...", "Step 2: ..."], "optionalToppings": ["topping", ...]}

            Each grocery item should include:
            - name (string): The name of the ingredient, in PROPER CASE
            %s
            - notes (string): The amount the recipe needs or the package size, or special instructions

            Example grocery items:
            {"name": "Chicken breast", "quantity": 1, "notes": "1 pound"}
            {"name": "Ricotta cheese", "quantity": 1, "notes": "15 oz container"}
            {"name": "Lasagna noodles", "quantity": 1, "notes": "1 box (12 noodles)"}

            Example: {"items": [{"name": "Eggs", "quantity": 6}, {"name": "Milk", "quantity": 1}],
                      "meal": {"mealName": "Scrambled Eggs", "ingredients": ["4 eggs", "2 tbsp milk"],
                               "recipe": ["Step 1: Whisk the eggs and milk.", "Step 2: Cook over low heat, stirring."],
                               "optionalToppings": ["Chives"]}}

            Respond with ONLY the JSON with no additional text, explanation, or formatting.
            """.formatted(dietaryPrefix, QUANTITY_RULE);

        ResponseCreateParams params = ResponseCreateParams.builder()
            .input(mealName)
            .instructions(systemMessage)
            .model(ChatModel.GPT_4O_MINI)
            .build();

        Response response = openAIClient.responses().create(params);

        // Get response as text
        ResponseOutputText rot = response.output().get(0).message().get().content().get(0).asOutputText();

        // Print the raw JSON response
        String jsonResponse = rot.text();

        return jsonResponse;

    } catch (OpenAIException e) {
        log.error("generateGroceryListFromMeal failed", e);
        return "{\"incompatible\": true, \"reason\": \"Service Error: Unable to process the meal request\"}";
    } catch (Exception e) {
        log.error("generateGroceryListFromMeal failed", e);
        return "{\"incompatible\": true, \"reason\": \"Couldn't check this right now. Please try again.\"}";
    }
  }

  // The original method that the controller calls
  public String generateGroceryListFromMeal(String mealName, String username) throws Exception {
    try {
        // Get the dietary restrictions for this user
        DietaryRestrictions dietaryRestrictions = null;
        try {
            // Assuming dietaryRestrictionsService is autowired
            dietaryRestrictions = dietaryRestrictionsService.getDietaryRestrictions(username);
        } catch (Exception e) {
            // If we can't get dietary restrictions, create default ones (all false)
            dietaryRestrictions = new DietaryRestrictions();
            dietaryRestrictions.setUsername(username);
        }

        // Get raw JSON response from OpenAI with dietary restrictions
        return generateGroceryListFromMeal(mealName, dietaryRestrictions);
    } catch (Exception e) {
        log.error("generateGroceryListFromMeal failed", e);
        throw new Exception("Failed to generate grocery list: " + e.getMessage(), e);
    }
  }

  // Function to generate meal from the list of grocery items (tuples)
  public String generateMealFromGroceryList(String username, String listID, List<Map<String, Object>> groceryItems, DietaryRestrictions dietaryRestrictions) {
    try {
        // Build the grocery items string for OpenAI
        StringBuilder groceryListString = new StringBuilder("Based on the following grocery items, suggest a meal and provide a recipe:\n");
        for (Map<String, Object> itemMap : groceryItems) {
            String name = (String) itemMap.get("name");
            Integer quantity = (Integer) itemMap.get("quantity");
            groceryListString.append(name).append(" - ").append(quantity).append("\n");
        }

        // Build dietary restrictions string for OpenAI (if any)
        StringBuilder dietaryInfo = new StringBuilder();
        boolean hasRestrictions = false;

        if (dietaryRestrictions != null) {
            if (dietaryRestrictions.isVegan()) {
                dietaryInfo.append("- Vegan: No animal products including meat, dairy, eggs, honey\n");
                hasRestrictions = true;
            } else if (dietaryRestrictions.isVegetarian()) {
                dietaryInfo.append("- Vegetarian: No meat, fish, or poultry\n");
                hasRestrictions = true;
            }

            if (dietaryRestrictions.isLactoseIntolerant() || dietaryRestrictions.isDairyFree()) {
                dietaryInfo.append("- No dairy products\n");
                hasRestrictions = true;
            }

            if (dietaryRestrictions.isGlutenFree()) {
                dietaryInfo.append("- Gluten-free: No wheat, barley, rye\n");
                hasRestrictions = true;
            }

            if (dietaryRestrictions.isKosher()) {
                dietaryInfo.append("- Kosher: No pork, shellfish, meat and dairy together\n");
                hasRestrictions = true;
            }

            if (dietaryRestrictions.isNutFree()) {
                dietaryInfo.append("- No nuts\n");
                hasRestrictions = true;
            }
        }

        String dietaryPrefix = hasRestrictions ?
                "User has the following dietary restrictions:\n" + dietaryInfo.toString() :
                "User has no specific dietary restrictions.";

        String systemMessage = """
            You are a helpful assistant that can suggest meals based on available ingredients and dietary restrictions.

            %s

            Please suggest a meal using these ingredients and provide a recipe that can be made with them, while considering the dietary restrictions provided.

            Return the meal details in the following JSON format:

            {
                "mealName": "Meal Name",
                "ingredients": ["ingredient1", "ingredient2", ...],
                "recipe": [
                    "Step 1: ...",
                    "Step 2: ..."
                ],
                "optionalToppings": ["topping1", "topping2", ...]
            }

            Respond with only the JSON with no additional text, explanation, or formatting.
        """.formatted(dietaryPrefix + "\n" + groceryListString.toString());

        ResponseCreateParams params = ResponseCreateParams.builder()
                .input(systemMessage)
                .instructions(systemMessage)
                .model(ChatModel.GPT_4O_MINI)
                .build();

        // Call OpenAI to get a meal suggestion and recipe
        Response response = openAIClient.responses().create(params);

        // Get the response text from OpenAI
        ResponseOutputText rot = response.output().get(0).message().get().content().get(0).asOutputText();
        String mealRecipe = rot.text();

        mealService.createMeal(username, listID, mealRecipe, groceryItems);

        return mealRecipe;

    } catch (OpenAIException e) {
        log.error("generateMealFromGroceryList failed", e);
        return "{\"incompatible\": true, \"reason\": \"Service Error: Unable to process the meal request\"}";
    } catch (Exception e) {
        log.error("generateMealFromGroceryList failed", e);
        return "{\"incompatible\": true, \"reason\": \"Couldn't check this right now. Please try again.\"}";
    }
  }

  public String ratePortfolio(String portfolioText, String accountType) {
    return ratePortfolio(portfolioText, accountType, java.util.List.of());
  }

  /** `fundsToCheck`: mutual fund tickers the symbol directory can't confirm; any that aren't real come back in unknownTickers */
  public String ratePortfolio(String portfolioText, String accountType, java.util.List<String> fundsToCheck) {
    if (openAIClient == null) {
      return "{\"error\": \"OpenAI not configured\"}";
    }
    try {
      String accountHint = "ROTH_IRA".equalsIgnoreCase(accountType)
          ? "This is a Roth IRA portfolio (tax-free qualified withdrawals, long-term growth focus)."
          : "This is a taxable brokerage portfolio (tax efficiency matters, liquidity may be needed).";

      String systemMessage = "You are an expert investment portfolio analyst. "
          + "Rate the given portfolio and return ONLY a valid JSON object with no markdown or extra text. "
          + "Required keys: overallScore (number 1-10), letter (grade like A+/B/C-), summary (string), "
          + "breakdown (object with keys diversification, riskBalance, growthPotential, costEfficiency, accountFit, "
          + "each having score (number 1-10) and comment (string)), suggestions (array of 3 strings)."
          + (fundsToCheck.isEmpty() ? "" : " Also include unknownTickers: an array of any of these mutual fund tickers "
              + "that is not a real, currently traded fund (empty if all are real): " + String.join(", ", fundsToCheck) + ".");

      String userMessage = accountHint + "\n\nPortfolio:\n" + portfolioText;

      ResponseCreateParams params = ResponseCreateParams.builder()
          .input(userMessage)
          .instructions(systemMessage)
          .model(ChatModel.GPT_4O_MINI)
          .temperature(0.0)   // the same holdings get the same score, not B+ one day and B- the next
          .build();

      Response response = openAIClient.responses().create(params);
      ResponseOutputText rot = response.output().get(0).message().get().content().get(0).asOutputText();
      String output = rot.text().trim();

      // Strip markdown fences
      if (output.startsWith("```json")) output = output.substring(7);
      else if (output.startsWith("```")) output = output.substring(3);
      if (output.endsWith("```")) output = output.substring(0, output.length() - 3);
      output = output.trim();

      // Extract JSON by brace boundaries
      int start = output.indexOf('{');
      int end = output.lastIndexOf('}');
      if (start >= 0 && end > start) {
        output = output.substring(start, end + 1);
      }

      return output;
    } catch (Exception e) {
      log.error("ratePortfolio failed", e);
      log.error("ratePortfolio failed: {}: {}", e.getClass().getName(), e.getMessage());
      return "{\"error\": \"" + com.plotline.backend.util.ErrorMessages.GENERIC + "\"}";
    }
  }

  public String generateGroceryListFromGoal(String goal, String username) {
        try {
            // Get the user's dietary restrictions
            DietaryRestrictions dietaryRestrictions = null;
            try {
                dietaryRestrictions = dietaryRestrictionsService.getDietaryRestrictions(username);
            } catch (Exception e) {
                // If we can't get dietary restrictions, create default ones (all false)
                dietaryRestrictions = new DietaryRestrictions();
                dietaryRestrictions.setUsername(username);
            }

            // Build dietary restrictions string for the prompt
            StringBuilder dietaryInfo = new StringBuilder();
            boolean hasRestrictions = false;

            if (dietaryRestrictions != null) {
                if (dietaryRestrictions.isVegan()) {
                    dietaryInfo.append("- Vegan: No animal products including meat, dairy, eggs, honey\n");
                    hasRestrictions = true;
                } else if (dietaryRestrictions.isVegetarian()) {
                    dietaryInfo.append("- Vegetarian: No meat, fish, or poultry\n");
                    hasRestrictions = true;
                }

                if (dietaryRestrictions.isLactoseIntolerant() || dietaryRestrictions.isDairyFree()) {
                    dietaryInfo.append("- No dairy products\n");
                    hasRestrictions = true;
                }

                if (dietaryRestrictions.isGlutenFree()) {
                    dietaryInfo.append("- Gluten-free: No wheat, barley, rye\n");
                    hasRestrictions = true;
                }

                if (dietaryRestrictions.isKosher()) {
                    dietaryInfo.append("- Kosher: No pork, shellfish, meat and dairy together\n");
                    hasRestrictions = true;
                }

                if (dietaryRestrictions.isNutFree()) {
                    dietaryInfo.append("- No nuts\n");
                    hasRestrictions = true;
                }
            }

            String dietaryPrefix = hasRestrictions ?
                "User has the following dietary restrictions:\n" + dietaryInfo.toString() :
                "User has no specific dietary restrictions.";

            // Create the prompt for OpenAI
            String systemMessage = """
                You are a smart health and nutrition assistant that helps users create grocery lists based on their health goals.

                %s

                The user has a health goal: "%s"

                Based on this goal, suggest a healthy meal that aligns with this goal and create a grocery list for it.
                For example, if the goal mentions "protein", create a high-protein meal grocery list.

                The grocery list should be titled "Ingredients for [MEAL NAME]" where [MEAL NAME] is a descriptive name for the suggested meal.

                Respond with a JSON object in this format:
                {
                    "title": "Ingredients for [MEAL NAME]",
                    "items": [
                        {"name": "Item name", "quantity": 1, "notes": "The amount needed or the package size"},
                        {"name": "Ricotta cheese", "quantity": 1, "notes": "15 oz container"},
                        {"name": "Eggs", "quantity": 6, "notes": "large"}
                    ]
                }

                Each item's %s
                Ensure all grocery item quantities are natural numbers greater than 0 (e.g., 1, 2, 3, etc.).
                Ensure all grocery items are in proper case, and provide useful notes.
                Respond with ONLY the JSON with no additional text, explanation, or formatting.
                """.formatted(dietaryPrefix, goal, QUANTITY_RULE.substring(2));

            ResponseCreateParams params = ResponseCreateParams.builder()
                .input(goal)
                .instructions(systemMessage)
                .model(ChatModel.GPT_4O_MINI)
                .build();

            Response response = openAIClient.responses().create(params);

            // Get response as text
            ResponseOutputText rot = response.output().get(0).message().get().content().get(0).asOutputText();

            // Return the raw JSON response
            return rot.text();

        } catch (OpenAIException e) {
            log.error("0 failed", e);
            return "{\"error\": true, \"message\": \"Service Error: Unable to generate grocery list from goal\"}";
        } catch (Exception e) {
            log.error("0 failed", e);
            return "{\"error\": true, \"message\": \"" + com.plotline.backend.util.ErrorMessages.GENERIC + "\"}";
        }
    }
}
