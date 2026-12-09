package com.plotline.backend.controller;

import com.plotline.backend.service.S3Service;
import com.plotline.backend.service.WeeklyGoalsService;
import com.plotline.backend.service.FriendsFeedService;
import com.plotline.backend.service.LongTermGoalsService;
import com.plotline.backend.dto.FriendPost;
import com.plotline.backend.dto.LongTermGoal;
import com.plotline.backend.dto.LongTermStep;
import com.plotline.backend.dto.TaskItem;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/goals")
public class WeeklyGoalsController {

  @Autowired
  private FriendsFeedService friendsFeedService;

  private final LongTermGoalsService longTermGoalsService;
  private final WeeklyGoalsService weeklyGoalsService;
  private final S3Service s3Service;

  public WeeklyGoalsController(S3Service s3Service, WeeklyGoalsService weeklyGoalsService,
      LongTermGoalsService longTermGoalsService) {
    this.s3Service = s3Service;
    this.weeklyGoalsService = weeklyGoalsService;
    this.longTermGoalsService = longTermGoalsService;
  }

  @GetMapping("/{username}")
  public Map<String, Object> getWeeklyGoals(@PathVariable String username) throws IOException {
    return weeklyGoalsService.getWeeklyGoals(username);
  }

  @PostMapping("/{username}")
  public ResponseEntity<String> addGoal(@PathVariable String username, @RequestBody TaskItem newTask)
      throws IOException {
    boolean success = weeklyGoalsService.addGoalToS3(username, newTask);
    if (success) {
      LinkedStep link = LinkedStep.of(newTask);
      if (link != null) longTermGoalsService.setStepWeeklyGoal(username, link.goalId, link.stepId, newTask.getId());
      return ResponseEntity.ok("Goal added successfully!");
    } else {
      return ResponseEntity.status(500).body("Failed to add goal.");
    }
  }

  @DeleteMapping("/{username}/{taskId}")
  public ResponseEntity<String> deleteGoal(@PathVariable String username, @PathVariable int taskId) throws IOException {
    LinkedStep link = LinkedStep.of(weeklyGoalsService.findGoal(username, taskId));
    boolean success = weeklyGoalsService.deleteGoalFromS3(username, taskId);
    if (success) {
      if (link != null) longTermGoalsService.setStepWeeklyGoal(username, link.goalId, link.stepId, null);
      return ResponseEntity.ok("Goal deleted successfully!");
    } else {
      return ResponseEntity.status(500).body("Failed to delete goal.");
    }
  }

  @PutMapping("/{username}/{taskId}")
  public ResponseEntity<String> updateGoal(@PathVariable String username, @PathVariable int taskId,
      @RequestBody TaskItem updatedTask) throws IOException {
    boolean success = weeklyGoalsService.updateGoalInS3(username, taskId, updatedTask);
    if (success) {
      return ResponseEntity.ok("Goal updated successfully!");
    } else {
      return ResponseEntity.status(500).body("Failed to update goal.");
    }
  }

  @DeleteMapping("/{username}/reset")
  public ResponseEntity<String> resetGoals(@PathVariable String username) throws IOException {
    boolean success = weeklyGoalsService.resetGoalsInS3(username);
    if (success) {
      longTermGoalsService.dropWeeklyLinksExcept(username, java.util.Set.of()); // their steps aren't weekly anymore
      return ResponseEntity.ok("All goals have been reset!");
    } else {
      return ResponseEntity.status(500).body("Failed to reset goals.");
    }
  }

