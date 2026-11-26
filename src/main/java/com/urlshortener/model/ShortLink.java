package com.urlshortener.model;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

public record ShortLink(String shortCode, UUID ownerId, OriginalUrl originalUrl, int clickLimit, int clickCount,
                        Instant createdAt, Instant expiresAt) {
    public static final int MIN_CODE_LENGTH = 8;
    public static final int MAX_CODE_LENGTH = 16;
    private static final Pattern CODE = Pattern.compile("[a-zA-Z0-9]{" + MIN_CODE_LENGTH + "," + MAX_CODE_LENGTH + "}");

    public ShortLink {
        Objects.requireNonNull(ownerId);
        Objects.requireNonNull(originalUrl);
        Objects.requireNonNull(createdAt);
        Objects.requireNonNull(expiresAt);
        if (!isValidCode(shortCode) || clickLimit <= 0 || clickCount < 0 || clickCount > clickLimit
                || !expiresAt.isAfter(createdAt)) {
            throw new IllegalArgumentException("Некорректные параметры короткой ссылки.");
        }
    }

    public static boolean isValidCode(String code) {
        return code != null && CODE.matcher(code).matches();
    }

    public Status statusAt(Instant now) {
        if (!now.isBefore(expiresAt)) {
            return Status.EXPIRED;
        }
        return clickCount == clickLimit ? Status.LIMIT_REACHED : Status.ACTIVE;
    }

    public enum Status {
        ACTIVE,
        LIMIT_REACHED,
        EXPIRED
    }
}
