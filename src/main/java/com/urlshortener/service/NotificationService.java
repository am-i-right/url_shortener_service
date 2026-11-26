package com.urlshortener.service;

import com.urlshortener.model.Notification;
import com.urlshortener.repository.NotificationRepository;
import java.time.Clock;
import java.util.List;

public final class NotificationService {
    private final NotificationRepository notifications;
    private final AuthService auth;
    private final Clock clock;

    public NotificationService(NotificationRepository notifications, AuthService auth, Clock clock) {
        this.notifications = notifications;
        this.auth = auth;
        this.clock = clock;
    }

    public List<Notification> list(boolean unreadOnly) {
        return notifications.findByOwner(auth.requireAccount().id(), unreadOnly);
    }

    public void markRead(List<Long> ids) {
        notifications.markRead(auth.requireAccount().id(), ids, clock.instant());
    }
}