  @PutMapping("/{username}/{taskId}/completion")
  public ResponseEntity<String> updateGoalCompletion(
      @PathVariable String username,
      @PathVariable int taskId,
      @RequestBody Map<String, Boolean> request) throws IOException {
    boolean isCompleted = request.get("isCompleted");
    boolean share = shares(request);
    boolean success = weeklyGoalsService.updateGoalCompletionInS3(username, taskId, isCompleted, share);
    if (success) {
      // a weekly goal made from a long-term step checks that step off too
      LinkedStep link = LinkedStep.of(weeklyGoalsService.findGoal(username, taskId));
      if (link != null) {
        LongTermStep step = longTermGoalsService.findStep(username, link.goalId, link.stepId);
        if (step != null && step.isCompleted() != isCompleted) {
          longTermGoalsService.updateStepCompletionInS3(username, link.goalId, link.stepId, isCompleted, share);
        }
      }
      return ResponseEntity.ok("Task completion updated successfully!");
    } else {
      return ResponseEntity.status(500).body("Failed to update task completion.");
    }
  }

  // the app asks "Post to Chat?" when a goal is finished and sends "share": false for "Not now";
  // older apps don't send it, so they keep posting. One answer covers a linked weekly goal and long-term step.
  private static boolean shares(Map<String, Boolean> request) {
    return !Boolean.FALSE.equals(request.get("share"));
  }

  /* LONG TERM GOALS */

  @PostMapping("/{username}/long-term")
  public ResponseEntity<String> addLongTermGoal(@PathVariable String username, @RequestBody LongTermGoal newGoal) {
    boolean success = longTermGoalsService.addLongTermGoalToS3(username, newGoal);
    return success
        ? ResponseEntity.ok("Long-term goal added!")
        : ResponseEntity.status(500).body("Failed to add long-term goal.");
  }

  // edit a long-term goal: title, target date, reminders, steps
  @PutMapping("/{username}/long-term/{goalId}")
  public ResponseEntity<String> updateLongTermGoal(@PathVariable String username, @PathVariable UUID goalId,
      @RequestBody LongTermGoal goal) {
    return longTermGoalsService.updateLongTermGoal(username, goalId, goal)
        ? ResponseEntity.ok("Long-term goal updated!")
        : ResponseEntity.status(404).body("Goal not found.");
  }

  @GetMapping("/{username}/long-term")
  public Map<String, Object> getLongTermGoals(@PathVariable String username) {
    // a step still marked weekly after its weekly goal is gone (e.g. reset by an older server) is unlinked
    java.util.Set<Integer> liveWeekly = weeklyGoalsService.goalIds(username);
    if (liveWeekly != null) longTermGoalsService.dropWeeklyLinksExcept(username, liveWeekly);
    return longTermGoalsService.getLongTermGoals(username);
  }

  @PutMapping("/{username}/long-term/{goalId}/steps/{stepId}")
  public ResponseEntity<String> updateStepCompletion(
      @PathVariable String username,
      @PathVariable UUID goalId,
      @PathVariable UUID stepId,
      @RequestBody Map<String, Boolean> request) {

    boolean isCompleted = request.get("isCompleted");
    boolean share = shares(request);
    boolean success = longTermGoalsService.updateStepCompletionInS3(username, goalId, stepId, isCompleted, share);

    if (success) {
      // ...and the other way round
      LongTermStep step = longTermGoalsService.findStep(username, goalId, stepId);
      if (step != null && step.getWeeklyGoalId() != null) {
        TaskItem weekly = weeklyGoalsService.findGoal(username, step.getWeeklyGoalId());
        if (weekly != null && weekly.isCompleted() != isCompleted) {
          weeklyGoalsService.updateGoalCompletionInS3(username, weekly.getId(), isCompleted, share);
        }
      }
      return ResponseEntity.ok("Step completion updated successfully!");
    } else {
      return ResponseEntity.status(500).body("Failed to update step.");
    }
  }

  @DeleteMapping("/{username}/long-term/reset")
  public ResponseEntity<String> resetLongTermGoals(@PathVariable String username) throws IOException {
    boolean success = longTermGoalsService.resetLongTermGoalsInS3(username);
    if (success) {
      return ResponseEntity.ok("All long-term goals have been reset!");
    } else {
      return ResponseEntity.status(500).body("Failed to reset long-term goals.");
    }
  }

