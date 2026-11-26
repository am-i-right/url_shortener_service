package com.urlshortener.service;

import com.urlshortener.model.User;
import com.urlshortener.repository.UserRepository;
import java.nio.CharBuffer;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.Arrays;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

public final class AuthService {
    private static final String INVALID_CREDENTIALS = "Неверный логин или пароль.";
    private static final int MAX_LOGIN_LENGTH = 64;
    private static final int MIN_PASSWORD_LENGTH = 8;
    private static final Pattern BLANK_PASSWORD = Pattern.compile("\\s*", Pattern.UNICODE_CHARACTER_CLASS);

    private final UserRepository users;
    private final Clock clock;
    private final PasswordHasher passwords = new PasswordHasher();
    private final byte[] unknownUserSalt = passwords.newSalt();
    private Account current;

    public AuthService(UserRepository users, Clock clock) {
        this.users = users;
        this.clock = clock;
    }

    public void register(String login, char[] password) {
        requireRegistrationAllowed();
        String normalized = login.strip();
        if (normalized.isEmpty() || normalized.length() > MAX_LOGIN_LENGTH
                || normalized.chars().anyMatch(Character::isISOControl)) {
            throw new UserException("Логин должен содержать от 1 до 64 символов без управляющих знаков.");
        }
        if (password == null || BLANK_PASSWORD.matcher(CharBuffer.wrap(password)).matches()) {
            throw new UserException("Пароль должен содержать хотя бы один непробельный символ.");
        }
        if (Character.codePointCount(password, 0, password.length) < MIN_PASSWORD_LENGTH) {
            throw new UserException("Пароль должен содержать минимум 8 символов.");
        }

        byte[] salt = passwords.newSalt();
        byte[] hash = passwords.hash(password, salt, PasswordHasher.ITERATIONS);
        User user = new User(UUID.randomUUID(), normalized, hash, salt, PasswordHasher.ITERATIONS, clock.instant());
        Arrays.fill(hash, (byte) 0);
        if (!users.insert(user)) {
            throw new UserException("Пользователь с таким логином уже существует.");
        }
    }

    public void requireRegistrationAllowed() {
        if (current != null) {
            throw new UserException("Для регистрации сначала выйдите из текущей учётной записи командой logout.");
        }
    }

    public void login(String login, char[] password) {
        if (current != null) {
            throw new UserException("Сначала выйдите из текущей учётной записи.");
        }
        User user = users.findByLogin(login.strip()).orElse(null);
        int iterations = user == null ? PasswordHasher.ITERATIONS : user.hashIterations();
        byte[] salt = user == null ? unknownUserSalt : user.passwordSalt();
        byte[] actualHash = passwords.hash(password, salt, iterations);
        boolean valid = user != null && MessageDigest.isEqual(user.passwordHash(), actualHash);
        Arrays.fill(actualHash, (byte) 0);
        if (!valid) {
            throw new UserException(INVALID_CREDENTIALS);
        }
        current = new Account(user.id(), user.login());
    }

    public void logout() {
        requireAccount();
        current = null;
    }

    public Optional<Account> currentAccount() {
        return Optional.ofNullable(current);
    }

    public Account requireAccount() {
        if (current == null) {
            throw new UserException("Сначала войдите в учётную запись командой login.");
        }
        return current;
    }

    public record Account(UUID id, String login) {
    }
}
