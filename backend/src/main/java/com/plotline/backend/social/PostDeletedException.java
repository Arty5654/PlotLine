package com.plotline.backend.social;

/** the post (chat message or feed post) is gone: deleted by its author since the app last loaded it */
public class PostDeletedException extends RuntimeException {
    public static final String MESSAGE = "This post has been deleted.";

    public PostDeletedException() { super(MESSAGE); }
}
