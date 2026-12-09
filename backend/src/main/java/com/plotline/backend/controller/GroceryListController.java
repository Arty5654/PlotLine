package com.plotline.backend.controller;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.plotline.backend.security.ActingUser;
import com.plotline.backend.service.OpenAIService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.plotline.backend.service.MealService;
import com.plotline.backend.service.GroceryPriceCache;
import com.plotline.backend.service.GroceryQuantity;

import com.plotline.backend.dto.GroceryItem;
import com.plotline.backend.dto.GroceryList;
import com.plotline.backend.service.DietaryRestrictionsService;
import com.plotline.backend.service.GroceryListService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.plotline.backend.dto.DietaryRestrictions;
import com.plotline.backend.dto.GroceryCostEstimateRequest;
import com.plotline.backend.dto.GroceryListInvite;

import org.apache.http.HttpStatus;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/groceryLists")
public class GroceryListController {
    private static final Logger log = LoggerFactory.getLogger(GroceryListController.class);


    @Autowired
    private GroceryListService groceryListService;

    @Autowired
    private OpenAIService openAIService;

    @Autowired
    private DietaryRestrictionsService dietaryRestrictionsService;

    @Autowired
    private MealService mealService;

    @Autowired
    private GroceryPriceCache groceryPriceCache;


    // Create grocery list
    @PostMapping("/create-grocery-list")
    @ActingUser(value = {"username"}, others = {"ownerUsername"})
    public ResponseEntity<String> createGroceryList(@RequestBody GroceryList groceryList) {
        try {
            String temp = groceryListService.createGroceryList(groceryList, groceryList.getUsername());
            return ResponseEntity.ok(temp);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body("Error: " + e.getMessage());
        } catch (IOException e) {
            log.error("createGroceryList failed", e);
            return ResponseEntity.status(500).body("Error saving grocery list.");
        }
    }

    // Get all grocery lists for a specific user
    @GetMapping("/get-grocery-lists/{username}")
    public ResponseEntity<List<GroceryList>> getGroceryLists(@PathVariable String username) {
        try {
            List<GroceryList> groceryLists = groceryListService.getGroceryListsForUser(username);
            return ResponseEntity.ok(groceryLists);
        } catch (IOException e) {
            log.error("getGroceryLists failed", e);
            return ResponseEntity.status(500).body(null);
        }
    }

    // Get items from a grocery list
    @GetMapping("/{listId}/items")
    public ResponseEntity<List<GroceryItem>> getItems(@PathVariable String listId, @RequestParam String username) {
        List<GroceryItem> items = groceryListService.getItems(username, listId);
        return ResponseEntity.ok(items);
    }

    // Get a single grocery list, including its current shared members (canonical copy)
    @GetMapping("/{listId}/details")
    public ResponseEntity<GroceryList> getGroceryListDetails(@PathVariable String listId, @RequestParam String username) {
        GroceryList list = groceryListService.getGroceryList(username, listId);
        if (list == null) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(list);
    }

    // Add item to the grocery list
    @PostMapping("/{listId}/items")
    public ResponseEntity<String> addItem(@PathVariable String listId, @RequestParam String username, @RequestBody GroceryItem item) {
        boolean success = groceryListService.addItem(username, listId, item);
        if (success) {
            return ResponseEntity.ok("Item added successfully");
        } else {
            return ResponseEntity.status(400).body("Failed to add item");
        }
    }

    // Delete an entire grocery list
    @DeleteMapping("/{listId}")
    public ResponseEntity<String> deleteGroceryList(@PathVariable String listId, @RequestParam String username) {
        boolean success = groceryListService.deleteGroceryList(username, listId);
        if (success) {
            return ResponseEntity.ok("Grocery list deleted successfully");
        } else {
            return ResponseEntity.status(500).body("Failed to delete grocery list");
        }
    }

    // Delete an item from the grocery list
    @DeleteMapping("/{listId}/items/{itemId}")
    public ResponseEntity<String> deleteItem(@PathVariable String listId, @PathVariable String itemId, @RequestParam String username) {
        boolean success = groceryListService.deleteItem(username, listId, itemId);
        if (success) {
            return ResponseEntity.ok("Item deleted successfully");
        } else {
            return ResponseEntity.status(400).body("Failed to delete item");
        }
    }

