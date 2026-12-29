package me.fauzanium.mixer.chatfilter;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * Bounded queue for pending drop toasts (up to {@value #MAX_QUEUED_TOASTS}).
 */
public final class ToastQueue {
    public static final int MAX_QUEUED_TOASTS = 20;

    private final Deque<Toast> pending = new ArrayDeque<>();

    /**
     * Adds a toast to the queue, discarding the oldest waiting toast if full.
     */
    public void enqueue(String title, String subtitle) {
        if (pending.size() >= MAX_QUEUED_TOASTS) {
            pending.pollFirst();
        }
        pending.addLast(new Toast(title, subtitle, System.currentTimeMillis()));
    }

    public Toast poll() {
        return pending.pollFirst();
    }

    public boolean isEmpty() {
        return pending.isEmpty();
    }

    public void clear() {
        pending.clear();
    }
}
