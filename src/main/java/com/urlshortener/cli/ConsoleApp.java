package com.urlshortener.cli;

import com.urlshortener.http.ShortUrls;
import com.urlshortener.model.Notification;
import com.urlshortener.model.ShortLink;
import com.urlshortener.repository.StorageException;
import com.urlshortener.service.AuthService;
import com.urlshortener.service.LinkService;
import com.urlshortener.service.NotificationService;
import com.urlshortener.service.UserException;
import java.io.EOFException;
import java.io.IOException;
import java.io.PrintWriter;
import java.net.URI;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class ConsoleApp {
    private static final Logger LOGGER = Logger.getLogger(ConsoleApp.class.getName());
    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern(
            "dd.MM.uuuu HH:mm ('UTC'xxx)", Locale.ROOT);
    private static final List<MenuItem> GUEST_MENU = List.of(
            new MenuItem("1", "Зарегистрироваться", Command.REGISTER),
            new MenuItem("2", "Войти", Command.LOGIN),
            new MenuItem("3", "Справка", Command.HELP),
            new MenuItem("0", "Завершить работу", Command.EXIT));
    private static final List<MenuItem> ACCOUNT_MENU = List.of(
            new MenuItem("1", "Создать короткую ссылку", Command.SHORTEN),
            new MenuItem("2", "Мои ссылки", Command.LINKS),
            new MenuItem("3", "Справка", Command.HELP),
            new MenuItem("4", "Открыть короткую ссылку", Command.OPEN),
            new MenuItem("5", "Уведомления", Command.NOTIFICATIONS),
            new MenuItem("6", "Мой аккаунт", Command.WHOAMI),
            new MenuItem("9", "Выйти из аккаунта", Command.LOGOUT),
            new MenuItem("0", "Завершить работу", Command.EXIT));

    private final AuthService auth;
    private final LinkService links;
    private final NotificationService notifications;
    private final ShortUrls urls;
    private final BrowserLauncher browser;
    private final Terminal terminal;
    private final PrintWriter out;
    private final DateTimeFormatter dateTime;

    public ConsoleApp(AuthService auth, LinkService links, NotificationService notifications, ShortUrls urls,
                      BrowserLauncher browser, Terminal terminal) {
        this(auth, links, notifications, urls, browser, terminal, ZoneId.systemDefault());
    }

    ConsoleApp(AuthService auth, LinkService links, NotificationService notifications, ShortUrls urls,
               BrowserLauncher browser, Terminal terminal, ZoneId displayZone) {
        this.auth = auth;
        this.links = links;
        this.notifications = notifications;
        this.urls = urls;
        this.browser = browser;
        this.terminal = terminal;
        out = terminal.output();
        dateTime = DATE_TIME.withZone(displayZone);
    }

    public void run() throws IOException {
        out.printf("URL SHORTENER%nHTTP-сервер: %s%n%n", urls.base());
        printMainMenu();

        try {
            runCommands();
        } catch (EOFException e) {
            LOGGER.fine("Поток ввода закончился во время выполнения команды.");
        }
        out.println("Работа приложения завершена.");
        out.flush();
    }

    private void runCommands() throws IOException {
        while (true) {
            String prompt = auth.currentAccount().map(account -> account.login() + "> ").orElse("Выберите действие > ");
            showUnreadNotifications();
            String line = terminal.readLine(prompt);
            if (line == null) {
                return;
            }
            if (line.isBlank()) {
                continue;
            }
            try {
                if (!execute(line.strip())) {
                    return;
                }
            } catch (UserException e) {
                out.println("Ошибка: " + e.getMessage());
            } catch (StorageException e) {
                showStorageError(e);
            }
        }
    }

    private boolean execute(String input) throws IOException {
        if (input.chars().allMatch(Character::isDigit)) {
            return executeMenuChoice(input);
        }
        String[] args = input.split("\\s+");
        Command command = Command.find(args[0]);
        if (command == null) {
            out.println("Неизвестная команда. Введите 3 или help для просмотра доступных действий.");
            return true;
        }
        return execute(command, Arrays.copyOfRange(args, 1, args.length));
    }

    private boolean executeMenuChoice(String number) throws IOException {
        for (MenuItem item : mainMenu()) {
            if (item.number().equals(number)) {
                switch (item.command()) {
                    case SHORTEN -> shortenInteractively();
                    case LINKS -> {
                        browseLinks();
                        printMainMenu();
                    }
                    case OPEN -> open(terminal.requiredLine("Код или короткий URL: ").strip());
                    default -> {
                        return execute(item.command());
                    }
                }
                return true;
            }
        }
        out.println("Выберите номер из меню. Введите 3 для справки.");
        return true;
    }

    private boolean execute(Command command, String... args) throws IOException {
        command.checkArity(args.length);
        switch (command) {
            case REGISTER -> register();
            case LOGIN -> login();
            case LOGOUT -> {
                auth.logout();
                out.println("Вы вышли из учётной записи.");
                printMainMenu();
            }
            case WHOAMI -> {
                AuthService.Account account = auth.requireAccount();
                out.printf("Логин: %s%nUUID: %s%n", account.login(), account.id());
            }
            case SHORTEN -> shorten(args[0], args.length == 2 ? parseLimit(args[1]) : null);
            case LINKS -> printLinks(links.list());
            case INFO -> printLink(ownedLink(args[0]));
            case OPEN -> open(args[0]);
            case SET_LIMIT -> {
                links.setLimit(args[0], parseLimit(args[1]));
                out.println("Лимит переходов обновлён.");
            }
            case SET_URL -> {
                links.setUrl(args[0], args[1]);
                out.println("Исходный URL обновлён.");
            }
            case DELETE -> delete(args[0]);
            case NOTIFICATIONS -> showNotifications(false);
            case HELP -> printHelp();
            case EXIT -> {
                return false;
            }
        }
        return true;
    }

    private void register() throws IOException {
        auth.requireRegistrationAllowed();
        String login = terminal.requiredLine("Логин: ");
        char[] password = terminal.readPassword("Пароль: ");
        try {
            char[] repeated = terminal.readPassword("Повторите пароль: ");
            try {
                if (!Arrays.equals(password, repeated)) {
                    throw new UserException("Пароли не совпадают.");
                }
                auth.register(login, password);
                out.println("Регистрация завершена. Чтобы войти, выберите 2 или введите login.");
            } finally {
                Arrays.fill(repeated, '\0');
            }
        } finally {
            Arrays.fill(password, '\0');
        }
    }

    private void login() throws IOException {
        if (auth.currentAccount().isPresent()) {
            throw new UserException("Сначала выйдите из текущей учётной записи.");
        }
        String login = terminal.requiredLine("Логин: ");
        char[] password = terminal.readPassword("Пароль: ");
        try {
            auth.login(login, password);
        } finally {
            Arrays.fill(password, '\0');
        }
        out.printf("Вы вошли как %s.%n", auth.requireAccount().login());
        printMainMenu();
    }

    private void shortenInteractively() throws IOException {
        String url = terminal.requiredLine("Исходный URL (Enter = отмена): ").strip();
        if (url.isEmpty()) {
            return;
        }
        String prompt = "Лимит переходов [" + links.defaultClickLimit() + "] (Enter = по умолчанию): ";
        String limit = terminal.requiredLine(prompt).strip();
        shorten(url, limit.isEmpty() ? null : parseLimit(limit));
    }

    private void shorten(String url, Integer limit) {
        ShortLink link = links.shorten(url, limit);
        out.println("Ссылка успешно создана.");
        printLink(link);
    }

    private void printLink(ShortLink link) {
        out.printf("""
                Короткая ссылка: %s
                Код: %s
                Оригинальный URL: %s
                Переходы: %d/%d
                Статус: %s
                Время создания: %s
                Действует до: %s
                """, urls.forCode(link.shortCode()), link.shortCode(), link.originalUrl().uri(), link.clickCount(),
                link.clickLimit(), statusText(link), dateTime.format(link.createdAt()),
                dateTime.format(link.expiresAt()));
    }

    private void printLinks(List<ShortLink> saved) {
        if (saved.isEmpty()) {
            out.println("У вас пока нет ссылок с действующим сроком.");
            return;
        }
        out.println("Мои ссылки");
        for (int i = 0; i < saved.size(); i++) {
            ShortLink link = saved.get(i);
            out.printf("%d. %s | %d/%d | %s%n", i + 1, link.shortCode(), link.clickCount(), link.clickLimit(),
                    statusText(link));
        }
    }

    private String statusText(ShortLink link) {
        return switch (links.statusOf(link)) {
            case ACTIVE -> "Активна";
            case LIMIT_REACHED -> "Лимит исчерпан";
            case EXPIRED -> "Срок действия истёк";
        };
    }

    private void browseLinks() throws IOException {
        while (true) {
            List<ShortLink> saved = links.list();
            printLinks(saved);
            if (saved.isEmpty()) {
                return;
            }
            out.println("0. Назад");
            int number = readLinkNumber(saved.size());
            if (number == 0) {
                return;
            }
            manageLink(saved.get(number - 1).shortCode());
        }
    }

    private int readLinkNumber(int count) throws IOException {
        while (true) {
            String input = terminal.requiredLine("Номер ссылки > ").strip();
            int number;
            try {
                number = Integer.parseInt(input);
            } catch (NumberFormatException e) {
                number = -1;
            }
            if (number >= 0 && number <= count) {
                return number;
            }
            out.printf("Выберите номер ссылки от 1 до %d или 0 для возврата.%n", count);
        }
    }

    private void manageLink(String code) throws IOException {
        out.printf("""
                Ссылка %s
                1. Открыть
                2. Статистика
                3. Изменить лимит
                4. Изменить исходный URL
                5. Удалить
                0. Назад
                """, code);
        while (true) {
            showUnreadNotifications();
            String action = terminal.requiredLine("Действие для ссылки > ").strip();
            try {
                switch (action) {
                    case "0" -> {
                        return;
                    }
                    case "1" -> execute(Command.OPEN, code);
                    case "2" -> execute(Command.INFO, code);
                    case "3" -> editLink(Command.SET_LIMIT, code, "Новый лимит (Enter = отмена): ");
                    case "4" -> editLink(Command.SET_URL, code, "Новый исходный URL (Enter = отмена): ");
                    case "5" -> {
                        if (delete(code)) {
                            return;
                        }
                    }
                    default -> out.println("Выберите действие от 0 до 5.");
                }
            } catch (UserException e) {
                out.println("Ошибка: " + e.getMessage());
            }
        }
    }

    private void editLink(Command command, String code, String prompt) throws IOException {
        String value = terminal.requiredLine(prompt).strip();
        if (!value.isEmpty()) {
            execute(command, code, value);
        }
    }

    private ShortLink ownedLink(String code) {
        try {
            return links.info(code);
        } catch (UserException e) {
            throw withLinkSelectionHint(e.getMessage());
        }
    }

    private void open(String input) {
        URI shortUrl;
        try {
            shortUrl = urls.resolve(input);
        } catch (IllegalArgumentException e) {
            throw withLinkSelectionHint(e.getMessage());
        }
        if (browser.open(shortUrl)) {
            out.println("Короткая ссылка отправлена в браузер.");
        } else {
            out.println("Браузер открыть не удалось. Откройте ссылку вручную.");
            out.println(shortUrl);
        }
    }

    private UserException withLinkSelectionHint(String message) {
        String hint = auth.currentAccount().isPresent() ? " Выберите ссылку в пункте 2 (Мои ссылки)." : "";
        return new UserException(message + hint);
    }

    private boolean delete(String code) throws IOException {
        ownedLink(code);
        String prompt = "Удалить ссылку " + code + "? [Y/N] (Enter = отмена) ";
        while (true) {
            String response = terminal.requiredLine(prompt).strip().toLowerCase(Locale.ROOT);
            switch (response) {
                case "д", "да", "y", "yes" -> {
                    links.delete(code);
                    out.println("Ссылка удалена.");
                    return true;
                }
                case "", "н", "нет", "n", "no" -> {
                    out.println("Удаление отменено.");
                    return false;
                }
                default -> out.println("Введите Y для удаления или N для отмены.");
            }
        }
    }

    private void showUnreadNotifications() {
        if (auth.currentAccount().isPresent()) {
            try {
                showNotifications(true);
            } catch (StorageException e) {
                showStorageError(e);
            }
        }
    }

    private void showNotifications(boolean unreadOnly) {
        List<Notification> items = notifications.list(unreadOnly);
        if (items.isEmpty()) {
            if (!unreadOnly) {
                out.println("Уведомлений пока нет.");
            }
            return;
        }
        out.println(unreadOnly ? "Новые уведомления" : "Уведомления");
        for (Notification item : items) {
            String message = switch (item.type()) {
                case CLICK_LIMIT_REACHED -> "Ссылка %s достигла лимита переходов (%d/%d). "
                        .formatted(item.shortCode(), item.limitAtEvent(), item.limitAtEvent())
                        + "Дальнейшие переходы заблокированы. "
                        + "Вы можете увеличить лимит командой set-limit до истечения срока действия "
                        + "или создать новую ссылку командой shorten.";
                case LINK_EXPIRED -> "Срок действия ссылки %s истёк. Ссылка удалена. "
                        .formatted(item.shortCode()) + "Вы можете создать новую ссылку.";
            };
            String prefix = !unreadOnly && item.readAt() == null ? "[новое] " : "";
            out.printf("%s%s %s%n", prefix, dateTime.format(item.createdAt()), message);
        }
        if (!out.checkError()) {
            notifications.markRead(items.stream().filter(item -> item.readAt() == null).map(Notification::id).toList());
        }
    }

    private void printHelp() {
        out.println("Текстовые команды");
        for (Command command : Command.values()) {
            out.printf("  %-27s %s%n", command.syntax, command.description);
        }
        out.println();
        printMainMenu();
    }

    private List<MenuItem> mainMenu() {
        return auth.currentAccount().isPresent() ? ACCOUNT_MENU : GUEST_MENU;
    }

    private void printMainMenu() {
        for (MenuItem item : mainMenu()) {
            out.printf("%s. %s (%s)%n", item.number(), item.label(), item.command().name);
        }
        out.println();
    }

    private void showStorageError(StorageException e) {
        LOGGER.log(Level.WARNING, "Ошибка SQLite: {0}", e.getCause().getMessage());
        out.println("Ошибка: " + e.getMessage());
    }

    private static int parseLimit(String input) {
        try {
            return Integer.parseInt(input);
        } catch (NumberFormatException e) {
            throw new UserException("Лимит переходов должен быть целым числом в допустимом диапазоне.");
        }
    }

    private record MenuItem(String number, String label, Command command) {
    }

    private enum Command {
        REGISTER("register", "Зарегистрироваться", 0),
        LOGIN("login", "Войти", 0),
        LOGOUT("logout", "Выйти из аккаунта", 0),
        WHOAMI("whoami", "Показать логин и UUID", 0),
        SHORTEN("shorten <url> [limit]", "Создать короткую ссылку", 1, 2),
        LINKS("links", "Показать свои ссылки", 0),
        INFO("info <code>", "Показать статистику ссылки", 1),
        OPEN("open <code|short-url>", "Открыть короткую ссылку в браузере", 1),
        SET_LIMIT("set-limit <code> <limit>", "Изменить лимит переходов", 2),
        SET_URL("set-url <code> <url>", "Изменить исходный URL", 2),
        DELETE("delete <code>", "Удалить ссылку с подтверждением", 1),
        NOTIFICATIONS("notifications", "Показать уведомления", 0),
        HELP("help", "Показать справку", 0),
        EXIT("exit", "Завершить работу", 0);

        private final String name;
        private final String syntax;
        private final String description;
        private final int minArgs;
        private final int maxArgs;

        Command(String syntax, String description, int args) {
            this(syntax, description, args, args);
        }

        Command(String syntax, String description, int minArgs, int maxArgs) {
            name = syntax.split(" ", 2)[0];
            this.syntax = syntax;
            this.description = description;
            this.minArgs = minArgs;
            this.maxArgs = maxArgs;
        }

        static Command find(String name) {
            for (Command command : values()) {
                if (command.name.equals(name)) {
                    return command;
                }
            }
            return null;
        }

        void checkArity(int count) {
            if (count < minArgs || count > maxArgs) {
                throw new UserException("Формат команды - " + syntax);
            }
        }
    }
}