    // Toggle the checked status of an item in the grocery list
    @PatchMapping("/{listId}/items/{itemId}/toggle")
    public ResponseEntity<String> toggleItemCheckedStatus(@PathVariable String listId, @PathVariable String itemId, @RequestParam String username) {
        boolean success = groceryListService.toggleChecked(username, listId, itemId);
        if (success) {
            return ResponseEntity.ok("Item checked status toggled successfully");
        } else {
            return ResponseEntity.status(400).body("Failed to toggle item checked status");
        }
    }

    // Endpoint to update the details of an item in the grocery list
    @PutMapping("/{listId}/items/{itemId}")
    public ResponseEntity<String> updateItemDetails(@PathVariable String listId, @RequestParam String username, @RequestBody GroceryItem updatedItem) {
        boolean success = groceryListService.updateItemDetails(username, listId, updatedItem);
        if (success) {
            return ResponseEntity.ok("Item details updated successfully.");
        } else {
            return ResponseEntity.status(400).body("Failed to update item details.");
        }
    }

    // Endpoint to archive a grocery list
    // body is the list itself; for a shared list its username/owner can be a friend
    @PostMapping("/archive/{username}")
    @ActingUser(value = {"username"}, others = {"ownerUsername"}, checkBody = false)
    public ResponseEntity<String> archiveGroceryList(@PathVariable String username, @RequestBody GroceryList groceryList,
                                                     @RequestParam(required = false) Double spentAmount,
                                                     @RequestParam(required = false) String spentDate) {
        try {
            // Ensure that the grocery list object has a valid ID
            if (groceryList.getId() == null) {
                return ResponseEntity.status(HttpStatus.SC_BAD_REQUEST).body("Grocery list must have a valid ID.");
            }
            // Call the service method to archive the grocery list
            String result = groceryListService.archiveGroceryList(groceryList, username, spentAmount, spentDate);
            // Return a success response with the new path of the archived list
            return ResponseEntity.ok("Grocery list archived successfully at: " + result);
        } catch (IOException e) {
            // Handle any IO exceptions, e.g., if there's a problem interacting with S3
            org.slf4j.LoggerFactory.getLogger(getClass()).error("Request failed", e);
            return ResponseEntity.status(HttpStatus.SC_INTERNAL_SERVER_ERROR).body("Failed to archive grocery list.");
        }
    }

    // Endpoing to view archived grocery lists
    @GetMapping("/archived/{username}")
    public ResponseEntity<List<GroceryList>> getArchivedGroceryLists(@PathVariable String username) {
        try {
            // Call the service method to retrieve the archived grocery lists
            List<GroceryList> archivedLists = groceryListService.getArchivedGroceryLists(username);
            // Return the list of archived grocery lists
            return ResponseEntity.ok(archivedLists);
        } catch (IOException e) {
            // Handle any IO exceptions, e.g., if there's a problem interacting with S3
            return ResponseEntity.status(HttpStatus.SC_INTERNAL_SERVER_ERROR).body(null);
        }
    }

    // Permanently delete a single archived grocery list
    @DeleteMapping("/archived/{username}/{listId}")
    public ResponseEntity<String> deleteArchivedGroceryList(@PathVariable String username, @PathVariable String listId) {
        try {
            groceryListService.deleteArchivedGroceryList(username, listId);
            return ResponseEntity.ok("Archived grocery list deleted.");
        } catch (Exception e) {
            org.slf4j.LoggerFactory.getLogger(getClass()).error("Request failed", e);
            return ResponseEntity.status(500).body("Error deleting archived list.");
        }
    }

    // Permanently delete all archived grocery lists for a user
    @DeleteMapping("/archived/{username}")
    public ResponseEntity<String> deleteAllArchivedGroceryLists(@PathVariable String username) {
        try {
            groceryListService.deleteAllArchivedGroceryLists(username);
            return ResponseEntity.ok("All archived grocery lists deleted.");
        } catch (Exception e) {
            org.slf4j.LoggerFactory.getLogger(getClass()).error("Request failed", e);
            return ResponseEntity.status(500).body("Error deleting archived lists.");
        }
    }

