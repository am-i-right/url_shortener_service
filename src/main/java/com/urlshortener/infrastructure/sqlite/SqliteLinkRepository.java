package com.urlshortener.infrastructure.sqlite;

import com.urlshortener.model.OriginalUrl;
import com.urlshortener.model.Redirect;
import com.urlshortener.model.ShortLink;
import com.urlshortener.repository.LinkRepository;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public final class SqliteLinkRepository implements LinkRepository {
    private static final String NOT_EXPIRED = "(expires_at_seconds, expires_at_nanos) > (?, ?)";
    private static final String EXPIRED = "(expires_at_seconds, expires_at_nanos) <= (?, ?)";

    private final Database database;
    private final Clock clock;

    public SqliteLinkRepository(Database database, Clock clock) {
        this.database = database;
        this.clock = clock;
    }

    @Override
    public boolean insert(ShortLink link) {
        return database.write(connection -> {
            try (PreparedStatement reserve = connection.prepareStatement("""
                    INSERT INTO issued_codes (short_code) VALUES (?)
                    ON CONFLICT (short_code) DO NOTHING
                    """)) {
                reserve.setString(1, link.shortCode());
                if (reserve.executeUpdate() == 0) {
                    return false;
                }
            }
            try (PreparedStatement insert = connection.prepareStatement("""
                    INSERT INTO short_links (short_code, owner_id, original_url, click_limit, click_count,
                        created_at_seconds, created_at_nanos, expires_at_seconds, expires_at_nanos)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """)) {
                insert.setString(1, link.shortCode());
                insert.setString(2, link.ownerId().toString());
                insert.setString(3, link.originalUrl().uri().toString());
                insert.setInt(4, link.clickLimit());
                insert.setInt(5, link.clickCount());
                bindInstant(insert, 6, link.createdAt());
                bindInstant(insert, 8, link.expiresAt());
                insert.executeUpdate();
            }
            return true;
        });
    }

    @Override
    public List<ShortLink> findCurrentByOwner(UUID ownerId) {
        return database.read(connection -> {
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT * FROM short_links WHERE owner_id = ? AND " + NOT_EXPIRED + " ORDER BY rowid")) {
                statement.setString(1, ownerId.toString());
                bindInstant(statement, 2, clock.instant());
                try (ResultSet rows = statement.executeQuery()) {
                    List<ShortLink> links = new ArrayList<>();
                    while (rows.next()) {
                        links.add(readLink(rows));
                    }
                    return List.copyOf(links);
                }
            }
        });
    }

    @Override
    public Optional<ShortLink> findOwned(UUID ownerId, String code) {
        return database.read(connection -> findOwned(connection, ownerId, code));
    }

    private static Optional<ShortLink> findOwned(Connection connection, UUID ownerId, String code)
            throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT * FROM short_links WHERE short_code = ? AND owner_id = ?")) {
            statement.setString(1, code);
            statement.setString(2, ownerId.toString());
            try (ResultSet row = statement.executeQuery()) {
                return row.next() ? Optional.of(readLink(row)) : Optional.empty();
            }
        }
    }

    @Override
    public LimitUpdate updateLimit(UUID ownerId, String code, int newLimit) {
        return database.write(connection -> {
            Instant now = clock.instant();
            ShortLink current = findOwned(connection, ownerId, code).orElse(null);
            if (current == null || current.statusAt(now) == ShortLink.Status.EXPIRED) {
                return LimitUpdate.UNAVAILABLE;
            }
            if (newLimit < current.clickCount()) {
                return LimitUpdate.BELOW_CLICK_COUNT;
            }
            try (PreparedStatement statement = connection.prepareStatement(
                    "UPDATE short_links SET click_limit = ? WHERE short_code = ? AND owner_id = ?")) {
                statement.setInt(1, newLimit);
                statement.setString(2, code);
                statement.setString(3, ownerId.toString());
                statement.executeUpdate();
            }
            if (current.clickCount() < current.clickLimit() && current.clickCount() == newLimit) {
                recordLimitReached(connection, ownerId, code, newLimit, now);
            }
            return LimitUpdate.UPDATED;
        });
    }

    @Override
    public boolean updateUrl(UUID ownerId, String code, OriginalUrl newUrl) {
        return database.write(connection -> {
            try (PreparedStatement statement = connection.prepareStatement(
                    "UPDATE short_links SET original_url = ? WHERE short_code = ? AND owner_id = ? AND "
                            + NOT_EXPIRED)) {
                statement.setString(1, newUrl.uri().toString());
                statement.setString(2, code);
                statement.setString(3, ownerId.toString());
                bindInstant(statement, 4, clock.instant());
                return statement.executeUpdate() == 1;
            }
        });
    }

    @Override
    public boolean deleteOwned(UUID ownerId, String code) {
        return database.write(connection -> {
            try (PreparedStatement statement = connection.prepareStatement(
                    "DELETE FROM short_links WHERE short_code = ? AND owner_id = ? AND " + NOT_EXPIRED)) {
                statement.setString(1, code);
                statement.setString(2, ownerId.toString());
                bindInstant(statement, 3, clock.instant());
                return statement.executeUpdate() == 1;
            }
        });
    }

    @Override
    public Redirect consumeClick(String code) {
        return database.write(connection -> {
            Instant now = clock.instant();
            Optional<ShortLink> result = incrementClick(connection, code, now);
            if (result.isEmpty()) {
                return wasIssued(connection, code) ? Redirect.Unavailable.GONE : Redirect.Unavailable.UNKNOWN;
            }
            ShortLink link = result.orElseThrow();
            if (link.clickCount() == link.clickLimit()) {
                recordLimitReached(connection, link.ownerId(), code, link.clickLimit(), now);
            }
            return new Redirect.Found(link.originalUrl());
        });
    }

    private static Optional<ShortLink> incrementClick(Connection connection, String code, Instant now)
            throws SQLException {
        String sql = "UPDATE short_links SET click_count = click_count + 1 "
                + "WHERE short_code = ? AND click_count < click_limit AND " + NOT_EXPIRED + " RETURNING *";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, code);
            bindInstant(statement, 2, now);
            try (ResultSet row = statement.executeQuery()) {
                return row.next() ? Optional.of(readLink(row)) : Optional.empty();
            }
        }
    }

    private static boolean wasIssued(Connection connection, String code) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT 1 FROM issued_codes WHERE short_code = ?")) {
            statement.setString(1, code);
            try (ResultSet row = statement.executeQuery()) {
                return row.next();
            }
        }
    }

    private static void recordLimitReached(Connection connection, UUID ownerId, String code, int limit, Instant now)
            throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("""
                INSERT INTO notifications (user_id, short_code, type, limit_at_event, created_at)
                VALUES (?, ?, 'CLICK_LIMIT_REACHED', ?, ?)
                """)) {
            statement.setString(1, ownerId.toString());
            statement.setString(2, code);
            statement.setInt(3, limit);
            statement.setString(4, now.toString());
            statement.executeUpdate();
        }
    }

    @Override
    public int deleteExpired() {
        return database.write(connection -> {
            Instant now = clock.instant();
            try (PreparedStatement notify = connection.prepareStatement("""
                    INSERT INTO notifications (user_id, short_code, type, created_at)
                    SELECT owner_id, short_code, 'LINK_EXPIRED', ? FROM short_links WHERE
                    """ + EXPIRED)) {
                notify.setString(1, now.toString());
                bindInstant(notify, 2, now);
                notify.executeUpdate();
            }
            try (PreparedStatement delete = connection.prepareStatement("DELETE FROM short_links WHERE " + EXPIRED)) {
                bindInstant(delete, 1, now);
                return delete.executeUpdate();
            }
        });
    }

    private static ShortLink readLink(ResultSet row) throws SQLException {
        return new ShortLink(row.getString("short_code"), UUID.fromString(row.getString("owner_id")),
                OriginalUrl.parse(row.getString("original_url")), row.getInt("click_limit"), row.getInt("click_count"),
                readInstant(row, "created_at"), readInstant(row, "expires_at"));
    }

    private static void bindInstant(PreparedStatement statement, int start, Instant value) throws SQLException {
        statement.setLong(start, value.getEpochSecond());
        statement.setInt(start + 1, value.getNano());
    }

    private static Instant readInstant(ResultSet row, String column) throws SQLException {
        return Instant.ofEpochSecond(row.getLong(column + "_seconds"), row.getInt(column + "_nanos"));
    }
}
