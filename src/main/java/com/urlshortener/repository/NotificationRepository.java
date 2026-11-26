package com.urlshortener.repository;

import com.urlshortener.model.Notification;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface NotificationRepository {
    List<Notification> findByOwner(UUID ownerId, boolean unreadOnly);

    void markRead(UUID ownerId, List<Long> ids, Instant readAt);
}