    // Endpoint to restore an archived grocery list
    @PostMapping("/restore/{username}")
    @ActingUser(value = {"username"}, others = {"ownerUsername"}, checkBody = false)
    public ResponseEntity<String> restoreGroceryList(@PathVariable String username, @RequestBody GroceryList groceryList) {
        try {
            // Ensure that the grocery list object has a valid ID
            if (groceryList.getId() == null) {
                return ResponseEntity.status(HttpStatus.SC_BAD_REQUEST).body("Grocery list must have a valid ID.");
            }
            // Call the service method to restore the grocery list
            String result = groceryListService.restoreArchivedGroceryList(groceryList, username);
            // Return a success response with the new path of the restored list
            return ResponseEntity.ok("Grocery list restored successfully at: " + result);
        } catch (IOException e) {
            // Handle any IO exceptions, e.g., if there's a problem interacting with S3
            org.slf4j.LoggerFactory.getLogger(getClass()).error("Request failed", e);
            return ResponseEntity.status(HttpStatus.SC_INTERNAL_SERVER_ERROR).body("Failed to restore grocery list.");
        }
    }

    // Endpoint to estimate cost of groccery items
    @PostMapping("/estimate-grocery-cost")
    public ResponseEntity<Double> estimateGroceryCost(@RequestBody GroceryCostEstimateRequest request) {
        try {
            String location = request.getLocation() != null ? request.getLocation() : "United States";
            StringBuilder sb = new StringBuilder("Estimate the total cost in USD of buying the following groceries in " + location +
            ". Here are the groceries to get an average cost of with quantities:\n"
            );

            for (GroceryItem item : request.getItems()) {
                sb.append(item.getQuantity()).append(" x ").append(item.getName()).append("\n");
            }

            String response = openAIService.generateResponseGC(sb.toString());
            Double estimatedCost = Double.parseDouble(response);
            return ResponseEntity.ok(estimatedCost);
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.SC_INTERNAL_SERVER_ERROR)
                    .body(-1.0);
        }
    }

    /**
     * The list is named after the meal it was made for, the same name as its saved recipe
     * ("Vegan Lasagna"), not the typed name plus "(Modified for dietary restrictions)", which
     * didn't match the meal and was cut off everywhere. Without a recipe name, the typed name.
     */
    static String listNameForMeal(String requestedName, JsonNode meal) {
        if (meal != null && meal.isObject()) {
            String name = meal.path("mealName").asText("").trim();
            if (!name.isEmpty()) return name;
        }
        return requestedName.trim();
    }

    @PostMapping("/generate-from-meal")
    public ResponseEntity<String> generateListFromMeal(@RequestBody Map<String, String> request) {
        try {
            // Extract meal name and username from the request
            String mealName = request.get("mealName");
            String username = request.get("username");
    
            // Validate input
            if (mealName == null || mealName.trim().isEmpty()) {
                return ResponseEntity.badRequest().body("Meal name is required");
            }
    
            if (username == null || username.trim().isEmpty()) {
                return ResponseEntity.badRequest().body("Username is required");
            }

            // Parse the response to determine the outcome
            ObjectMapper mapper = new ObjectMapper();
            JsonNode rootNode;
    
            // Fetch dietary restrictions for the user
            DietaryRestrictions dietaryRestrictions = null;
            try {
                dietaryRestrictions = dietaryRestrictionsService.getDietaryRestrictions(username);
            } catch (Exception e) {
                // If we can't get dietary restrictions, create default ones (all false)
                dietaryRestrictions = new DietaryRestrictions();
                dietaryRestrictions.setUsername(username);
            }

            // Get raw response from OpenAI, passing dietary restrictions
            String rawResponse = openAIService.generateGroceryListFromMeal(
                    "Meal: " + mealName, 
                    dietaryRestrictions
            );

            try {
                rootNode = mapper.readTree(rawResponse);
            } catch (Exception e) {
                org.slf4j.LoggerFactory.getLogger(getClass()).error("Request failed", e);
                return ResponseEntity.status(500).body("Invalid response from AI service.");
            }

            // Case 1: Meal is incompatible with dietary restrictions
            if (rootNode.has("incompatible") && rootNode.get("incompatible").asBoolean()) {
                // Return the incompatibility message to the frontend
                String response = "INCOMPATIBLE:" + rawResponse;
                return ResponseEntity.ok(response);
            }

            // The list (and, from the current prompt, its recipe). Older answers were a bare array of items.
            JsonNode itemsNode = rootNode.isArray() ? rootNode : rootNode.get("items");
            if (itemsNode == null || !itemsNode.isArray()) {
                return ResponseEntity.status(500).body("Invalid response format: missing items array");
            }
            // the list and the saved meal both get packages to buy, not recipe amounts
            GroceryQuantity.normalize(itemsNode);
            boolean modified = rootNode.has("modifications");
            JsonNode meal = rootNode.isObject() ? rootNode.get("meal") : null;
            String listName = listNameForMeal(mealName, meal);
            String listId = groceryListService.generateGroceryListFromMeal(
                listName, username, mapper.writeValueAsString(itemsNode), "meal");

            // save the recipe as the list's meal, so the list can open it ("View Recipe")
            if (meal != null && meal.isObject() && meal.has("recipe")) {
                try {
                    List<Map<String, Object>> items = mapper.convertValue(itemsNode, new TypeReference<>() { });
                    mealService.createMeal(username, listId, mapper.writeValueAsString(meal), items);
                } catch (Exception e) {
                    log.error("Saving the recipe for {} failed; the list can still get one later", listId, e);
                }
            }

            if (modified) {
                // Return a special response indicating modifications were made
                Map<String, String> modResponse = new HashMap<>();
                modResponse.put("modifications", rootNode.get("modifications").asText());
                modResponse.put("listId", listId);
                return ResponseEntity.ok("MODIFIED:" + mapper.writeValueAsString(modResponse));
            }
            return ResponseEntity.ok(listId);

        } catch (Exception e) {
            log.error("generateListFromMeal failed", e);
            return ResponseEntity.status(500).body("Error generating grocery list from meal.");
        }
    }

    @PostMapping("/generate-meal-from-list")
    public ResponseEntity<String> generateMealFromList(@RequestBody Map<String, Object> request) {
        try {
            if (request == null) {
                log.debug("Received a null request.");
            }

            // Extract the grocery items list and username from the request
            List<Map<String, Object>> groceryItems = (List<Map<String, Object>>) request.get("items");
            String username = (String) request.get("username");
            String listId = (String) request.get("listId");

            if (groceryItems == null || groceryItems.isEmpty()) {
                return ResponseEntity.badRequest().body("Grocery items list is required");
            }

            if (username == null || username.trim().isEmpty()) {
                return ResponseEntity.badRequest().body("Username is required");
            }

            // Fetch dietary restrictions for the user
            DietaryRestrictions dietaryRestrictions = dietaryRestrictionsService.getDietaryRestrictions(username);

            // Call OpenAIService to generate a meal suggestion from the grocery list
            String mealRecipe = openAIService.generateMealFromGroceryList(username, listId, groceryItems, dietaryRestrictions);

            // Return the generated meal recipe or any error messages
            return ResponseEntity.ok(mealRecipe);

        } catch (Exception e) {
            log.error("generateMealFromList failed", e);
            return ResponseEntity.status(500).body("Error generating meal from list.");
        }
    }

    // Get cost of the groccery item live (as soon as user inputs it into the list)
    /**
     * Total price of the items. Each item's pack price comes from the shared price cache (AI-estimated
     * when new or stale), and an item costs enough whole packs for its quantity: "12 taco shells" is one
     * box of 12, "2 tomatoes" two tomatoes.
     */
    @PostMapping("/estimate-grocery-cost-live")
    public ResponseEntity<Double> estimateGroceryCost2(@RequestBody GroceryCostEstimateRequest request) {
        try {
            String location = request.getLocation() != null ? request.getLocation() : "United States";
            double total = 0;
            for (GroceryItem item : request.getItems() == null ? List.<GroceryItem>of() : request.getItems()) {
                if (item.getName() == null || item.getName().isBlank()) continue;
                GroceryPriceCache.PackPrice pack = groceryPriceCache.packPrice(item.getName(), location,
                        () -> openAIService.estimateGroceryPack(item.getName(), location));
                total += pack.total(item.getQuantity());
            }
            return ResponseEntity.ok(Math.round(total * 100) / 100.0);
        } catch (Exception e) {
            log.error("estimateGroceryCost2 failed", e);
            return ResponseEntity
                .status(HttpStatus.SC_INTERNAL_SERVER_ERROR)
                .body(-1.0);
        }
    }

    // Share a grocery list with another user
    @PostMapping("/share")
    @ActingUser(value = {"fromUsername"}, others = {"toUsername"})
    public ResponseEntity<?> shareGroceryList(@RequestBody Map<String, String> body) {
        try {
            String fromUsername = body.get("fromUsername");
            String toUsername   = body.get("toUsername");
            String listId       = body.get("listId");
            if (fromUsername == null || toUsername == null || listId == null) {
                return ResponseEntity.badRequest().body("fromUsername, toUsername, and listId are required.");
            }
            GroceryListInvite invite = groceryListService.shareGroceryList(fromUsername, toUsername, listId);
            return ResponseEntity.ok(invite);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        } catch (Exception e) {
            log.error("shareGroceryList failed", e);
            return ResponseEntity.status(500).body("Error sharing grocery list.");
        }
    }

    // Get pending incoming grocery list invites for a user
    @GetMapping("/share/pending")
    public ResponseEntity<?> getPendingGroceryInvites(@RequestParam String username) {
        try {
            List<GroceryListInvite> invites = groceryListService.getPendingGroceryInvites(username);
            return ResponseEntity.ok(invites);
        } catch (Exception e) {
            log.error("getPendingGroceryInvites failed", e);
            return ResponseEntity.status(500).body("Error fetching invites.");
        }
    }

    // Owner removes a member from a shared list (unshare)
    @PostMapping("/unshare")
    @ActingUser(value = {"ownerUsername"}, others = {"memberUsername"})
    public ResponseEntity<String> unshareGroceryList(@RequestBody Map<String, String> body) {
        try {
            String ownerUsername  = body.get("ownerUsername");
            String listId         = body.get("listId");
            String memberUsername = body.get("memberUsername");
            if (ownerUsername == null || listId == null || memberUsername == null) {
                return ResponseEntity.badRequest().body("ownerUsername, listId, and memberUsername are required.");
            }
            boolean ok = groceryListService.unshareGroceryList(ownerUsername, listId, memberUsername);
            return ok
                ? ResponseEntity.ok("Member removed from shared list.")
                : ResponseEntity.badRequest().body("Only the list owner can remove members.");
        } catch (Exception e) {
            log.error("unshareGroceryList failed", e);
            return ResponseEntity.status(500).body("Error removing member.");
        }
    }

    // Accept or decline a grocery list invite
    @PostMapping("/share/respond")
    @ActingUser({"recipientUsername"})
    public ResponseEntity<String> respondToGroceryShare(@RequestBody Map<String, String> body) {
        try {
            String recipientUsername = body.get("recipientUsername");
            String inviteId          = body.get("inviteId");
            boolean accept           = Boolean.parseBoolean(body.get("accept"));
            if (recipientUsername == null || inviteId == null) {
                return ResponseEntity.badRequest().body("recipientUsername and inviteId are required.");
            }
            groceryListService.respondToGroceryShare(recipientUsername, inviteId, accept);
            return ResponseEntity.ok(accept ? "List added to your active lists." : "Invite declined.");
        } catch (Exception e) {
            log.error("respondToGroceryShare failed", e);
            return ResponseEntity.status(500).body("Error responding to invite.");
        }
    }

    @PostMapping("/generate-list-from-goal")
    public ResponseEntity<String> generateListFromGoal(@RequestBody Map<String, String> request) {
        try {
            String goal = request.get("goal");
            String username = request.get("username");

            if (goal == null || goal.trim().isEmpty()) {
                return ResponseEntity.badRequest().body("{\"error\": \"Goal is required\"}");
            }

            if (username == null || username.trim().isEmpty()) {
                return ResponseEntity.badRequest().body("{\"error\": \"Username is required\"}");
            }

            // Call OpenAIService to generate a grocery list based on the goal
            String groceryListJson = openAIService.generateGroceryListFromGoal(goal, username);

            // Parse the title from the JSON response to use as list name
            ObjectMapper mapper = new ObjectMapper();
            JsonNode rootNode = mapper.readTree(groceryListJson);
            String listTitle = rootNode.has("title") ? rootNode.get("title").asText() : "Grocery List for " + goal;
            
            // Extract items array
            JsonNode itemsNode = rootNode.get("items");
            if (itemsNode == null || !itemsNode.isArray()) {
                return ResponseEntity.status(500).body("Invalid response format: missing items array");
            }
            
            // Generate the grocery list and save it to S3
            String listId = groceryListService.generateGroceryListFromMeal(listTitle, username, mapper.writeValueAsString(itemsNode), "goal");
            
            // Return the list ID and the full JSON response
            Map<String, String> response = new HashMap<>();
            response.put("listId", listId);
            response.put("data", groceryListJson);
            
            return ResponseEntity.ok(mapper.writeValueAsString(response));
        } catch (Exception e) {
            log.error("generateListFromGoal failed", e);
            return ResponseEntity.status(500).body("Error generating grocery list from goal.");
        }
    }
}

