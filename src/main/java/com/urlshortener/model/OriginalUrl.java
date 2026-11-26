package com.urlshortener.model;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Objects;

public record OriginalUrl(URI uri) {
    private static final int MAX_LENGTH = 2048;
    private static final String INVALID = "Укажите абсолютный URL с http или https и действительным именем хоста.";

    public OriginalUrl {
        Objects.requireNonNull(uri);
        checkText(uri.toString());
        String scheme = uri.getScheme();
        if (!("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme)) || uri.getHost() == null) {
            throw new IllegalArgumentException(INVALID);
        }
        if (uri.getRawUserInfo() != null) {
            throw new IllegalArgumentException("URL не должен содержать логин или пароль.");
        }
        if (uri.getPort() == 0 || uri.getPort() > 65_535) {
            throw new IllegalArgumentException("Порт исходного URL должен быть числом от 1 до 65535.");
        }
    }

    public static OriginalUrl parse(String text) {
        if (text == null) {
            throw new IllegalArgumentException("Укажите исходный URL.");
        }
        try {
            return new OriginalUrl(new URI(text));
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException(INVALID);
        }
    }

    private static void checkText(String text) {
        if (text.isBlank()) {
            throw new IllegalArgumentException("Укажите исходный URL.");
        }
        if (text.length() > MAX_LENGTH) {
            throw new IllegalArgumentException("Длина URL не должна превышать " + MAX_LENGTH + " символов.");
        }
        if (text.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("URL содержит управляющие символы.");
        }
    }
}
