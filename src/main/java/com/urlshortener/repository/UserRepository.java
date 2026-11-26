package com.urlshortener.repository;

import com.urlshortener.model.User;
import java.util.Optional;

public interface UserRepository {
    boolean insert(User user);

    Optional<User> findByLogin(String login);
}
