import type { ReactNode } from 'react'
import { Link } from 'react-router'

import { RetiloLogo } from '@/components/RetiloLogo'

const CONTACT_EMAIL = 'kontakt@retilo.app'
const EFFECTIVE_DATE = '17 grudnia 2026 r.'

/**
 * Polityka prywatności retilo (przeglądarka, aplikacja mobilna, kiosk). Strona publiczna, bez logowania, bo jej adres
 * podajemy w Sklepie Play. Zmiana treści = nowa data `EFFECTIVE_DATE`.
 */
export function PrivacyPolicyPage() {
  return (
    <div className="min-h-dvh bg-background">
      <header className="border-b border-border/60">
        <div className="mx-auto flex max-w-3xl items-center px-5 py-4 sm:px-8">
          <Link to="/" aria-label="retilo, strona główna">
            <RetiloLogo className="h-7 w-auto" />
          </Link>
        </div>
      </header>

      <main className="mx-auto max-w-3xl px-5 py-10 sm:px-8 sm:py-14">
        <h1 className="text-3xl font-semibold tracking-tight text-balance sm:text-4xl">Polityka prywatności</h1>
        <p className="mt-3 text-sm text-muted-foreground">Obowiązuje od {EFFECTIVE_DATE}</p>

        <div className="mt-8 grid gap-4 text-[0.9375rem] leading-relaxed text-pretty">
          <p>
            retilo to system do codziennej pracy w sklepie: aplikacja w przeglądarce (retilo.app), aplikacja mobilna
            retilo na Androida i iOS oraz aplikacja kiosku przy wejściu do sklepu. Korzystają z niego pracownicy i
            współpracownicy sklepów, które go używają. Konto zakłada sklep, nie da się go założyć samemu.
          </p>
          <p>Poniżej opisujemy, jakie dane osobowe przetwarzamy, po co, komu je powierzamy i jakie masz prawa.</p>
        </div>

        <Section title="1. Kto odpowiada za Twoje dane">
          <p>
            Administratorem danych osobowych pracowników jest <strong>pracodawca</strong>, czyli firma prowadząca sklep,
            w którym masz konto. To on decyduje, kto dostaje konto, i odpowiada za dane kadrowe, grafik i czas pracy.
          </p>
          <p>
            Dostawcą retilo jest Kacper Prusik (osoba prywatna). Przetwarzamy dane w imieniu sklepu, na podstawie umowy
            powierzenia przetwarzania danych (art. 28 RODO), i tylko w zakresie potrzebnym do działania systemu.
          </p>
          <p>
            W sprawach danych osobowych możesz pisać na adres <strong>{CONTACT_EMAIL}</strong>. Sprawy kadrowe (np.
            sprostowanie godzin pracy) najszybciej załatwisz u przełożonego w sklepie.
          </p>
        </Section>

        <Section title="2. Jakie dane przetwarzamy">
          <List>
            <li>
              <strong>Dane konta:</strong> imię i nazwisko, login, adres e-mail, sklepy i uprawnienia, zdjęcie profilowe
              (jeśli je dodasz). Hasło przechowujemy tylko w postaci skrótu, którego nie da się odwrócić.
            </li>
            <li>
              <strong>Logowanie dwuetapowe:</strong> klucz do aplikacji uwierzytelniającej albo jednorazowe kody
              wysyłane e-mailem, jeśli konto ma tę ochronę włączoną.
            </li>
            <li>
              <strong>Czas pracy:</strong> odbicia kartą w kiosku (godzina i sklep), grafik, wnioski (np. o urlop albo
              wyjaśnienie różnicy w czasie pracy) i zgłoszenia zwolnienia lekarskiego. Przy zwolnieniu zapisujemy tylko
              daty, bez rozpoznania choroby.
            </li>
            <li>
              <strong>Treści, które dodajesz:</strong> wiadomości w czacie, zdjęcia (dokumentów dostawy, palet, etykiet,
              zdjęcia w czacie i w pytaniach do asystenta), zgłoszenia i wpisy w narzędziach sklepu. Przy wpisach
              zapisujemy, kto i kiedy je dodał lub zmienił.
            </li>
            <li>
              <strong>Dane techniczne:</strong> adres IP, data i godzina połączeń, rodzaj przeglądarki lub urządzenia,
              historia logowań oraz identyfikator do powiadomień push w telefonie.
            </li>
          </List>
          <p>
            Nie zbieramy lokalizacji, kontaktów ani nagrań dźwięku. W retilo nie ma reklam, narzędzi analitycznych ani
            śledzenia między aplikacjami. Nie sprzedajemy danych i nie udostępniamy ich w celach marketingowych.
          </p>
        </Section>

        <Section title="3. Uprawnienia aplikacji mobilnej i kiosku">
          <List>
            <li>
              <strong>Aparat:</strong> do skanowania kodów kreskowych (obrazu z aparatu nie zapisujemy ani nie wysyłamy)
              i do zdjęć, które sam robisz, np. dokumentu dostawy. Zdjęcie trafia na serwer dopiero po jego zrobieniu i
              zatwierdzeniu.
            </li>
            <li>
              <strong>Zdjęcia z galerii:</strong> tylko te, które sam wybierzesz, np. do wysłania w czacie.
            </li>
            <li>
              <strong>Powiadomienia:</strong> o wnioskach, różnicach w czasie pracy i wiadomościach. Możesz je wyłączyć
              w ustawieniach telefonu.
            </li>
            <li>
              <strong>NFC (tylko kiosk):</strong> do odczytu karty pracownika przy odbiciu wejścia i wyjścia.
            </li>
          </List>
          <p>
            Aplikacja mobilna przechowuje w telefonie tylko token logowania (w zaszyfrowanym magazynie systemu) i
            ustawienia. Po wylogowaniu token jest usuwany.
          </p>
        </Section>

        <Section title="4. Po co przetwarzamy dane i na jakiej podstawie">
          <List>
            <li>
              Prowadzenie konta i działanie narzędzi sklepu: art. 6 ust. 1 lit. b i f RODO (umowa z pracodawcą i jego
              uzasadniony interes w organizacji pracy sklepu).
            </li>
            <li>Ewidencja czasu pracy i grafik: art. 6 ust. 1 lit. c RODO w związku z art. 149 Kodeksu pracy.</li>
            <li>Zgłoszenia zwolnień lekarskich: art. 9 ust. 2 lit. b RODO.</li>
            <li>
              Bezpieczeństwo systemu (historia logowań, wykrywanie nadużyć, kopie zapasowe): art. 6 ust. 1 lit. f RODO.
            </li>
            <li>
              Odczyt zdjęć dokumentów i etykiet oraz asystent AI: art. 6 ust. 1 lit. f RODO (szybsze przyjmowanie dostaw
              i wprowadzanie danych). Wynik odczytu zawsze może poprawić człowiek.
            </li>
          </List>
        </Section>

        <Section title="5. Komu powierzamy dane">
          <p>
            Dane przechowujemy na serwerach w Polsce. Korzystamy też z usług podmiotów, które przetwarzają dane na nasze
            polecenie:
          </p>
          <List>
            <li>
              <strong>Cloudflare, Inc.:</strong> bezpieczne połączenie z serwerem i ochrona przed atakami.
            </li>
            <li>
              <strong>Google (Gemini API):</strong> odczyt zdjęć dokumentów i etykiet oraz odpowiedzi asystenta AI.
              Korzystamy z płatnej wersji usługi, w której Google nie używa przesłanych danych do trenowania modeli.
            </li>
            <li>
              <strong>Expo (650 Industries, Inc.), Google (Firebase Cloud Messaging) i Apple:</strong> dostarczanie
              powiadomień push do telefonu.
            </li>
            <li>
              <strong>Brevo (Sendinblue SAS, Francja):</strong> wysyłka wiadomości systemowych, np. linku do ustawienia
              hasła.
            </li>
          </List>
          <p>
            Cloudflare, Google, Expo i Apple mają siedzibę w USA. Przekazanie danych poza Europejski Obszar Gospodarczy
            odbywa się na podstawie decyzji Komisji Europejskiej o odpowiednim stopniu ochrony (EU-U.S. Data Privacy
            Framework) albo standardowych klauzul umownych.
          </p>
          <p>Dane możemy też przekazać organom państwa, gdy wymaga tego przepis prawa.</p>
        </Section>

        <Section title="6. Jak długo przechowujemy dane">
          <List>
            <li>
              Dane konta, wpisy i zdjęcia: do czasu, gdy Ty albo sklep poprosicie o ich usunięcie. Zamknięcie konta w
              sklepie blokuje logowanie, ale samo nie usuwa danych.
            </li>
            <li>
              Czas pracy, grafik, wnioski i zwolnienia: co najmniej przez okres, w którym pracodawca musi przechowywać
              dokumentację pracowniczą (zwykle 10 lat od końca zatrudnienia). Wcześniej nie usuniemy ich nawet na
              prośbę.
            </li>
            <li>Historia połączeń z serwerem: 30 dni. Historia logowań: 1 rok. Starsze wpisy usuwają się same.</li>
          </List>
        </Section>

        <Section title="7. Twoje prawa">
          <p>Masz prawo:</p>
          <List>
            <li>dostępu do swoich danych i otrzymania ich kopii,</li>
            <li>sprostowania danych nieprawidłowych,</li>
            <li>usunięcia danych, gdy nie ma już podstawy do ich przechowywania,</li>
            <li>ograniczenia przetwarzania i przenoszenia danych,</li>
            <li>sprzeciwu wobec przetwarzania opartego na uzasadnionym interesie.</li>
          </List>
          <p>
            Aby usunąć konto albo skorzystać z tych praw, napisz na {CONTACT_EMAIL} albo zwróć się do przełożonego w
            sklepie. Danych, które pracodawca musi przechowywać z mocy prawa (np. ewidencji czasu pracy), nie usuniemy
            przed końcem wymaganego okresu.
          </p>
          <p>
            Możesz też złożyć skargę do Prezesa Urzędu Ochrony Danych Osobowych (ul. Stawki 2, 00-193 Warszawa,
            uodo.gov.pl).
          </p>
        </Section>

        <Section title="8. Bezpieczeństwo">
          <p>
            Połączenia z retilo są szyfrowane (HTTPS). Dostęp do danych sklepu mają tylko osoby z odpowiednimi
            uprawnieniami, a każde logowanie i zmiana są zapisywane. Konta mogą mieć logowanie dwuetapowe, a dane mają
            regularne kopie zapasowe.
          </p>
        </Section>

        <Section title="9. Zmiany polityki">
          <p>
            Gdy zmienimy sposób przetwarzania danych, zaktualizujemy tę stronę i datę na jej górze. O ważnych zmianach
            poinformujemy w aplikacji.
          </p>
        </Section>
      </main>
    </div>
  )
}

function Section({ title, children }: { title: string; children: ReactNode }) {
  return (
    <section className="mt-10">
      <h2 className="text-lg font-semibold tracking-tight">{title}</h2>
      <div className="mt-3 grid gap-3 text-[0.9375rem] leading-relaxed text-pretty">{children}</div>
    </section>
  )
}

function List({ children }: { children: ReactNode }) {
  return <ul className="grid list-disc gap-2 pl-5 marker:text-muted-foreground">{children}</ul>
}
