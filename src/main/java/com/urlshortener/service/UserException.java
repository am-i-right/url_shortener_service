package com.urlshortener.service;

public final class UserException extends RuntimeException {
    public UserException(String message) {
        super(message);
    }
}
