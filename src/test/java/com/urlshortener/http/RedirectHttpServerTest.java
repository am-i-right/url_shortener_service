package com.urlshortener.http;

import static com.urlshortener.TestApplication.START;
import static com.urlshortener.TestApplication.TARGET;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.urlshortener.MutableClock;
import com.urlshortener.TestApplication;
import com.urlshortener.model.Notification;
import com.urlshortener.model.ShortLink;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RedirectHttpServerTest {
    @TempDir
    Path temp;

    private final MutableClock clock = new MutableClock(START);
    private TestApplication app;
    private RedirectHttpServer server;
    private HttpClient client;

    @BeforeEach
    void startServer() throws IOException {
        app = TestApplication.open(temp.resolve("redirects.db"), clock);
        app.signInNew("alice");
        server = new RedirectHttpServer(new InetSocketAddress(app.config().host(), 0), app.links());
        server.start();
        client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(Duration.ofSeconds(5)).build();
    }

    @AfterEach
    void stopServer() {
        if (client != null) {
            client.close();
        }
        if (server != null) {
            server.close();
        }
    }

    @Test
    void realRedirectReturns302LocationAndNoStoreWithoutLogin() throws Exception {
        ShortLink link = app.links().shorten(TARGET, 4);
        app.auth().logout();

        HttpResponse<String> response = send("GET", url(link));

        assertEquals(302, response.statusCode());
        assertEquals(TARGET, response.headers().firstValue("Location").orElseThrow());
        assertTrue(response.headers().firstValue("Cache-Control").orElseThrow().contains("no-store"));
        assertEquals(1, count(link));
    }

    @Test
    void lastAllowedGetPassesAndTheNextOnesAreBlockedWithoutDuplicateEvents() throws Exception {
        ShortLink link = app.links().shorten(TARGET, 3);
        for (int expectedCount = 1; expectedCount <= 3; expectedCount++) {
            assertEquals(302, send("GET", url(link)).statusCode());
            assertEquals(expectedCount, count(link));
        }

        HttpResponse<String> blocked = send("GET", url(link));
        assertEquals(410, blocked.statusCode());
        assertTrue(blocked.headers().firstValue("Location").isEmpty());
        assertEquals(410, send("GET", url(link)).statusCode());
        assertEquals(3, count(link));
        List<Notification> items = app.notifications().list(true);
        assertEquals(1, items.size());
        assertEquals(Notification.Type.CLICK_LIMIT_REACHED, items.getFirst().type());
        assertEquals(3, items.getFirst().limitAtEvent());
    }

    @Test
    void unsupportedMethodsAndOtherRoutesNeverConsumeClicks() throws Exception {
        ShortLink link = app.links().shorten(TARGET, 1);
        for (String method : List.of("HEAD", "POST", "OPTIONS")) {
            HttpResponse<String> response = send(method, url(link));
            assertEquals(405, response.statusCode());
            assertEquals("GET", response.headers().firstValue("Allow").orElseThrow());
            assertTrue(response.headers().firstValue("Location").isEmpty());
        }

        assertEquals(404, send("GET", server.urls().forCode("NoRecord")).statusCode());
        assertEquals(404, send("GET", server.urls().base().resolve("/favicon.ico")).statusCode());
        assertEquals(404, send("GET", URI.create(url(link) + "/other")).statusCode());
        assertEquals(0, count(link));
        assertTrue(app.notifications().list(false).isEmpty());
    }

    @Test
    void expiryIsEnforcedByHttpBeforePhysicalCleanupAndAfterIt() throws Exception {
        ShortLink link = app.links().shorten(TARGET, 3);
        clock.set(link.expiresAt().minusNanos(1));
        assertEquals(302, send("GET", url(link)).statusCode());

        clock.set(link.expiresAt());
        assertEquals(410, send("GET", url(link)).statusCode());
        assertEquals(1, count(link));
        assertEquals(1, app.linkRepository().deleteExpired());
        assertEquals(410, send("GET", url(link)).statusCode());
    }

    @Test
    void raisingLimitRestoresGetAndChangingUrlUpdatesLocation() throws Exception {
        ShortLink link = app.links().shorten(TARGET, 1);
        assertEquals(302, send("GET", url(link)).statusCode());
        assertEquals(410, send("GET", url(link)).statusCode());

        String replacement = "https://example.net/новый?key=%2B#section";
        app.links().setUrl(link.shortCode(), replacement);
        app.links().setLimit(link.shortCode(), 2);
        HttpResponse<String> response = send("GET", url(link));
        assertEquals(302, response.statusCode());
        assertEquals(URI.create(replacement).toASCIIString(), response.headers().firstValue("Location").orElseThrow());
        assertEquals(2, count(link));
        assertEquals(410, send("GET", url(link)).statusCode());

        app.links().delete(link.shortCode());
        assertEquals(410, send("GET", url(link)).statusCode());
    }

    @Test
    void fiftyParallelRequestsConsumeExactlyTenClicks() throws Exception {
        ShortLink link = app.links().shorten(TARGET, 10);
        HttpRequest request = request("GET", url(link));
        List<CompletableFuture<HttpResponse<String>>> requests = IntStream.range(0, 50)
                .mapToObj(i -> client.sendAsync(request, HttpResponse.BodyHandlers.ofString()))
                .toList();

        CompletableFuture.allOf(requests.toArray(CompletableFuture<?>[]::new)).get(20, TimeUnit.SECONDS);
        List<Integer> statuses = requests.stream().map(CompletableFuture::join).map(HttpResponse::statusCode).toList();

        assertEquals(10, statuses.stream().filter(status -> status == 302).count());
        assertEquals(40, statuses.stream().filter(status -> status == 410).count());
        assertEquals(10, count(link));
        assertEquals(1, app.notifications().list(false).size());
    }

    @Test
    void failureToStoreNotificationRollsBackClickAndReturns500() throws Exception {
        ShortLink link = app.links().shorten(TARGET, 1);
        executeSql("""
                CREATE TRIGGER reject_event BEFORE INSERT ON notifications
                BEGIN SELECT RAISE(ABORT, 'simulated storage error'); END
                """);

        HttpResponse<String> failed = send("GET", url(link));

        assertEquals(500, failed.statusCode());
        assertTrue(failed.headers().firstValue("Location").isEmpty());
        assertFalse(failed.body().contains("SQLite"));
        assertFalse(failed.body().contains("simulated storage error"));
        assertEquals(0, count(link));
        assertTrue(app.notifications().list(false).isEmpty());

        executeSql("DROP TRIGGER reject_event");
        assertEquals(302, send("GET", url(link)).statusCode());
        assertEquals(1, count(link));
        assertEquals(1, app.notifications().list(false).size());
    }

    private HttpResponse<String> send(String method, URI url) throws IOException, InterruptedException {
        return client.send(request(method, url), HttpResponse.BodyHandlers.ofString());
    }

    private static HttpRequest request(String method, URI url) {
        return HttpRequest.newBuilder(url).timeout(Duration.ofSeconds(12))
                .method(method, HttpRequest.BodyPublishers.noBody()).build();
    }

    private URI url(ShortLink link) {
        return server.urls().forCode(link.shortCode());
    }

    private int count(ShortLink link) {
        return app.linkRepository().findOwned(link.ownerId(), link.shortCode()).orElseThrow().clickCount();
    }

    private void executeSql(String sql) throws SQLException {
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + app.config().databasePath());
             Statement statement = connection.createStatement()) {
            statement.executeUpdate(sql);
        }
    }
}
