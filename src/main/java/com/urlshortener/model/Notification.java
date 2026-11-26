package com.urlshortener.model;

import java.time.Instant;
import java.util.UUID;

public record Notification(long id, UUID userId, String shortCode, Type type, Integer limitAtEvent,
                           Instant createdAt, Instant readAt) {
    public enum Type {
        LINK_EXPIRED,
        CLICK_LIMIT_REACHED
    }
}
