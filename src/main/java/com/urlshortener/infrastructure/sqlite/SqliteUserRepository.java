package com.urlshortener.infrastructure.sqlite;

import com.urlshortener.model.User;
import com.urlshortener.repository.UserRepository;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public final class SqliteUserRepository implements UserRepository {
    private final Database database;

    public SqliteUserRepository(Database database) {
        this.database = database;
    }

    @Override
    public boolean insert(User user) {
        return database.write(connection -> {
            try (PreparedStatement statement = connection.prepareStatement("""
                    INSERT INTO users (id, login, password_hash, password_salt, hash_iterations, created_at)
                    VALUES (?, ?, ?, ?, ?, ?)
                    ON CONFLICT (login) DO NOTHING
                    """)) {
                statement.setString(1, user.id().toString());
                statement.setString(2, user.login());
                statement.setBytes(3, user.passwordHash());
                statement.setBytes(4, user.passwordSalt());
                statement.setInt(5, user.hashIterations());
                statement.setString(6, user.createdAt().toString());
                return statement.executeUpdate() == 1;
            }
        });
    }

    @Override
    public Optional<User> findByLogin(String login) {
        return database.read(connection -> {
            try (PreparedStatement statement = connection.prepareStatement("""
                    SELECT id, login, password_hash, password_salt, hash_iterations, created_at
                    FROM users WHERE login = ?
                    """)) {
                statement.setString(1, login);
                try (ResultSet row = statement.executeQuery()) {
                    if (!row.next()) {
                        return Optional.empty();
                    }
                    return Optional.of(new User(UUID.fromString(row.getString("id")), row.getString("login"),
                            row.getBytes("password_hash"), row.getBytes("password_salt"), row.getInt("hash_iterations"),
                            Instant.parse(row.getString("created_at"))));
                }
            }
        });
    }
}
