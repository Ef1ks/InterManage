package com.intermanage.backend.auth.service;

import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.auth.dto.UserLayoutResponse;
import com.intermanage.backend.auth.entity.UserLayout;
import com.intermanage.backend.auth.mapper.UserLayoutMapper;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.auth.repository.UserLayoutRepository;
import com.intermanage.backend.common.exception.ApiException;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Układy ekranów zapisane dla konta (jedno konto widzi i zmienia tylko swoje). Serwer sprawdza tylko, że treść to obiekt
 * JSON; budowę układu zna front, który nieznane albo stare pola pomija.
 */
@Service
public class UserLayoutService {

    /** Klucz ekranu, np. {@code data-entry}; ten sam warunek jest w bazie. */
    private static final Pattern KEY = Pattern.compile("[a-z0-9-]{1,40}");

    private final UserLayoutRepository layouts;
    private final AppUserRepository users;
    private final UserLayoutMapper mapper;
    private final JsonMapper json;

    public UserLayoutService(UserLayoutRepository layouts, AppUserRepository users, UserLayoutMapper mapper, JsonMapper json) {
        this.layouts = layouts;
        this.users = users;
        this.mapper = mapper;
        this.json = json;
    }

    @Transactional(readOnly = true)
    public UserLayoutResponse get(UUID userId, String key) {
        checkKey(key);
        return layouts.findOfUser(userId, key)
                .map(mapper::toResponse)
                .orElseGet(() -> new UserLayoutResponse(key, null, null));
    }

    @Transactional
    public UserLayoutResponse save(UUID userId, String key, String data) {
        checkKey(key);
        if (data != null)
            checkJson(data);
        UserLayout layout = layouts.findOfUser(userId, key)
                .orElseGet(() -> layouts.save(new UserLayout(users.getReferenceById(userId), key)));
        layout.change(data);
        return mapper.toResponse(layout);
    }

    private static void checkKey(String key) {
        if (key == null || !KEY.matcher(key).matches())
            throw ApiException.badRequest("Nieznany ekran układu");
    }

    private void checkJson(String data) {
        JsonNode node;
        try {
            node = json.readTree(data);
        } catch (JacksonException e) {
            throw ApiException.badRequest("Układ nie jest poprawnym JSON-em");
        }
        if (node == null || !node.isObject())
            throw ApiException.badRequest("Układ nie jest poprawnym JSON-em");
    }
}
