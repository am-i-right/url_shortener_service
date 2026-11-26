package com.urlshortener.service;

import static com.urlshortener.TestApplication.START;
import static com.urlshortener.TestApplication.TARGET;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.urlshortener.MutableClock;
import com.urlshortener.TestApplication;
import com.urlshortener.model.Notification;
import com.urlshortener.model.Redirect;
import com.urlshortener.model.ShortLink;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LinkServiceTest {
    private static final String FIRST_CODE = "Abc123xY";
    private static final String NEXT_CODE = "Nxt456zZ";

    @TempDir
    Path temp;

    private final MutableClock clock = new MutableClock(START);
    private TestApplication app;
    private LinkService links;

    @BeforeEach
    void signIn() {
        app = TestApplication.open(temp.resolve("links.db"), clock);
        app.signInNew("alice");
        links = app.links();
    }

    @Test
    void createsLinkWithConfiguredDefaultsAndStableOwner() {
        ShortLink link = links.shorten(TARGET, null);

        assertTrue(ShortLink.isValidCode(link.shortCode()));
        assertEquals(app.config().codeLength(), link.shortCode().length());
        assertEquals(app.auth().requireAccount().id(), link.ownerId());
        assertEquals(TARGET, link.originalUrl().uri().toString());
        assertEquals(10, link.clickLimit());
        assertEquals(0, link.clickCount());
        assertEquals(START, link.createdAt());
        assertEquals(START.plus(Duration.ofHours(24)), link.expiresAt());
        assertEquals(link, links.info(link.shortCode()));
    }

    @Test
    void sameTargetHasIndependentCodesAndCountersForSameOwner() {
        ShortLink one = links.shorten(TARGET, 2);
        ShortLink two = links.shorten(TARGET, 4);

        assertNotEquals(one.shortCode(), two.shortCode());
        assertEquals(List.of(one, two), links.list());
        assertInstanceOf(Redirect.Found.class, links.redirect(one.shortCode()));
        assertEquals(1, links.info(one.shortCode()).clickCount());
        assertEquals(0, links.info(two.shortCode()).clickCount());
    }

    @Test
    void sameTargetHasDifferentCodesAndIsolatedListsAcrossOwners() {
        ShortLink one = links.shorten(TARGET, 2);
        app.auth().logout();
        app.signInNew("bob");
        ShortLink two = links.shorten(TARGET, 2);

        assertNotEquals(one.shortCode(), two.shortCode());
        assertNotEquals(one.ownerId(), two.ownerId());
        assertEquals(List.of(two), links.list());
    }

    @Test
    void retriesCollisionWithBothExistingAndDeletedCodes() {
        ArrayDeque<String> candidates = new ArrayDeque<>(List.of(FIRST_CODE, FIRST_CODE, NEXT_CODE, FIRST_CODE,
                NEXT_CODE, "New789pQ"));
        LinkService deterministic = app.withCodes(candidates::removeFirst);
        ShortLink first = deterministic.shorten(TARGET, 1);
        assertEquals(FIRST_CODE, first.shortCode());
        assertEquals(NEXT_CODE, deterministic.shorten(TARGET, 1).shortCode());

        deterministic.delete(first.shortCode());

        assertEquals("New789pQ", deterministic.shorten(TARGET, 1).shortCode());
        assertEquals(Redirect.Unavailable.GONE, deterministic.redirect(FIRST_CODE));
        assertTrue(candidates.isEmpty());
    }

    @Test
    void stopsRetryingWhenEveryGeneratedCodeCollides() {
        AtomicInteger generations = new AtomicInteger();
        LinkService deterministic = app.withCodes(() -> {
            generations.incrementAndGet();
            return FIRST_CODE;
        });
        deterministic.shorten(TARGET, 1);

        assertThrows(UserException.class, () -> deterministic.shorten(TARGET, 1));
        assertEquals(11, generations.get());
        assertEquals(1, deterministic.list().size());
    }

    @Test
    void invalidUrlOrLimitCannotCreateLink() {
        assertThrows(UserException.class, () -> links.shorten("file:///tmp/example", 1));
        for (int limit : List.of(-1, 0, app.config().maxClickLimit() + 1)) {
            assertThrows(UserException.class, () -> links.shorten(TARGET, limit));
        }
        assertTrue(links.list().isEmpty());
    }

    @Test
    void ownerCanRaiseLimitWithExistingCountAndResumeRedirects() {
        String code = links.shorten(TARGET, 1).shortCode();
        assertInstanceOf(Redirect.Found.class, links.redirect(code));
        assertEquals(Redirect.Unavailable.GONE, links.redirect(code));

        links.setLimit(code, 2);

        assertEquals(1, links.info(code).clickCount());
        assertEquals(ShortLink.Status.ACTIVE, links.statusOf(links.info(code)));
        assertInstanceOf(Redirect.Found.class, links.redirect(code));
        assertEquals(Redirect.Unavailable.GONE, links.redirect(code));
        assertEquals(List.of(1, 2), app.notifications().list(false).stream().map(Notification::limitAtEvent).toList());
    }

    @Test
    void limitCannotMoveBelowCountAndSettingItEqualCreatesOneEvent() {
        String code = links.shorten(TARGET, 4).shortCode();
        links.redirect(code);
        links.redirect(code);

        assertThrows(UserException.class, () -> links.setLimit(code, 1));
        assertEquals(4, links.info(code).clickLimit());
        links.setLimit(code, 2);
        links.setLimit(code, 2);

        assertEquals(Redirect.Unavailable.GONE, links.redirect(code));
        assertEquals(2, links.info(code).clickCount());
        List<Notification> items = app.notifications().list(false);
        assertEquals(1, items.size());
        assertEquals(Notification.Type.CLICK_LIMIT_REACHED, items.getFirst().type());
        assertEquals(2, items.getFirst().limitAtEvent());
    }

    @Test
    void setUrlKeepsShortCodeCountExpiryAndOwnership() {
        ShortLink original = links.shorten(TARGET, 5);
        String code = original.shortCode();
        links.redirect(code);
        String replacement = "http://example.net/next?value=%2B#more";

        links.setUrl(code, replacement);
        assertThrows(UserException.class, () -> links.setUrl(code, "javascript:alert(1)"));

        ShortLink saved = links.info(code);
        assertEquals(original.shortCode(), saved.shortCode());
        assertEquals(original.ownerId(), saved.ownerId());
        assertEquals(original.createdAt(), saved.createdAt());
        assertEquals(original.expiresAt(), saved.expiresAt());
        assertEquals(original.clickLimit(), saved.clickLimit());
        assertEquals(1, saved.clickCount());
        Redirect.Found redirect = assertInstanceOf(Redirect.Found.class, links.redirect(code));
        assertEquals(replacement, redirect.target().uri().toString());
    }

    @Test
    void foreignAndMissingCodesHaveSameFailureForManagement() {
        ShortLink mine = links.shorten(TARGET, 1);
        app.auth().logout();
        app.signInNew("bob");

        String missingError = assertThrows(UserException.class, () -> links.info("Missing9")).getMessage();
        assertEquals(missingError, assertThrows(UserException.class, () -> links.info(mine.shortCode())).getMessage());
        assertEquals(missingError, assertThrows(UserException.class,
                () -> links.setLimit(mine.shortCode(), 2)).getMessage());
        assertEquals(missingError, assertThrows(UserException.class,
                () -> links.setUrl(mine.shortCode(), "https://example.net")).getMessage());
        assertEquals(missingError, assertThrows(UserException.class,
                () -> links.delete(mine.shortCode())).getMessage());
        assertEquals(mine, app.linkRepository().findOwned(mine.ownerId(), mine.shortCode()).orElseThrow());
    }

    @Test
    void logoutPreventsManagementAndLeavesAnonymousRedirectAvailable() {
        String code = links.shorten(TARGET, 2).shortCode();
        app.auth().logout();

        assertThrows(UserException.class, () -> links.shorten(TARGET, 1));
        assertThrows(UserException.class, links::list);
        assertThrows(UserException.class, () -> links.info(code));
        assertThrows(UserException.class, () -> links.setLimit(code, 1));
        assertThrows(UserException.class, () -> links.delete(code));
        assertThrows(UserException.class, () -> app.notifications().list(false));
        assertInstanceOf(Redirect.Found.class, links.redirect(code));
    }

    @Test
    void ownerCanDeleteOwnLinkAndKeepItsNotifications() {
        ShortLink mine = links.shorten(TARGET, 1);
        links.redirect(mine.shortCode());
        links.delete(mine.shortCode());

        assertTrue(links.list().isEmpty());
        assertTrue(app.linkRepository().findOwned(mine.ownerId(), mine.shortCode()).isEmpty());
        assertThrows(UserException.class, () -> links.delete(mine.shortCode()));
        assertEquals(Redirect.Unavailable.GONE, links.redirect(mine.shortCode()));
        assertEquals(mine.shortCode(), app.notifications().list(false).getFirst().shortCode());
    }

    @Test
    void validityEndsExactlyAtExpiresAtEvenBeforeCleanup() {
        ShortLink link = links.shorten(TARGET, 3);
        String code = link.shortCode();
        clock.set(link.expiresAt().minusNanos(1));
        assertInstanceOf(Redirect.Found.class, links.redirect(code));

        clock.set(link.expiresAt());
        assertEquals(Redirect.Unavailable.GONE, links.redirect(code));
        assertEquals(1, links.info(code).clickCount());
        assertEquals(ShortLink.Status.EXPIRED, links.statusOf(links.info(code)));
        assertTrue(links.list().isEmpty());
        assertThrows(UserException.class, () -> links.setLimit(code, 5));
        assertThrows(UserException.class, () -> links.setUrl(code, "http://example.net"));
        assertThrows(UserException.class, () -> links.delete(code));
    }

    @Test
    void cleanupDeletesOnlyExpiredLinksAndPersistsOneNotification() {
        ShortLink expired = links.shorten(TARGET, 3);
        clock.set(START.plusSeconds(1));
        ShortLink stillActive = links.shorten(TARGET, 3);
        clock.set(expired.expiresAt());

        assertEquals(1, app.linkRepository().deleteExpired());
        assertEquals(0, app.linkRepository().deleteExpired());

        assertTrue(app.linkRepository().findOwned(expired.ownerId(), expired.shortCode()).isEmpty());
        assertEquals(List.of(stillActive), links.list());
        assertEquals(Redirect.Unavailable.GONE, links.redirect(expired.shortCode()));
        List<Notification> items = app.notifications().list(true);
        assertEquals(1, items.size());
        assertEquals(expired.shortCode(), items.getFirst().shortCode());
        assertEquals(Notification.Type.LINK_EXPIRED, items.getFirst().type());
    }

    @Test
    void notificationsCanOnlyBeReadOrMarkedByTheirOwner() {
        String code = links.shorten(TARGET, 1).shortCode();
        links.redirect(code);
        long id = app.notifications().list(true).getFirst().id();
        app.auth().logout();
        app.signInNew("bob");

        assertTrue(app.notifications().list(false).isEmpty());
        app.notifications().markRead(List.of(id));

        app.auth().logout();
        app.auth().login("alice", TestApplication.PASSWORD.toCharArray());
        assertEquals(1, app.notifications().list(true).size());
        app.notifications().markRead(List.of(id));
        assertTrue(app.notifications().list(true).isEmpty());
        assertFalse(app.notifications().list(false).isEmpty());
        assertEquals(START, app.notifications().list(false).getFirst().readAt());
    }

    @Test
    void restartingPreservesLiveLinksCountsAccountsAndNotifications() {
        ShortLink expired = links.shorten(TARGET, 1);
        links.redirect(expired.shortCode());
        clock.set(START.plusSeconds(1));
        ShortLink live = links.shorten(TARGET, 4);
        links.redirect(live.shortCode());
        String savedUuid = app.auth().requireAccount().id().toString();

        clock.set(expired.expiresAt());
        TestApplication reopened = TestApplication.open(app.config(), clock);
        try (CleanupService cleanup = new CleanupService(reopened.linkRepository(), Duration.ofHours(1))) {
            cleanup.start();
        }
        reopened.auth().login("alice", TestApplication.PASSWORD.toCharArray());

        assertEquals(savedUuid, reopened.auth().requireAccount().id().toString());
        assertEquals(1, reopened.links().info(live.shortCode()).clickCount());
        assertEquals(live.expiresAt(), reopened.links().info(live.shortCode()).expiresAt());
        assertEquals(Redirect.Unavailable.GONE, reopened.links().redirect(expired.shortCode()));
        assertTrue(reopened.linkRepository().findOwned(expired.ownerId(), expired.shortCode()).isEmpty());
        assertEquals(List.of(Notification.Type.CLICK_LIMIT_REACHED, Notification.Type.LINK_EXPIRED),
                reopened.notifications().list(true).stream().map(Notification::type).toList());
    }
}
