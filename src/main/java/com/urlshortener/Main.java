package com.urlshortener;

import com.urlshortener.cli.ConsoleApp;
import com.urlshortener.cli.DesktopBrowserLauncher;
import com.urlshortener.cli.Terminal;
import com.urlshortener.config.AppConfig;
import com.urlshortener.config.ConfigLoader;
import com.urlshortener.http.RedirectHttpServer;
import com.urlshortener.infrastructure.sqlite.Database;
import com.urlshortener.infrastructure.sqlite.SqliteLinkRepository;
import com.urlshortener.infrastructure.sqlite.SqliteNotificationRepository;
import com.urlshortener.infrastructure.sqlite.SqliteUserRepository;
import com.urlshortener.repository.StorageException;
import com.urlshortener.service.AuthService;
import com.urlshortener.service.CleanupService;
import com.urlshortener.service.LinkService;
import com.urlshortener.service.NotificationService;
import com.urlshortener.service.ShortCodeGenerator;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.time.Clock;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class Main {
    private static final Logger LOGGER = Logger.getLogger(Main.class.getName());

    private Main() {
    }

    public static void main(String[] args) {
        int exitCode = run(args);
        if (exitCode != 0) {
            System.exit(exitCode);
        }
    }

    static int run(String[] args) {
        try {
            AppConfig config = ConfigLoader.load(configPath(args));
            Clock clock = Clock.systemUTC();
            Database database = new Database(config.databasePath());
            AuthService auth = new AuthService(new SqliteUserRepository(database), clock);
            SqliteLinkRepository linkRepository = new SqliteLinkRepository(database, clock);
            LinkService links = new LinkService(linkRepository, auth, clock, config,
                    new ShortCodeGenerator(config.codeLength()));
            NotificationService notifications = new NotificationService(
                    new SqliteNotificationRepository(database), auth, clock);

            try (RedirectHttpServer http = bind(config, links);
                 CleanupService cleanup = new CleanupService(linkRepository, config.cleanupInterval())) {
                cleanup.start();
                http.start();
                new ConsoleApp(auth, links, notifications, http.urls(), new DesktopBrowserLauncher(),
                        Terminal.system()).run();
            }
            return 0;
        } catch (StorageException e) {
            System.err.println("Ошибка: " + e.getMessage());
            Throwable reason = e.getCause();
            while (reason.getCause() != null) {
                reason = reason.getCause();
            }
            LOGGER.log(Level.WARNING, "Причина ошибки хранилища: {0}", reason.getMessage());
            return 1;
        } catch (IllegalArgumentException e) {
            System.err.println("Ошибка: " + e.getMessage());
            LOGGER.log(Level.FINE, "Работа приложения остановлена.", e);
            return 1;
        } catch (IOException e) {
            System.err.println("Ошибка чтения команд. Приложение остановлено.");
            LOGGER.log(Level.FINE, "Ошибка чтения команд.", e);
            return 1;
        }
    }

    private static RedirectHttpServer bind(AppConfig config, LinkService links) {
        InetSocketAddress address = new InetSocketAddress(config.host(), config.port());
        try {
            return new RedirectHttpServer(address, links);
        } catch (IOException e) {
            throw new IllegalArgumentException("Не удалось запустить HTTP-сервер на " + address + ". "
                    + "Проверьте, свободен ли порт " + config.port() + ".", e);
        }
    }

    private static Path configPath(String[] args) {
        if (args.length == 0) {
            return Path.of("app.properties");
        }
        if (args.length != 2 || !"--config".equals(args[0])) {
            throw new IllegalArgumentException("Формат запуска - java -jar url-shortener.jar [--config <файл>].");
        }
        return Path.of(args[1]);
    }
}
