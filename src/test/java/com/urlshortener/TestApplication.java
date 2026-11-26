package com.urlshortener;

import com.urlshortener.config.AppConfig;
import com.urlshortener.infrastructure.sqlite.Database;
import com.urlshortener.infrastructure.sqlite.SqliteLinkRepository;
import com.urlshortener.infrastructure.sqlite.SqliteNotificationRepository;
import com.urlshortener.infrastructure.sqlite.SqliteUserRepository;
import com.urlshortener.service.AuthService;
import com.urlshortener.service.LinkService;
import com.urlshortener.service.NotificationService;
import com.urlshortener.service.ShortCodeGenerator;
import java.net.InetAddress;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.function.Supplier;

public record TestApplication(AppConfig config, Clock clock, SqliteUserRepository users,
                              SqliteLinkRepository linkRepository, AuthService auth,
                              LinkService links, NotificationService notifications) {
    public static final Instant START = Instant.parse("2025-02-03T04:05:06.123456789Z");
    public static final String PASSWORD = "fixture-password";
    public static final String TARGET = "https://example.com/a%2Fb?x=a%20b&y=2#fragment";

    public static TestApplication open(Path file, Clock clock) {
        AppConfig config = new AppConfig(InetAddress.getLoopbackAddress(), 8080, Duration.ofHours(24),
                10, 10_000, 8, Duration.ofSeconds(30), file);
        return open(config, clock);
    }

    public static TestApplication open(AppConfig config, Clock clock) {
        Database database = new Database(config.databasePath());
        SqliteUserRepository users = new SqliteUserRepository(database);
        SqliteLinkRepository linkRepository = new SqliteLinkRepository(database, clock);
        AuthService auth = new AuthService(users, clock);
        LinkService links = new LinkService(linkRepository, auth, clock, config,
                new ShortCodeGenerator(config.codeLength()));
        NotificationService notifications = new NotificationService(new SqliteNotificationRepository(database),
                auth, clock);
        return new TestApplication(config, clock, users, linkRepository, auth, links, notifications);
    }

    public LinkService withCodes(Supplier<String> codes) {
        return new LinkService(linkRepository, auth, clock, config, codes);
    }

    public void signInNew(String login) {
        auth.register(login, PASSWORD.toCharArray());
        auth.login(login, PASSWORD.toCharArray());
    }
}
