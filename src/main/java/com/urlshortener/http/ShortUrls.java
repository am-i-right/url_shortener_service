package com.urlshortener.http;

import com.urlshortener.model.ShortLink;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Optional;

public final class ShortUrls {
    private static final String PREFIX = "/r/";
    private static final String INVALID = "Введите короткий код или полный короткий URL этого сервера.";

    private final URI base;

    public ShortUrls(InetSocketAddress address) {
        try {
            base = new URI("http", null, address.getAddress().getHostAddress(), address.getPort(), null, null, null);
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException("Не удалось сформировать адрес HTTP-сервера.", e);
        }
    }

    public URI base() {
        return base;
    }

    public URI forCode(String code) {
        return base.resolve(PREFIX + code);
    }

    public URI resolve(String input) {
        if (ShortLink.isValidCode(input)) {
            return forCode(input);
        }
        try {
            URI url = new URI(input);
            if ("http".equalsIgnoreCase(url.getScheme())
                    && base.getRawAuthority().equalsIgnoreCase(url.getRawAuthority())
                    && url.getRawQuery() == null && url.getRawFragment() == null) {
                return codeFromPath(url.getRawPath()).map(this::forCode)
                        .orElseThrow(() -> new IllegalArgumentException(INVALID));
            }
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException(INVALID);
        }
        throw new IllegalArgumentException(INVALID);
    }

    public static Optional<String> codeFromPath(String path) {
        if (path != null && path.startsWith(PREFIX)) {
            String code = path.substring(PREFIX.length());
            if (ShortLink.isValidCode(code)) {
                return Optional.of(code);
            }
        }
        return Optional.empty();
    }
}