  // delete one goal, active or archived
  @DeleteMapping("/{username}/long-term/{goalId}")
  public ResponseEntity<String> deleteLongTermGoal(@PathVariable String username, @PathVariable UUID goalId) {
    return longTermGoalsService.deleteLongTermGoal(username, goalId)
        ? ResponseEntity.ok("Long-term goal deleted.")
        : ResponseEntity.status(404).body("Goal not found.");
  }

  @PutMapping("/{username}/long-term/{goalId}/archive")
  public ResponseEntity<String> archiveLongTermGoal(
      @PathVariable String username,
      @PathVariable UUID goalId) {

    boolean success = longTermGoalsService.archiveLongTermGoalInS3(username, goalId);
    if (success) {
      return ResponseEntity.ok("Goal archived successfully!");
    } else {
      return ResponseEntity.status(500).body("Failed to archive goal.");
    }
  }

  @PutMapping("/{username}/long-term/{goalId}/unarchive")
  public ResponseEntity<String> unarchiveLongTermGoal(
      @PathVariable String username,
      @PathVariable UUID goalId) {

    boolean success = longTermGoalsService.unarchiveLongTermGoalInS3(username, goalId);
    if (success) {
      return ResponseEntity.ok("Goal unarchived successfully!");
    } else {
      return ResponseEntity.status(500).body("Failed to unarchive goal.");
    }
  }

  // Friends Feed

  @PostMapping("/friends-feed/{username}/post")
  public ResponseEntity<String> postGoalToFriendsFeed(@PathVariable String username, @RequestBody FriendPost post) {
    if (post.getGoal() == null && post.getWeeklyGoal() == null) {
      return ResponseEntity.badRequest().body("A post needs a goal.");
    }
    boolean success = friendsFeedService.addPostToFeed(post);
    return success ? ResponseEntity.ok("Post shared successfully!")
        : ResponseEntity.status(500).body("Failed to share post.");
  }

  @GetMapping("/friends-feed/{username}")
  public ResponseEntity<List<FriendPost>> getFriendsFeed(@PathVariable String username) {
    List<FriendPost> feed = friendsFeedService.getFriendsFeed(username);
    return ResponseEntity.ok(names != null ? names.showPosts(feed) : feed);
  }

  @DeleteMapping("/friends-feed/{username}/post/{postId}")
  public ResponseEntity<String> deleteFriendPost(
      @PathVariable String username,
      @PathVariable UUID postId) {
    boolean success = friendsFeedService.deletePostById(username, postId);
    if (success) {
      return ResponseEntity.ok("Post deleted.");
    } else {
      return ResponseEntity.status(500).body("Failed to delete post.");
    }
  }

  @PutMapping("/friends-feed/{username}/post/{postId}/like")
  public ResponseEntity<String> toggleLikePost(
      @PathVariable String username,
      @PathVariable UUID postId) {
    boolean success = friendsFeedService.toggleLike(username, postId);
    return success ? ResponseEntity.ok("Toggled like.") : ResponseEntity.status(500).body("Error.");
  }

  // older app versions: a top-level comment
  @PostMapping("/friends-feed/{username}/post/{postId}/comment")
  public ResponseEntity<String> addCommentToPost(
      @PathVariable String username,
      @PathVariable UUID postId,
      @RequestBody Map<String, String> body) {
    FriendsFeedService.Commented done = friendsFeedService.comment(username, postId, body.get("comment"), null);
    notifyComment(done, username);
    return ResponseEntity.ok("Comment added.");
  }

  // a comment, or a reply to one ("replyTo": the comment answered); returns the post
  @PostMapping("/friends-feed/{username}/post/{postId}/comments")
  public FriendPost commentOnPost(@PathVariable String username, @PathVariable UUID postId,
                                  @RequestBody Map<String, String> body) {
    FriendsFeedService.Commented done = friendsFeedService.comment(username, postId, body.get("text"), body.get("replyTo"));
    notifyComment(done, username);
    return shown(done.post());
  }

