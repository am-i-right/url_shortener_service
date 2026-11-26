package com.urlshortener.http;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.urlshortener.model.Redirect;
import com.urlshortener.service.LinkService;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class RedirectHttpServer implements AutoCloseable {
    private static final Logger LOGGER = Logger.getLogger(RedirectHttpServer.class.getName());

    private final HttpServer server;
    private final ExecutorService workers;
    private final LinkService links;
    private final ShortUrls urls;

    public RedirectHttpServer(InetSocketAddress address, LinkService links) throws IOException {
        this.links = links;
        server = HttpServer.create(address, 128);
        urls = new ShortUrls(server.getAddress());
        workers = Executors.newFixedThreadPool(8);
        server.setExecutor(workers);
        server.createContext("/", this::handle);
    }

    public ShortUrls urls() {
        return urls;
    }

    public void start() {
        server.start();
    }

    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            exchange.getResponseHeaders().set("Cache-Control", "no-store, max-age=0");
            String code = ShortUrls.codeFromPath(exchange.getRequestURI().getRawPath()).orElse(null);
            if (code == null) {
                reply(exchange, 404, "Ссылка не найдена.");
                return;
            }
            if (!"GET".equals(exchange.getRequestMethod())) {
                exchange.getResponseHeaders().set("Allow", "GET");
                reply(exchange, 405, "Поддерживается метод GET.");
                return;
            }

            Redirect redirect;
            try {
                redirect = links.redirect(code);
            } catch (RuntimeException e) {
                LOGGER.log(Level.WARNING, "Ошибка при обработке редиректа.", e);
                reply(exchange, 500, "Внутренняя ошибка сервера.");
                return;
            }
            switch (redirect) {
                case Redirect.Found found -> {
                    exchange.getResponseHeaders().set("Location", found.target().uri().toASCIIString());
                    exchange.sendResponseHeaders(302, -1);
                }
                case Redirect.Unavailable.UNKNOWN -> reply(exchange, 404, "Ссылка не найдена.");
                case Redirect.Unavailable.GONE -> reply(exchange, 410, "Ссылка недоступна.");
            }
        }
    }

    private static void reply(HttpExchange exchange, int status, String message) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", "text/plain; charset=utf-8");
        if ("HEAD".equals(exchange.getRequestMethod())) {
            exchange.sendResponseHeaders(status, -1);
            return;
        }
        byte[] body = (message + "\n").getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, body.length);
        exchange.getResponseBody().write(body);
    }

    @Override
    public void close() {
        server.stop(1);
        workers.close();
    }
}
