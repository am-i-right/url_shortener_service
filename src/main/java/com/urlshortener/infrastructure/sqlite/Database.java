package com.urlshortener.infrastructure.sqlite;

import com.urlshortener.repository.StorageException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import org.sqlite.SQLiteConfig;
import org.sqlite.SQLiteDataSource;

public final class Database {
    private final SQLiteDataSource source;

    public Database(Path path) {
        Path file = path.toAbsolutePath().normalize();
        prepareDirectory(file);

        SQLiteConfig config = new SQLiteConfig();
        config.enforceForeignKeys(true);
        config.setBusyTimeout(5_000);
        config.setTransactionMode(SQLiteConfig.TransactionMode.IMMEDIATE);
        source = new SQLiteDataSource(config);
        source.setUrl("jdbc:sqlite:" + file.toUri().toASCIIString());

        try {
            enableWal();
            initialize();
        } catch (StorageException e) {
            throw new StorageException("Не удалось открыть БД из настройки «storage.sqlite-path»: " + file, e);
        }
    }

    private static void prepareDirectory(Path file) {
        try {
            Path parent = file.getParent();
            if (parent == null) {
                throw new IOException("Укажите файл, а не корневую директорию.");
            }
            Files.createDirectories(parent);
            if (!Files.isWritable(parent)
                    || Files.exists(file) && (!Files.isRegularFile(file) || !Files.isWritable(file))) {
                throw new IOException("Путь к файлу БД должен быть доступен для записи.");
            }
        } catch (IOException | SecurityException e) {
            throw new StorageException("Не удалось подготовить БД из настройки «storage.sqlite-path»: " + file, e);
        }
    }

    private void enableWal() {
        read(connection -> {
            try (Statement statement = connection.createStatement();
                 ResultSet row = statement.executeQuery("PRAGMA journal_mode = WAL")) {
                if (!row.next() || !"wal".equalsIgnoreCase(row.getString(1))) {
                    throw new SQLException("SQLite не смог включить режим WAL.");
                }
                return null;
            }
        });
    }

    private void initialize() {
        write(connection -> {
            try (Statement statement = connection.createStatement()) {
                statement.executeUpdate("""
                        CREATE TABLE IF NOT EXISTS users (
                            id TEXT PRIMARY KEY NOT NULL,
                            login TEXT NOT NULL UNIQUE,
                            password_hash BLOB NOT NULL,
                            password_salt BLOB NOT NULL,
                            hash_iterations INTEGER NOT NULL CHECK (hash_iterations > 0),
                            created_at TEXT NOT NULL
                        )
                        """);
                statement.executeUpdate("""
                        CREATE TABLE IF NOT EXISTS issued_codes (
                            short_code TEXT PRIMARY KEY NOT NULL
                        )
                        """);
                statement.executeUpdate("""
                        CREATE TABLE IF NOT EXISTS short_links (
                            short_code TEXT PRIMARY KEY NOT NULL REFERENCES issued_codes (short_code),
                            owner_id TEXT NOT NULL REFERENCES users (id),
                            original_url TEXT NOT NULL,
                            click_limit INTEGER NOT NULL CHECK (click_limit > 0),
                            click_count INTEGER NOT NULL CHECK (click_count BETWEEN 0 AND click_limit),
                            created_at_seconds INTEGER NOT NULL,
                            created_at_nanos INTEGER NOT NULL CHECK (created_at_nanos BETWEEN 0 AND 999999999),
                            expires_at_seconds INTEGER NOT NULL,
                            expires_at_nanos INTEGER NOT NULL CHECK (expires_at_nanos BETWEEN 0 AND 999999999),
                            CHECK ((expires_at_seconds, expires_at_nanos) > (created_at_seconds, created_at_nanos))
                        )
                        """);
                statement.executeUpdate("""
                        CREATE TABLE IF NOT EXISTS notifications (
                            id INTEGER PRIMARY KEY,
                            user_id TEXT NOT NULL REFERENCES users (id),
                            short_code TEXT NOT NULL REFERENCES issued_codes (short_code),
                            type TEXT NOT NULL CHECK (type IN ('CLICK_LIMIT_REACHED', 'LINK_EXPIRED')),
                            limit_at_event INTEGER,
                            created_at TEXT NOT NULL,
                            read_at TEXT,
                            CHECK ((type = 'LINK_EXPIRED' AND limit_at_event IS NULL) OR
                                   (type = 'CLICK_LIMIT_REACHED' AND limit_at_event IS NOT NULL AND limit_at_event > 0))
                        )
                        """);
                statement.executeUpdate("""
                        CREATE INDEX IF NOT EXISTS short_links_owner_idx ON short_links (owner_id)
                        """);
                statement.executeUpdate("""
                        CREATE INDEX IF NOT EXISTS short_links_expiry_idx
                        ON short_links (expires_at_seconds, expires_at_nanos)
                        """);
                statement.executeUpdate("""
                        CREATE INDEX IF NOT EXISTS notifications_owner_idx ON notifications (user_id, id)
                        """);
            }
            return null;
        });
    }

    <T> T read(Work<T> work) {
        try (Connection connection = source.getConnection()) {
            return work.run(connection);
        } catch (SQLException e) {
            throw new StorageException("Не удалось прочитать данные SQLite.", e);
        }
    }

    <T> T write(Work<T> work) {
        try (Connection connection = source.getConnection()) {
            connection.setAutoCommit(false);
            T result = work.run(connection);
            // Commits without starting another IMMEDIATE transaction. Closing rolls back any uncommitted work.
            connection.setAutoCommit(true);
            return result;
        } catch (SQLException e) {
            throw new StorageException("Не удалось сохранить данные SQLite.", e);
        }
    }

    @FunctionalInterface
    interface Work<T> {
        T run(Connection connection) throws SQLException;
    }
}
