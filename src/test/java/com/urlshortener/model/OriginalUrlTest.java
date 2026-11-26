package com.urlshortener.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class OriginalUrlTest {
    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "relative/path", "ftp://example.com", "file:///tmp/example", "javascript:alert(1)",
            "https://", "https:example.com", "https://alice:secret@example.com", "https://example.com:65536",
            "https://example.com/with space", "https://example.com/\r\nline", "https://example.com/\u007F"})
    void rejectsInvalidOrUnsupportedUrls(String input) {
        assertThrows(IllegalArgumentException.class, () -> OriginalUrl.parse(input));
    }

    @Test
    void acceptsHttpAndPreservesEncodedPathQueryAndFragment() {
        String input = "HTTP://[::1]:81/a%2Fb?search=a%20b&x=%2B#x%20y";

        assertEquals(input, OriginalUrl.parse(input).uri().toASCIIString());
    }

    @Test
    void emitsAnAsciiHeaderForUnicodePathAndQuery() {
        OriginalUrl url = OriginalUrl.parse("https://example.com/я?q=ё#ю");

        assertEquals("https://example.com/%D1%8F?q=%D1%91#%D1%8E", url.uri().toASCIIString());
    }

    @Test
    void rejectsUrlsOverMaximumLength() {
        String input = "https://example.com/" + "a".repeat(2048);

        assertThrows(IllegalArgumentException.class, () -> OriginalUrl.parse(input));
    }
}
