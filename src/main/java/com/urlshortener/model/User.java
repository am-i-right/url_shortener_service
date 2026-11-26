package com.urlshortener.model;

import java.time.Instant;
import java.util.UUID;

public record User(UUID id, String login, byte[] passwordHash, byte[] passwordSalt, int hashIterations,
                   Instant createdAt) {
    public User {
        passwordHash = passwordHash.clone();
        passwordSalt = passwordSalt.clone();
    }

    @Override
    public byte[] passwordHash() {
        return passwordHash.clone();
    }

    @Override
    public byte[] passwordSalt() {
        return passwordSalt.clone();
    }
}
