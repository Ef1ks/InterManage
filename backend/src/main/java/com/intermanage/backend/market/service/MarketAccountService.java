package com.intermanage.backend.market.service;

import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.common.component.SecretCipher;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.market.component.MarketMacro;
import com.intermanage.backend.market.dto.MarketAccountRequest;
import com.intermanage.backend.market.entity.MarketAccount;
import com.intermanage.backend.market.repository.MarketAccountRepository;

/** Logowanie sklepu do programu kasowego Market: hasło jest w bazie zaszyfrowane i wychodzi tylko w treści makra. */
@Service
public class MarketAccountService {

    private final MarketAccountRepository accounts;
    private final AppUserRepository users;
    private final SecretCipher cipher;

    public MarketAccountService(MarketAccountRepository accounts, AppUserRepository users, SecretCipher cipher) {
        this.accounts = accounts;
        this.users = users;
        this.cipher = cipher;
    }

    @Transactional
    public void save(UUID storeId, MarketAccountRequest request, UUID userId) {
        String password = request.password() == null || request.password().isBlank() ? null : request.password();
        MarketAccount account = accounts.findById(storeId).orElseGet(() -> new MarketAccount(storeId));
        if (password == null && account.getPassword() == null) {
            throw ApiException.badRequest("Podaj hasło do Marketu");
        }
        if (password != null && !cipher.available()) {
            throw ApiException.conflict("Serwer nie ma klucza do szyfrowania haseł (APP_SECRET_KEY)");
        }
        account.update(request.login().strip(), password == null ? null : cipher.encrypt(password),
                users.getReferenceById(userId));
        accounts.save(account);
    }

    /** Treść makra z logowaniem, w chwili wysłania na komputer sklepu. */
    @Transactional(readOnly = true)
    public String signIn(UUID storeId, String macro) {
        MarketAccount account = accounts.findById(storeId)
                .orElseThrow(() -> ApiException.conflict("Sklep nie ma zapisanego logowania do Marketu"));
        return MarketMacro.signIn(macro, account.getLogin(), cipher.decrypt(account.getPassword()));
    }
}
