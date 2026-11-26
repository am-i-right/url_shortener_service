package com.urlshortener.cli;

import static com.urlshortener.TestApplication.PASSWORD;
import static com.urlshortener.TestApplication.START;
import static com.urlshortener.TestApplication.TARGET;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.urlshortener.MutableClock;
import com.urlshortener.TestApplication;
import com.urlshortener.config.AppConfig;
import com.urlshortener.http.ShortUrls;
import com.urlshortener.model.Notification;
import com.urlshortener.model.Redirect;
import com.urlshortener.model.ShortLink;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringReader;
import java.io.StringWriter;
import java.io.Writer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.Charset;
import java.nio.file.Path;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ConsoleAppTest {
    private static final ZoneId DISPLAY_ZONE = ZoneId.of("Europe/Moscow");

    @TempDir
    Path temp;

    private final MutableClock clock = new MutableClock(START);
    private TestApplication app;
    private ShortUrls urls;

    @BeforeEach
    void prepare() {
        app = TestApplication.open(temp.resolve("cli.db"), clock);
        urls = new ShortUrls(new InetSocketAddress(app.config().host(), app.config().port()));
    }

    @Test
    void supportsRegistrationLoginAndLinkCreationWithReader() throws IOException {
        String output = run("""
                register
                alice
                %s
                %s
                login
                alice
                %s
                whoami
                shorten %s 3
                links
                exit
                """.formatted(PASSWORD, PASSWORD, PASSWORD, TARGET), url -> false);

        ShortLink link = app.links().list().getFirst();
        assertEquals(3, link.clickLimit());
        assertTrue(output.contains("Скрытый ввод недоступен"));
        assertTrue(output.contains("Регистрация завершена"));
        assertTrue(output.contains(app.auth().requireAccount().id().toString()));
        assertTrue(output.contains(urls.forCode(link.shortCode()).toString()));
        assertTrue(output.contains("Переходы: 0/3"));
        assertFalse(output.contains(PASSWORD));
    }

    @Test
    void numericMenuRegistersLogsInAndCreatesWithDefaultLimitFromConfig() throws IOException {
        AppConfig config = app.config();
        app = TestApplication.open(new AppConfig(config.host(), config.port(), config.linkTtl(), 7,
                config.maxClickLimit(), config.codeLength(), config.cleanupInterval(), config.databasePath()), clock);

        String output = run("""
                1
                alice
                %s
                %s
                2
                alice
                %s
                1
                %s

                3
                6
                0
                """.formatted(PASSWORD, PASSWORD, PASSWORD, TARGET), url -> false);

        ShortLink link = app.links().list().getFirst();
        assertEquals(7, link.clickLimit());
        assertTrue(output.contains("1. Зарегистрироваться (register)"));
        assertTrue(output.contains("2. Войти (login)"));
        assertTrue(output.contains("1. Создать короткую ссылку (shorten)"));
        assertTrue(output.contains("Лимит переходов [7] (Enter = по умолчанию)"));
        String shortUrlLine = "Короткая ссылка: " + urls.forCode(link.shortCode());
        assertTrue(output.contains(shortUrlLine));
        assertTrue(output.indexOf(shortUrlLine) < output.indexOf("Оригинальный URL: " + TARGET));
        assertTrue(output.contains("Время создания: 03.02.2025 07:05 (UTC+03:00)"));
        assertTrue(output.contains("Действует до: 04.02.2025 07:05 (UTC+03:00)"));
        assertTrue(output.contains("Текстовые команды"));
        assertTrue(output.contains("UUID: " + app.auth().requireAccount().id()));
        assertTrue(output.contains("Работа приложения завершена."));
        assertTrue(Charset.forName("IBM866").newEncoder().canEncode(output));
    }

    @Test
    void numericLinkSelectionSupportsEditingDetailsAndBrowserLaunch() throws IOException {
        app.signInNew("alice");
        ShortLink first = app.links().shorten(TARGET, 2);
        ShortLink selected = app.links().shorten(TARGET, 3);
        URI shortUrl = urls.forCode(selected.shortCode());
        String editedUrl = "https://example.org/edited";
        List<URI> opened = new ArrayList<>();

        String output = run("""
                2
                99
                2
                9
                1
                3
                5
                4
                %s
                2
                0
                0
                4
                %s
                5
                9
                0
                """.formatted(editedUrl, shortUrl), url -> {
            opened.add(url);
            return true;
        });

        ShortLink saved = app.linkRepository().findOwned(selected.ownerId(), selected.shortCode()).orElseThrow();
        assertEquals(5, saved.clickLimit());
        assertEquals(0, saved.clickCount());
        assertEquals(URI.create(editedUrl), saved.originalUrl().uri());
        assertEquals(first, app.linkRepository().findOwned(first.ownerId(), first.shortCode()).orElseThrow());
        assertEquals(List.of(shortUrl, shortUrl), opened);
        assertTrue(output.contains("Выберите номер ссылки от 1 до 2 или 0 для возврата."));
        assertTrue(output.contains("Выберите действие от 0 до 5."));
        assertTrue(output.contains("Оригинальный URL: " + editedUrl));
        assertTrue(output.contains("Переходы: 0/5"));
        assertTrue(output.contains("Уведомлений пока нет."));
        assertTrue(output.contains("Вы вышли из учётной записи."));
        assertTrue(app.auth().currentAccount().isEmpty());
    }

    @Test
    void numericDeleteRemovesOnlySelectedLinkAndRefreshesList() throws IOException {
        app.signInNew("alice");
        ShortLink first = app.links().shorten(TARGET, 2);
        ShortLink selected = app.links().shorten(TARGET, 3);

        String output = run("2\n2\n5\ny\n0\n0\n", url -> false);

        assertEquals(List.of(first), app.links().list());
        assertTrue(output.contains("Удалить ссылку " + selected.shortCode() + "? [Y/N]"));
        assertTrue(output.contains("Ссылка удалена."));
        assertTrue(output.substring(output.indexOf("Ссылка удалена.")).contains("1. " + first.shortCode()));
    }

    @Test
    void linksCommandShowsNumberedSummaryWithoutPromptingForSelection() throws IOException {
        app.signInNew("alice");
        ShortLink first = app.links().shorten(TARGET, 2);
        ShortLink second = app.links().shorten(TARGET, 1);
        app.links().redirect(second.shortCode());

        String output = run("links\nexit\n", url -> false);

        assertTrue(output.contains("1. %s | 0/2 | Активна".formatted(first.shortCode())));
        assertTrue(output.contains("2. %s | 1/1 | Лимит исчерпан".formatted(second.shortCode())));
        assertFalse(output.contains("Оригинальный URL:"));
        assertFalse(output.contains("Время создания:"));
        assertFalse(output.contains("Номер ссылки >"));
        assertTrue(output.contains("Работа приложения завершена."));
    }

    @Test
    void registerDuringActiveSessionShowsLogoutHintBeforePasswordPrompt() throws IOException {
        app.signInNew("alice");

        String output = run("register\nwhoami\nexit\n", url -> false);

        assertTrue(output.contains("командой logout"));
        assertFalse(output.contains("Пароль: "));
        assertTrue(output.contains("UUID: " + app.auth().requireAccount().id()));
    }

    @Test
    void browserFailurePrintsFullShortUrlWithoutConsumingClick() throws IOException {
        app.signInNew("alice");
        ShortLink link = app.links().shorten(TARGET, 1);
        URI shortUrl = urls.forCode(link.shortCode());
        app.auth().logout();
        List<URI> attempts = new ArrayList<>();

        String output = run("""
                open %s
                open %s
                open https://example.net/r/%s
                exit
                """.formatted(link.shortCode(), shortUrl, link.shortCode()), url -> {
            attempts.add(url);
            return false;
        });

        assertEquals(List.of(shortUrl, shortUrl), attempts);
        assertTrue(output.contains("Откройте ссылку вручную"));
        assertTrue(output.contains(shortUrl.toString()));
        assertTrue(output.contains("Введите короткий код или полный короткий URL этого сервера"));
        assertEquals(0, app.linkRepository().findOwned(link.ownerId(), link.shortCode()).orElseThrow().clickCount());
    }

    @Test
    void acceptingBrowserLaunchStillDoesNotCountAsAnHttpRequest() throws IOException {
        app.signInNew("alice");
        ShortLink link = app.links().shorten(TARGET, 1);

        String output = run("open " + link.shortCode() + "\nexit\n", url -> {
            assertEquals(urls.forCode(link.shortCode()), url);
            return true;
        });

        assertTrue(output.contains("Короткая ссылка отправлена в браузер"));
        assertEquals(0, app.links().info(link.shortCode()).clickCount());
    }

    @Test
    void deletionNeedsPositiveConfirmation() throws IOException {
        app.signInNew("alice");
        ShortLink link = app.links().shorten(TARGET, 1);

        String command = "delete " + link.shortCode() + "\n";
        String declined = run(command + "maybe\nN\nexit\n", url -> false);
        assertEquals(2, declined.lines().filter(line -> line.contains("[Y/N]")).count());
        assertTrue(declined.contains("Введите Y для удаления или N для отмены."));
        assertTrue(declined.contains("Удаление отменено"));
        assertEquals(link, app.links().info(link.shortCode()));

        String cancelled = run(command + "\nexit\n", url -> false);
        assertTrue(cancelled.contains("Удаление отменено"));
        assertEquals(link, app.links().info(link.shortCode()));

        String approved = run(command + "Y\n", url -> false);
        assertTrue(approved.contains("Ссылка удалена"));
        assertTrue(app.linkRepository().findOwned(link.ownerId(), link.shortCode()).isEmpty());
    }

    @Test
    void invalidShortLinkInputSuggestsSelectingAnOwnedLink() throws IOException {
        app.signInNew("alice");

        String output = run("info Abc\nopen Abc\nexit\n", url -> {
            throw new AssertionError("Invalid short link must not launch the browser");
        });

        assertTrue(output.contains("Короткий код должен содержать от 8 до 16"));
        assertTrue(output.contains("Введите короткий код или полный короткий URL этого сервера"));
        long hints = output.lines().filter(line -> line.contains("Выберите ссылку в пункте 2 (Мои ссылки).")).count();
        assertEquals(2, hints);
    }

    @Test
    void showsNewNotificationsOnLoginAndMarksOnlyRenderedItemsAsRead() throws IOException {
        app.signInNew("alice");
        String code = app.links().shorten(TARGET, 1).shortCode();
        app.links().redirect(code);
        app.auth().logout();

        String output = run("""
                login
                alice
                %s
                logout
                login
                alice
                %s
                notifications
                exit
                """.formatted(PASSWORD, PASSWORD), url -> false);

        assertEquals(1, output.split("Новые уведомления", -1).length - 1);
        assertEquals(2, output.split("достигла лимита переходов", -1).length - 1);
        assertTrue(app.notifications().list(true).isEmpty());
        assertEquals(START, app.notifications().list(false).getFirst().readAt());
    }

    @Test
    void clickLimitNotificationSuggestsCreatingNewLinkWithShorten() throws IOException {
        app.signInNew("alice");
        String code = app.links().shorten(TARGET, 1).shortCode();
        app.links().redirect(code);

        String output = run("exit\n", url -> false);

        assertTrue(output.contains("увеличить лимит командой set-limit"));
        assertTrue(output.contains("создать новую ссылку командой shorten"));
    }

    @Test
    void showsPersistedExpiryNotificationOnNextLogin() throws IOException {
        app.signInNew("alice");
        ShortLink link = app.links().shorten(TARGET, 3);
        app.auth().logout();

        clock.set(link.expiresAt());
        assertEquals(Redirect.Unavailable.GONE, app.links().redirect(link.shortCode()));
        assertTrue(app.linkRepository().findOwned(link.ownerId(), link.shortCode()).isPresent());
        assertEquals(1, app.linkRepository().deleteExpired());
        assertTrue(app.linkRepository().findOwned(link.ownerId(), link.shortCode()).isEmpty());

        String output = run("login\nalice\n" + PASSWORD + "\nexit\n", url -> false);

        assertTrue(output.contains("Срок действия ссылки " + link.shortCode() + " истёк."));
        List<Notification> history = app.notifications().list(false);
        assertEquals(1, history.size());
        assertEquals(Notification.Type.LINK_EXPIRED, history.getFirst().type());
        assertEquals(link.expiresAt(), history.getFirst().readAt());
    }

    @Test
    void outputErrorLeavesNotificationUnread() throws IOException {
        app.signInNew("alice");
        String code = app.links().shorten(TARGET, 1).shortCode();
        app.links().redirect(code);
        try (PrintWriter output = new PrintWriter(Writer.nullWriter()) {
            @Override
            public boolean checkError() {
                return true;
            }
        }) {
            ConsoleApp console = new ConsoleApp(app.auth(), app.links(), app.notifications(), urls,
                    url -> false, new Terminal(new StringReader("exit\n"), output));
            console.run();
        }

        assertEquals(1, app.notifications().list(true).size());
    }

    @Test
    void eofDuringRegistrationExitsWithoutSavingIncompleteAccount() throws IOException {
        String output = run("register\nalice\n" + PASSWORD + "\n", url -> false);

        assertTrue(output.contains("Работа приложения завершена"));
        assertTrue(app.users().findByLogin("alice").isEmpty());
    }

    @Test
    void exitFlushesFinalMessageWhenOutputIsBuffered() throws IOException {
        StringWriter output = new StringWriter();
        try (PrintWriter writer = new PrintWriter(new BufferedWriter(output))) {
            ConsoleApp console = new ConsoleApp(app.auth(), app.links(), app.notifications(), urls,
                    url -> false, new Terminal(new StringReader("exit\n"), writer));
            console.run();

            assertTrue(output.toString().contains("Работа приложения завершена."));
        }
    }

    @Test
    void ordinaryInputErrorsContinueToHelpAndExit() throws IOException {
        String output = run("""
                unknown
                99
                info
                shorten https://example.com text
                links
                help
                exit
                """, url -> false);

        assertTrue(output.contains("Неизвестная команда"));
        assertTrue(output.contains("Выберите номер из меню."));
        assertTrue(output.contains("Формат команды - info <code>"));
        assertTrue(output.contains("Лимит переходов должен быть целым числом"));
        assertTrue(output.contains("Сначала войдите"));
        assertTrue(output.contains("set-limit <code> <limit>"));
        assertTrue(output.contains("Работа приложения завершена"));
    }

    private String run(String input, BrowserLauncher browser) throws IOException {
        StringWriter output = new StringWriter();
        ConsoleApp console = new ConsoleApp(app.auth(), app.links(), app.notifications(), urls, browser,
                new Terminal(new StringReader(input), new PrintWriter(output, true)), DISPLAY_ZONE);
        console.run();
        return output.toString();
    }
}
