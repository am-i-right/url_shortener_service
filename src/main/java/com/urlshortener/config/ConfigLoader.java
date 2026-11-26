package com.urlshortener.config;

import com.urlshortener.model.ShortLink;
import java.io.IOException;
import java.io.Reader;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.util.Properties;

public final class ConfigLoader {
    private ConfigLoader() {
    }

    public static AppConfig load(Path path) {
        Path file = path.toAbsolutePath().normalize();
        Properties properties = new Properties();
        try (Reader reader = Files.newBufferedReader(file)) {
            properties.load(reader);
        } catch (IOException | IllegalArgumentException e) {
            throw new IllegalArgumentException("Не удалось прочитать файл настроек «" + file + "».", e);
        }

        InetAddress host = loopbackAddress(properties);
        int port = integer(properties, "server.port", 1, 65_535);
        Duration ttl = positiveDuration(properties, "links.ttl");
        int defaultLimit = integer(properties, "links.default-click-limit", 1, Integer.MAX_VALUE);
        int maxLimit = integer(properties, "links.max-click-limit", defaultLimit, Integer.MAX_VALUE);
        int codeLength = integer(properties, "links.code-length", ShortLink.MIN_CODE_LENGTH, ShortLink.MAX_CODE_LENGTH);
        Duration interval = positiveDuration(properties, "cleanup.interval");

        try {
            Instant.now().plus(ttl);
        } catch (DateTimeException | ArithmeticException e) {
            throw invalid("links.ttl", "слишком большой срок действия");
        }
        try {
            interval.toNanos();
        } catch (ArithmeticException e) {
            throw invalid("cleanup.interval", "слишком большой интервал");
        }

        String key = "storage.sqlite-path";
        Path databasePath;
        try {
            databasePath = file.getParent().resolve(Path.of(required(properties, key))).normalize();
        } catch (InvalidPathException e) {
            throw invalid(key, "ожидается путь к файлу SQLite");
        }

        return new AppConfig(host, port, ttl, defaultLimit, maxLimit, codeLength, interval, databasePath);
    }

    private static InetAddress loopbackAddress(Properties properties) {
        String key = "server.host";
        String value = required(properties, key);
        if (value.equalsIgnoreCase("localhost")) {
            return InetAddress.getLoopbackAddress();
        }
        boolean ipv4 = value.matches("[0-9]+(\\.[0-9]+){3}");
        boolean ipv6 = value.contains(":") && value.matches("[0-9a-fA-F:.]+");
        if (ipv4 || ipv6) {
            try {
                InetAddress address = InetAddress.getByName(value);
                if (address.isLoopbackAddress()) {
                    return address;
                }
            } catch (UnknownHostException e) {
                throw invalid(key, "ожидается корректный loopback-адрес");
            }
        }
        throw invalid(key, "укажите localhost или loopback-адрес IPv4 или IPv6");
    }

    private static Duration positiveDuration(Properties properties, String key) {
        String value = required(properties, key);
        Duration duration;
        try {
            duration = Duration.parse(value);
        } catch (DateTimeException | ArithmeticException e) {
            throw invalid(key, "ожидается длительность ISO 8601, например PT30S");
        }
        if (duration.isZero() || duration.isNegative()) {
            throw invalid(key, "длительность должна быть больше нуля");
        }
        return duration;
    }

    private static int integer(Properties properties, String key, int min, int max) {
        String value = required(properties, key);
        int number;
        try {
            number = Integer.parseInt(value);
        } catch (NumberFormatException e) {
            throw invalid(key, "ожидается целое число");
        }
        if (number < min || number > max) {
            throw invalid(key, "допустимые значения от " + min + " до " + max);
        }
        return number;
    }

    private static String required(Properties properties, String key) {
        String value = properties.getProperty(key);
        if (value == null || value.isBlank()) {
            throw invalid(key, "требуется значение");
        }
        return value.strip();
    }

    private static IllegalArgumentException invalid(String key, String problem) {
        return new IllegalArgumentException("Настройка «" + key + "»: " + problem + ".");
    }
}
