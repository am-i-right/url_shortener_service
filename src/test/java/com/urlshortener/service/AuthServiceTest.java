package com.urlshortener.service;

import static com.urlshortener.TestApplication.PASSWORD;
import static com.urlshortener.TestApplication.START;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.urlshortener.TestApplication;
import com.urlshortener.model.User;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class AuthServiceTest {
    @TempDir
    Path temp;

    private TestApplication app;
    private AuthService auth;

    @BeforeEach
    void setUp() {
        app = TestApplication.open(temp.resolve("accounts.db"), Clock.fixed(START, ZoneOffset.UTC));
        auth = app.auth();
    }

    @Test
    void registrationAssignsDifferentUuidsAndDoesNotSignIn() {
        auth.register("alice", PASSWORD.toCharArray());
        auth.register("bob", PASSWORD.toCharArray());

        User alice = app.users().findByLogin("alice").orElseThrow();
        User bob = app.users().findByLogin("bob").orElseThrow();
        assertEquals(START, alice.createdAt());
        assertNotEquals(alice.id(), bob.id());
        assertEquals(4, alice.id().version());
        assertTrue(auth.currentAccount().isEmpty());
    }

    @Test
    void normalizedDuplicateLoginIsRejectedByStorage() {
        auth.register(" alice ", PASSWORD.toCharArray());
        UUID firstId = app.users().findByLogin("alice").orElseThrow().id();

        UserException duplicate = assertThrows(UserException.class,
                () -> auth.register("alice", "another-fixture".toCharArray()));

        assertEquals("Пользователь с таким логином уже существует.", duplicate.getMessage());
        auth.login("alice", PASSWORD.toCharArray());
        assertEquals(firstId, auth.requireAccount().id());
    }

    @ParameterizedTest
    @ValueSource(strings = {PASSWORD, "valid123", "🔐🔐🔐🔐🔐🔐🔐🔐"})
    void correctCredentialsOpenSession(String password) {
        auth.register("alice", password.toCharArray());
        auth.login(" alice ", password.toCharArray());

        assertEquals("alice", auth.requireAccount().login());
        assertEquals(app.users().findByLogin("alice").orElseThrow().id(), auth.requireAccount().id());
    }

    @Test
    void incorrectPasswordAndUnknownLoginHaveSameResult() {
        auth.register("alice", PASSWORD.toCharArray());
        UserException wrongPassword = assertThrows(UserException.class,
                () -> auth.login("alice", "wrong-fixture".toCharArray()));
        UserException unknown = assertThrows(UserException.class,
                () -> auth.login("unknown", PASSWORD.toCharArray()));

        assertEquals(wrongPassword.getMessage(), unknown.getMessage());
        assertTrue(auth.currentAccount().isEmpty());
    }

    @Test
    void credentialsAreSaltedAndNeverStoredAsPlainText() {
        auth.register("alice", PASSWORD.toCharArray());
        auth.register("bob", PASSWORD.toCharArray());
        User alice = app.users().findByLogin("alice").orElseThrow();
        User bob = app.users().findByLogin("bob").orElseThrow();

        assertEquals(600_000, alice.hashIterations());
        assertEquals(32, alice.passwordHash().length);
        assertEquals(16, alice.passwordSalt().length);
        assertFalse(Arrays.equals(PASSWORD.getBytes(StandardCharsets.UTF_8), alice.passwordHash()));
        assertFalse(Arrays.equals(alice.passwordSalt(), bob.passwordSalt()));
        assertFalse(Arrays.equals(alice.passwordHash(), bob.passwordHash()));
    }

    @Test
    void repeatLoginIsRejectedWithoutChangingSession() {
        auth.register("bob", PASSWORD.toCharArray());
        app.signInNew("alice");

        assertThrows(UserException.class, () -> auth.login("bob", PASSWORD.toCharArray()));
        assertEquals("alice", auth.requireAccount().login());
    }

    @Test
    void registrationDuringActiveSessionLeavesAccountUnchanged() {
        app.signInNew("alice");
        AuthService.Account account = auth.requireAccount();

        UserException error = assertThrows(UserException.class, () -> auth.register("bob", PASSWORD.toCharArray()));

        assertTrue(error.getMessage().contains("logout"));
        assertEquals(account, auth.requireAccount());
        assertTrue(app.users().findByLogin("bob").isEmpty());

        auth.logout();
        auth.register("bob", PASSWORD.toCharArray());
        assertTrue(app.users().findByLogin("bob").isPresent());
        assertTrue(auth.currentAccount().isEmpty());
    }

    @Test
    void logoutRemovesAccessAndLeavesAccountAvailable() {
        app.signInNew("alice");
        UUID id = auth.requireAccount().id();

        auth.logout();

        assertThrows(UserException.class, auth::requireAccount);
        auth.login("alice", PASSWORD.toCharArray());
        assertEquals(id, auth.requireAccount().id());
    }

    @Test
    void credentialsAndUuidSurviveReopeningDatabase() {
        app.signInNew("alice");
        AuthService restarted = TestApplication.open(app.config(), app.clock()).auth();
        assertTrue(restarted.currentAccount().isEmpty());

        restarted.login("alice", PASSWORD.toCharArray());
        assertEquals(auth.requireAccount(), restarted.requireAccount());
    }

    @Test
    void rejectsShortPasswordAndBlankLoginBeforeSaving() {
        assertThrows(UserException.class, () -> auth.register("alice", "short".toCharArray()));
        assertThrows(UserException.class, () -> auth.register("alice", "🔐".repeat(7).toCharArray()));
        assertThrows(UserException.class, () -> auth.register("  ", PASSWORD.toCharArray()));
        assertTrue(app.users().findByLogin("alice").isEmpty());
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"        ", "\t\n\r \u00A0\u2003\u202F\u0085"})
    void rejectsEmptyAndWhitespaceOnlyPasswordsBeforeSaving(String password) {
        char[] entered = password == null ? null : password.toCharArray();

        UserException error = assertThrows(UserException.class, () -> auth.register("alice", entered));

        assertTrue(error.getMessage().contains("непробельный"));
        assertTrue(app.users().findByLogin("alice").isEmpty());
    }

    @Test
    void leadingAndTrailingPasswordSpacesRemainSignificant() {
        auth.register("alice", "  valid123  ".toCharArray());

        assertThrows(UserException.class, () -> auth.login("alice", "valid123".toCharArray()));
        auth.login("alice", "  valid123  ".toCharArray());

        assertEquals("alice", auth.requireAccount().login());
    }
}
