package com.intermanage.backend.auth.component;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

import org.springframework.stereotype.Component;

import com.intermanage.backend.auth.service.AccountMailer;
import com.intermanage.backend.mail.component.MailContent;
import com.intermanage.backend.mail.component.MailContent.Detail;
import com.intermanage.backend.mail.entity.MailKind;
import com.intermanage.backend.mail.service.MailService;

/** Maile o koncie przez kolejkę maili ({@link MailService}). */
@Component
public class EmailAccountMailer implements AccountMailer {

    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("dd.MM.yyyy, HH:mm")
            .withZone(ZoneId.of("Europe/Warsaw"));

    private final MailService mail;

    public EmailAccountMailer(MailService mail) {
        this.mail = mail;
    }

    @Override
    public void sendActivationLink(String email, String displayName, String username, String activationLink,
            Instant expiresAt) {
        MailContent content = new MailContent()
                .heading("Zaproszenie do retilo")
                .paragraph("Dzień dobry, " + displayName + ".")
                .paragraph("Masz nowe konto w retilo, aplikacji do pracy w sklepie. Aktywuj je i ustaw "
                        + "własne hasło.")
                .button("Aktywuj konto", activationLink)
                .details(new Detail("Login", username), new Detail("Link ważny do", DATE_TIME.format(expiresAt)))
                .note("Link działa tylko raz. Gdy wygaśnie, poproś właściciela o nowy. Jeśli nie spodziewasz się "
                        + "tego zaproszenia, zignoruj tę wiadomość.");
        mail.queue(MailKind.ACCOUNT_ACTIVATION, email, displayName, "Zaproszenie do retilo", content);
    }

    @Override
    public void sendPasswordResetLink(String email, String displayName, String username, String resetLink,
            Instant expiresAt) {
        MailContent content = new MailContent()
                .heading("Nowe hasło do retilo")
                .paragraph("Dzień dobry, " + displayName + ".")
                .paragraph("Ktoś poprosił o ustawienie nowego hasła do Twojego konta w retilo. Jeśli to Ty, "
                        + "kliknij przycisk i wpisz nowe hasło.")
                .button("Ustaw nowe hasło", resetLink)
                .details(new Detail("Login", username), new Detail("Link ważny do", DATE_TIME.format(expiresAt)))
                .note("Link działa raz. Jeśli to nie Ty prosiłeś o nowe hasło, zignoruj tę wiadomość: "
                        + "dotychczasowe hasło dalej działa.");
        mail.queue(MailKind.PASSWORD_RESET, email, displayName, "Nowe hasło do retilo", content);
    }

    @Override
    public void sendTwoFactorCode(String email, String displayName, String code, boolean setup, Instant expiresAt) {
        String subject = setup ? "Kod do włączenia weryfikacji w retilo" : "Kod logowania do retilo: " + code;
        MailContent content = new MailContent()
                .heading(setup ? "Potwierdź adres e-mail" : "Kod logowania")
                .paragraph("Dzień dobry, " + displayName + ".")
                .paragraph(setup
                        ? "Wpisz ten kod w retilo (Moje konto), żeby przy każdym logowaniu dostawać kod na ten adres."
                        : "Wpisz ten kod na ekranie logowania retilo.")
                .details(new Detail("Kod", code), new Detail("Ważny do", DATE_TIME.format(expiresAt)))
                .note(setup
                        ? "Jeśli to nie Ty włączasz weryfikację, zignoruj tę wiadomość."
                        : "Jeśli to nie Ty się logujesz, ktoś zna Twoje hasło: zmień je w Moim koncie.");
        mail.queue(MailKind.TWO_FACTOR_CODE, email, displayName, subject, content);
    }
}
