package com.urlshortener.config;

import static com.urlshortener.TestApplication.PASSWORD;
import static com.urlshortener.TestApplication.START;
import static com.urlshortener.TestApplication.TARGET;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.urlshortener.TestApplication;
import com.urlshortener.infrastructure.sqlite.Database;
import com.urlshortener.model.ShortLink;
import com.urlshortener.repository.StorageException;
import com.urlshortener.service.UserException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ConfigLoaderTest {
    private static final String VALID = """
            server.host=127.0.0.1
            server.port=18080
            links.ttl=PT1H
            links.default-click-limit=3
            links.max-click-limit=12
            links.code-length=12
            cleanup.interval=PT0.25S
            storage.sqlite-path=data #1/short links.db
            """;

    @TempDir
    Path temp;

    @Test
    void readsAllValuesAndResolvesStorageRelativeToConfigurationFile() throws IOException {
        Path file = configFile(VALID);
        AppConfig config = ConfigLoader.load(file);

        assertEquals("127.0.0.1", config.host().getHostAddress());
        assertEquals(18080, config.port());
        assertEquals(Duration.ofHours(1), config.linkTtl());
        assertEquals(3, config.defaultClickLimit());
        assertEquals(12, config.maxClickLimit());
        assertEquals(12, config.codeLength());
        assertEquals(Duration.ofMillis(250), config.cleanupInterval());
        assertEquals(file.getParent().resolve("data #1/short links.db"), config.databasePath());
        new Database(config.databasePath());
        assertTrue(Files.isRegularFile(config.databasePath()));
    }

    @ParameterizedTest
    @CsvSource({
        "server.host,0.0.0.0",
        "server.port,0",
        "server.port,65536",
        "links.ttl,PT0S",
        "links.ttl,-PT1S",
        "links.ttl,24h",
        "links.default-click-limit,0",
        "links.max-click-limit,2",
        "links.code-length,7",
        "links.code-length,17",
        "cleanup.interval,PT0S",
        "cleanup.interval,PT999999999999999H",
        "storage.sqlite-path,''"
    })
    void identifiesInvalidProperty(String key, String value) throws IOException {
        String modified = VALID.replaceFirst("(?m)^" + key.replace(".", "\\.") + "=.*$", key + "=" + value);
        Path file = configFile(modified);

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class, () -> ConfigLoader.load(file));
        assertTrue(error.getMessage().contains(key));
    }

    @Test
    void missingConfigurationIsReported() {
        Path absent = temp.resolve("missing.properties");
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class, () -> ConfigLoader.load(absent));
        assertTrue(error.getMessage().contains("missing.properties"));
    }

    @Test
    void missingRequiredPropertyIsReported() throws IOException {
        Path file = configFile(VALID.replace("links.ttl=PT1H\n", ""));
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class, () -> ConfigLoader.load(file));
        assertTrue(error.getMessage().contains("links.ttl"));
    }

    @Test
    void sqlitePathPointingToADirectoryIsRejectedAtStartup() throws IOException {
        Path file = configFile(VALID.replace("data #1/short links.db", "directory"));
        AppConfig config = ConfigLoader.load(file);
        Files.createDirectory(config.databasePath());

        StorageException error = assertThrows(StorageException.class, () -> new Database(config.databasePath()));
        assertTrue(error.getMessage().contains("storage.sqlite-path"));
    }

    @Test
    void changedTtlDefaultsAndCodeLengthApplyToNewLinksWhileOldOnesRemain() throws IOException {
        Path file = configFile(VALID);
        Clock clock = Clock.fixed(START, ZoneOffset.UTC);
        TestApplication first = TestApplication.open(ConfigLoader.load(file), clock);
        first.signInNew("alice");
        ShortLink oldLink = first.links().shorten(TARGET, null);

        Files.writeString(file, VALID.replace("PT1H", "PT5M").replace("limit=3", "limit=5")
                .replace("max-click-limit=12", "max-click-limit=6").replace("length=12", "length=8"));
        TestApplication reopened = TestApplication.open(ConfigLoader.load(file), clock);
        reopened.auth().login("alice", PASSWORD.toCharArray());
        ShortLink newLink = reopened.links().shorten(TARGET, null);

        assertEquals(3, oldLink.clickLimit());
        assertEquals(12, oldLink.shortCode().length());
        assertEquals(START.plus(Duration.ofHours(1)), oldLink.expiresAt());
        assertEquals(oldLink, reopened.links().info(oldLink.shortCode()));
        assertEquals(5, newLink.clickLimit());
        assertEquals(8, newLink.shortCode().length());
        assertEquals(START.plus(Duration.ofMinutes(5)), newLink.expiresAt());
        assertThrows(UserException.class, () -> reopened.links().shorten(TARGET, 7));
    }

    private Path configFile(String contents) throws IOException {
        Path directory = Files.createDirectories(temp.resolve("config directory"));
        return Files.writeString(directory.resolve("app.properties"), contents);
    }
}
