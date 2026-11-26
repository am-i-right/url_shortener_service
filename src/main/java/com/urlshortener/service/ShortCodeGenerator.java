package com.urlshortener.service;

import com.urlshortener.model.ShortLink;
import java.security.SecureRandom;
import java.util.function.Supplier;

public final class ShortCodeGenerator implements Supplier<String> {
    private static final String ALPHABET = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
    private final SecureRandom random = new SecureRandom();
    private final int length;

    public ShortCodeGenerator(int length) {
        if (length < ShortLink.MIN_CODE_LENGTH || length > ShortLink.MAX_CODE_LENGTH) {
            throw new IllegalArgumentException("Недопустимая длина короткого кода.");
        }
        this.length = length;
    }

    @Override
    public String get() {
        StringBuilder code = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            code.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
        }
        return code.toString();
    }
}
