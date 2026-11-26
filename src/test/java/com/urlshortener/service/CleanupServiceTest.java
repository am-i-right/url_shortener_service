package com.urlshortener.service;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.urlshortener.model.OriginalUrl;
import com.urlshortener.model.Redirect;
import com.urlshortener.model.ShortLink;
import com.urlshortener.repository.LinkRepository;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class CleanupServiceTest {
    private static final Duration INTERVAL = Duration.ofMillis(20);
    private static final Duration TIMEOUT = Duration.ofSeconds(5);

    @Test
    void initialCleanupRunsBeforeStartReturns() {
        AtomicReference<Thread> caller = new AtomicReference<>();
        LinkRepository repository = new CleanupRepository(() -> caller.set(Thread.currentThread()));
        try (CleanupService cleanup = new CleanupService(repository, Duration.ofHours(1))) {
            cleanup.start();

            assertSame(Thread.currentThread(), caller.get());
        }
    }

    @Test
    void periodicCleanupRepeatsWithTheConfiguredInterval() throws InterruptedException {
        BlockingQueue<Long> starts = new LinkedBlockingQueue<>();
        LinkRepository repository = new CleanupRepository(() -> starts.add(System.nanoTime()));
        try (CleanupService cleanup = new CleanupService(repository, INTERVAL)) {
            cleanup.start();

            long initial = awaitStart(starts);
            long first = awaitStart(starts);
            long second = awaitStart(starts);
            assertTrue(first - initial >= INTERVAL.toNanos(), "Первый фоновый цикл начался раньше интервала.");
            assertTrue(second - first >= INTERVAL.toNanos(), "Следующий фоновый цикл начался раньше интервала.");
        }
    }

    @Test
    void closeStopsThePeriodicWorker() throws InterruptedException {
        Thread caller = Thread.currentThread();
        AtomicReference<Thread> worker = new AtomicReference<>();
        CountDownLatch scheduledRun = new CountDownLatch(1);
        LinkRepository repository = new CleanupRepository(() -> {
            if (Thread.currentThread() != caller) {
                worker.set(Thread.currentThread());
                scheduledRun.countDown();
            }
        });
        try (CleanupService cleanup = new CleanupService(repository, INTERVAL)) {
            cleanup.start();
            assertTrue(scheduledRun.await(TIMEOUT.toNanos(), TimeUnit.NANOSECONDS));

            cleanup.close();

            assertTrue(worker.get().join(TIMEOUT), "Поток очистки продолжает работать после close().");
        }
    }

    @Test
    void failedBackgroundCycleDoesNotCancelLaterCycles() throws InterruptedException {
        AtomicInteger runs = new AtomicInteger();
        CountDownLatch recovered = new CountDownLatch(1);
        LinkRepository repository = new CleanupRepository(() -> {
            int invocation = runs.incrementAndGet();
            if (invocation == 2) {
                throw new IllegalStateException("Simulated cleanup failure");
            }
            if (invocation == 3) {
                recovered.countDown();
            }
        });
        try (CleanupService cleanup = new CleanupService(repository, INTERVAL)) {
            cleanup.start();

            assertTrue(recovered.await(TIMEOUT.toNanos(), TimeUnit.NANOSECONDS),
                    "После исключения фоновая очистка не возобновилась.");
        }
    }

    private static long awaitStart(BlockingQueue<Long> starts) throws InterruptedException {
        Long started = starts.poll(TIMEOUT.toNanos(), TimeUnit.NANOSECONDS);
        assertNotNull(started, "Ожидаемый цикл очистки не выполнился.");
        return started;
    }

    private record CleanupRepository(Runnable cleanup) implements LinkRepository {
        @Override
        public int deleteExpired() {
            cleanup.run();
            return 0;
        }

        @Override
        public boolean insert(ShortLink link) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<ShortLink> findCurrentByOwner(UUID ownerId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<ShortLink> findOwned(UUID ownerId, String code) {
            throw new UnsupportedOperationException();
        }

        @Override
        public LimitUpdate updateLimit(UUID ownerId, String code, int newLimit) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean updateUrl(UUID ownerId, String code, OriginalUrl newUrl) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean deleteOwned(UUID ownerId, String code) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Redirect consumeClick(String code) {
            throw new UnsupportedOperationException();
        }
    }
}
