package com.urlshortener.service;

import com.urlshortener.repository.LinkRepository;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class CleanupService implements AutoCloseable {
    private static final Logger LOGGER = Logger.getLogger(CleanupService.class.getName());

    private final LinkRepository links;
    private final Duration interval;
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();

    public CleanupService(LinkRepository links, Duration interval) {
        this.links = links;
        this.interval = interval;
    }

    public void start() {
        links.deleteExpired();
        long delay = interval.toNanos();
        scheduler.scheduleWithFixedDelay(this::cleanSafely, delay, delay, TimeUnit.NANOSECONDS);
    }

    private void cleanSafely() {
        try {
            links.deleteExpired();
        } catch (RuntimeException e) {
            LOGGER.log(Level.WARNING, "Не удалось выполнить фоновую очистку ссылок.", e);
        }
    }

    @Override
    public void close() {
        scheduler.close();
    }
}