  // mine, or any on my own post (with its replies)
  @DeleteMapping("/friends-feed/{username}/post/{postId}/comments/{commentId}")
  public FriendPost deleteComment(@PathVariable String username, @PathVariable UUID postId, @PathVariable String commentId) {
    return shown(friendsFeedService.deleteComment(username, postId, commentId));
  }

  @PostMapping("/friends-feed/{username}/post/{postId}/comments/{commentId}/reactions")
  public FriendPost reactToComment(@PathVariable String username, @PathVariable UUID postId,
                                   @PathVariable String commentId, @RequestBody Map<String, String> body) {
    String emoji = body.get("emoji");
    FriendsFeedService.Commented done = friendsFeedService.reactToComment(username, postId, commentId, emoji, true);
    String writer = done.comment().getCreator();
    if (!writer.equalsIgnoreCase(username)) sendFeedPush(writer, "New reaction", nameOf(username) + " reacted " + emoji + " to your comment.");
    return shown(done.post());
  }

  @DeleteMapping("/friends-feed/{username}/post/{postId}/comments/{commentId}/reactions")
  public FriendPost unreactToComment(@PathVariable String username, @PathVariable UUID postId,
                                     @PathVariable String commentId, @RequestParam String emoji) {
    return shown(friendsFeedService.reactToComment(username, postId, commentId, emoji, false).post());
  }

  /** the person answered hears about a reply; the post's author about any comment (once each, never yourself) */
  private void notifyComment(FriendsFeedService.Commented done, String me) {
    String author = done.post().getUsername();
    String answered = done.comment().getReplyTo();
    String preview = com.plotline.backend.social.CommentThread.preview(done.comment().getText());
    if (answered != null && !answered.equalsIgnoreCase(me)) {
      sendFeedPush(answered, "New reply", nameOf(me) + " replied to you: " + preview);
    }
    if (!author.equalsIgnoreCase(me) && (answered == null || !answered.equalsIgnoreCase(author))) {
      sendFeedPush(author, "New comment", nameOf(me) + " commented on your goal: " + preview);
    }
  }

  // names as people typed them ("ArtyNeon"), for what the app shows
  @org.springframework.beans.factory.annotation.Autowired(required = false)
  private com.plotline.backend.social.DisplayNames names;

  private FriendPost shown(FriendPost post) { return names != null ? names.show(post) : post; }
  private String nameOf(String username) { return names != null ? names.of(username) : username; }

  // phone notifications (optional: tests that build this controller by hand have none); opens the Feed tab
  @org.springframework.beans.factory.annotation.Autowired(required = false)
  private com.plotline.backend.push.PushService push;

  private void sendFeedPush(String username, String title, String body) {
    if (push != null) push.send(username, new com.plotline.backend.push.PushService.Message(title, body, "friends", "feed"));
  }

  /* Financial Goal */

  @GetMapping("/{username}/financial-data")
  public ResponseEntity<Map<String, Double>> getFinancialData(@PathVariable String username) {
    try {
      Map<String, Double> summary = weeklyGoalsService.getFinancialSummary(username);
      return ResponseEntity.ok(summary);
    } catch (Exception e) {
      return ResponseEntity.status(500).body(Map.of("error", -1.0));
    }
  }


  /** the long-term step a weekly goal was made from */
  private record LinkedStep(UUID goalId, UUID stepId) {
    static LinkedStep of(TaskItem task) {
      if (task == null || task.getLongTermGoalId() == null || task.getLongTermStepId() == null) return null;
      try {
        return new LinkedStep(UUID.fromString(task.getLongTermGoalId()), UUID.fromString(task.getLongTermStepId()));
      } catch (IllegalArgumentException e) {
        return null;
      }
    }
  }
}