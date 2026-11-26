package com.urlshortener.config;

import java.net.InetAddress;
import java.nio.file.Path;
import java.time.Duration;

public record AppConfig(
        InetAddress host,
        int port,
        Duration linkTtl,
        int defaultClickLimit,
        int maxClickLimit,
        int codeLength,
        Duration cleanupInterval,
        Path databasePath
) {
}
