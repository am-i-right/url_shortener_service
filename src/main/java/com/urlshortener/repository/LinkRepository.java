package com.urlshortener.repository;

import com.urlshortener.model.OriginalUrl;
import com.urlshortener.model.Redirect;
import com.urlshortener.model.ShortLink;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface LinkRepository {
    // False means the generated code was already issued.
    boolean insert(ShortLink link);

    List<ShortLink> findCurrentByOwner(UUID ownerId);

    Optional<ShortLink> findOwned(UUID ownerId, String code);

    LimitUpdate updateLimit(UUID ownerId, String code, int newLimit);

    boolean updateUrl(UUID ownerId, String code, OriginalUrl newUrl);

    boolean deleteOwned(UUID ownerId, String code);

    Redirect consumeClick(String code);

    int deleteExpired();

    enum LimitUpdate {
        UPDATED,
        UNAVAILABLE,
        BELOW_CLICK_COUNT
    }
}
