package com.urlshortener.service;

import com.urlshortener.config.AppConfig;
import com.urlshortener.model.OriginalUrl;
import com.urlshortener.model.Redirect;
import com.urlshortener.model.ShortLink;
import com.urlshortener.repository.LinkRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

public final class LinkService {
    private static final int MAX_CODE_ATTEMPTS = 10;
    private static final String UNAVAILABLE = "Ссылка не найдена или недоступна.";

    private final LinkRepository links;
    private final AuthService auth;
    private final Clock clock;
    private final AppConfig config;
    private final Supplier<String> codes;

    public LinkService(LinkRepository links, AuthService auth, Clock clock, AppConfig config, Supplier<String> codes) {
        this.links = links;
        this.auth = auth;
        this.clock = clock;
        this.config = config;
        this.codes = codes;
    }

    public ShortLink shorten(String url, Integer requestedLimit) {
        UUID owner = auth.requireAccount().id();
        OriginalUrl original = parseUrl(url);
        int limit = checkLimit(requestedLimit == null ? config.defaultClickLimit() : requestedLimit);

        for (int attempt = 0; attempt < MAX_CODE_ATTEMPTS; attempt++) {
            Instant now = clock.instant();
            ShortLink link = new ShortLink(codes.get(), owner, original, limit, 0, now, now.plus(config.linkTtl()));
            if (links.insert(link)) {
                return link;
            }
        }
        throw new UserException("Не удалось подобрать уникальный код. Повторите команду.");
    }

    public int defaultClickLimit() {
        return config.defaultClickLimit();
    }

    public List<ShortLink> list() {
        return links.findCurrentByOwner(auth.requireAccount().id());
    }

    public ShortLink info(String code) {
        UUID owner = auth.requireAccount().id();
        checkCode(code);
        return links.findOwned(owner, code).orElseThrow(() -> new UserException(UNAVAILABLE));
    }

    public ShortLink.Status statusOf(ShortLink link) {
        return link.statusAt(clock.instant());
    }

    public void setLimit(String code, int newLimit) {
        UUID owner = auth.requireAccount().id();
        checkCode(code);
        switch (links.updateLimit(owner, code, checkLimit(newLimit))) {
            case UPDATED -> {
                return;
            }
            case UNAVAILABLE -> throw new UserException(UNAVAILABLE);
            case BELOW_CLICK_COUNT -> throw new UserException("Лимит меньше числа выполненных переходов.");
        }
    }

    public void setUrl(String code, String url) {
        UUID owner = auth.requireAccount().id();
        checkCode(code);
        if (!links.updateUrl(owner, code, parseUrl(url))) {
            throw new UserException(UNAVAILABLE);
        }
    }

    public void delete(String code) {
        UUID owner = auth.requireAccount().id();
        checkCode(code);
        if (!links.deleteOwned(owner, code)) {
            throw new UserException(UNAVAILABLE);
        }
    }

    public Redirect redirect(String code) {
        return links.consumeClick(code);
    }

    private int checkLimit(int limit) {
        if (limit <= 0 || limit > config.maxClickLimit()) {
            throw new UserException("Лимит переходов должен быть от 1 до " + config.maxClickLimit() + ".");
        }
        return limit;
    }

    private static void checkCode(String code) {
        if (!ShortLink.isValidCode(code)) {
            throw new UserException("Короткий код должен содержать от 8 до 16 латинских букв или цифр.");
        }
    }

    private static OriginalUrl parseUrl(String url) {
        try {
            return OriginalUrl.parse(url);
        } catch (IllegalArgumentException e) {
            throw new UserException(e.getMessage());
        }
    }
}
