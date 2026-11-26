package com.urlshortener.infrastructure.sqlite;

import com.urlshortener.model.Notification;
import com.urlshortener.repository.NotificationRepository;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public final class SqliteNotificationRepository implements NotificationRepository {
    private final Database database;

    public SqliteNotificationRepository(Database database) {
        this.database = database;
    }

    @Override
    public List<Notification> findByOwner(UUID ownerId, boolean unreadOnly) {
        return database.read(connection -> {
            String sql = "SELECT * FROM notifications WHERE user_id = ?"
                    + (unreadOnly ? " AND read_at IS NULL" : "") + " ORDER BY id";
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setString(1, ownerId.toString());
                try (ResultSet rows = statement.executeQuery()) {
                    List<Notification> notifications = new ArrayList<>();
                    while (rows.next()) {
                        int limit = rows.getInt("limit_at_event");
                        Integer limitAtEvent = rows.wasNull() ? null : limit;
                        String readAt = rows.getString("read_at");
                        UUID userId = UUID.fromString(rows.getString("user_id"));
                        notifications.add(new Notification(rows.getLong("id"), userId,
                                rows.getString("short_code"), Notification.Type.valueOf(rows.getString("type")),
                                limitAtEvent, Instant.parse(rows.getString("created_at")),
                                readAt == null ? null : Instant.parse(readAt)));
                    }
                    return List.copyOf(notifications);
                }
            }
        });
    }

    @Override
    public void markRead(UUID ownerId, List<Long> ids, Instant readAt) {
        if (ids.isEmpty()) {
            return;
        }
        database.write(connection -> {
            try (PreparedStatement statement = connection.prepareStatement("""
                    UPDATE notifications SET read_at = ? WHERE user_id = ? AND id = ? AND read_at IS NULL
                    """)) {
                statement.setString(1, readAt.toString());
                statement.setString(2, ownerId.toString());
                for (long id : ids) {
                    statement.setLong(3, id);
                    statement.addBatch();
                }
                statement.executeBatch();
            }
            return null;
        });
    }
}
