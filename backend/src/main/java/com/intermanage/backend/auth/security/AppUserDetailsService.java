package com.intermanage.backend.auth.security;

import java.util.List;
import java.util.Optional;

import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.auth.repository.AppUserRepository;

@Service
public class AppUserDetailsService implements UserDetailsService {

    private final AppUserRepository users;

    public AppUserDetailsService(AppUserRepository users) {
        this.users = users;
    }

    @Override
    @Transactional(readOnly = true)
    public AppUserPrincipal loadUserByUsername(String username) {
        // Najpierw login, a gdy żadne konto go nie ma i wpisano adres e-mail - konto z tym mailem (tylko gdy jest
        // jedno, żeby nie zgadywać). Konto czekające na aktywację nie ma hasła - logowanie hasłem nie jest możliwe.
        return users.findWithRoleByUsername(AppUser.normalizeUsername(username))
                .or(() -> byEmail(username))
                .filter(user -> !user.isPendingActivation())
                .map(AppUserPrincipal::from)
                .orElseThrow(() -> new UsernameNotFoundException("Nie znaleziono użytkownika"));
    }

    private Optional<AppUser> byEmail(String login) {
        if (!login.contains("@")) {
            return Optional.empty();
        }
        List<AppUser> matches = users.findWithRoleByEmail(AppUser.normalizeEmail(login));
        return matches.size() == 1 ? Optional.of(matches.getFirst()) : Optional.empty();
    }
}
