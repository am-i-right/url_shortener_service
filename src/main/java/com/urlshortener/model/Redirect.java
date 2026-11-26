package com.urlshortener.model;

public sealed interface Redirect {
    record Found(OriginalUrl target) implements Redirect {
    }

    enum Unavailable implements Redirect {
        UNKNOWN,
        GONE
    }
}
