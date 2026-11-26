package com.urlshortener.repository;

public final class StorageException extends RuntimeException {
    public StorageException(String message, Exception cause) {
        super(message, cause);
    }
}
