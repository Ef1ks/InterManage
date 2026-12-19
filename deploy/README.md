# Wdrożenie na produkcję (https://intermanage.pl)

```
push na main → GitHub Actions: testy → obrazy ghcr.io/ef1ks/intermanage-{backend,frontend}
             → Tailscale (subnet router na hoście pve) → SSH do LXC 192.168.33.113 → docker compose pull && up -d
internet → Cloudflare (HTTPS) → tunel cloudflared w LXC → nginx (web) → /api → backend → PostgreSQL (LXC 192.168.33.110)
```

## 0. PostgreSQL (osobny LXC 192.168.33.110)

Baza musi przyjmować połączenia z LXC aplikacji: `listen_addresses = '*'` (albo adres LXC) w `postgresql.conf` i w `pg_hba.conf`:

```
host  intermanage_prod  intermanage_prod  192.168.33.113/32  scram-sha-256
```

Produkcja ma własną bazę i użytkownika, oddzielnie od bazy, na której pracuje się lokalnie (lokalny `spring-boot:run` nie może migrować produkcji):

```sql
CREATE USER intermanage_prod WITH PASSWORD '...';
CREATE DATABASE intermanage_prod OWNER intermanage_prod;
```

Schemat zakłada i aktualizuje sam backend (Flyway przy starcie), wystarczy pusta baza.

Serwer nie ma otwartych portów na routerze: GitHub wchodzi przez Tailscale, użytkownicy przez Cloudflare Tunnel.

## 1. Kontener LXC w Proxmoxie

Stały adres `192.168.33.113/24`, DNS z hosta. Docker potrzebuje w Options → Features (albo w `/etc/pve/lxc/<ID>.conf`, kontener wyłączony):

```
features: nesting=1,keyctl=1
```

Tailscale'a w kontenerze nie instalujemy: GitHub dociera do niego przez subnet router na hoście `pve`.

## 2. W kontenerze

```bash
curl -fsSL https://get.docker.com | sh

adduser --disabled-password deploy
usermod -aG docker deploy
mkdir -p /opt/intermanage && chown deploy:deploy /opt/intermanage
```

Klucz do wdrożeń (wygeneruj u siebie, bez hasła):

```bash
ssh-keygen -t ed25519 -N "" -C github-deploy -f intermanage-deploy
```

`intermanage-deploy.pub` dopisz do `/home/deploy/.ssh/authorized_keys` (katalog 700, plik 600, właściciel `deploy`).

Plik `/opt/intermanage/.env` z wzoru [.env.example](.env.example), `chmod 600`. `JWT_SECRET` i `APP_SECRET_KEY` generuje się raz i już się ich nie zmienia.

## 3. Cloudflare

1. Domena `intermanage.pl` musi być w Cloudflare (nameservery u rejestratora wskazują na Cloudflare).
2. Zero Trust → Networks → Tunnels → Create a tunnel (Cloudflared) → skopiuj token do `TUNNEL_TOKEN` w `.env`.
3. W tunelu Public Hostname: `intermanage.pl` (opcjonalnie też `www`), Service `HTTP`, URL `web:80`. Rekord DNS Cloudflare doda sam.

## 4. Maile (Brevo)

1. Brevo → Senders, Domains & Dedicated IPs → Domains → dodaj `intermanage.pl`. Rekordy, które poda (kod weryfikacyjny `brevo-code`, DKIM, DMARC), wpisz w DNS w Cloudflare jako **DNS only** (szara chmurka).
2. SPF: jeden rekord TXT na domenę. Jeśli jest już SPF od skrzynki, dopisz Brevo do niego (np. `v=spf1 include:spf.brevo.com include:<hosting> ~all`), drugi rekord SPF psuje weryfikację.
3. Senders → dodaj nadawcę `noreply@intermanage.pl` (albo inny z `MAIL_FROM_ADDRESS`).
4. SMTP & API → SMTP → wygeneruj klucz SMTP. Login (`…@smtp-brevo.com`) do `MAIL_USERNAME`, klucz do `MAIL_PASSWORD` w `.env`, `MAIL_HOST=smtp-relay.brevo.com`, `MAIL_PORT=587`.
5. `docker compose up -d`, w logach backendu: „Maile wysyłane przez SMTP smtp-relay.brevo.com …”. Sprawdź, zapraszając pracownika na swój adres.

## 4a. Kopia zapasowa na Dysk Google

Aplikacja robi kopię sama (Ustawienia → Kopia zapasowa, tylko właściciel), potrzebuje tylko klienta OAuth Google:

1. [Google Cloud Console](https://console.cloud.google.com/) → nowy projekt (np. „Intermanage”).
2. APIs & Services → Library → **Google Drive API** → Enable.
3. Google Auth Platform (OAuth consent screen): typ **External**, nazwa aplikacji, e-mail kontaktowy. W Data Access dodaj zakres `https://www.googleapis.com/auth/drive.file` (aplikacja widzi tylko pliki, które sama utworzyła). W Audience kliknij **Publish app** (w trybie Testing Google unieważnia token po 7 dniach i kopie przestają działać). Przy zakresie `drive.file` weryfikacja przez Google nie jest potrzebna; przy logowaniu Google może pokazać ostrzeżenie „aplikacja niezweryfikowana” → Zaawansowane → Przejdź.
4. Clients → Create client → **Web application**, Authorized redirect URIs: `https://intermanage.pl/api/settings/backup/google/callback` (lokalnie dodatkowo `https://intermanage.lvh.me:5173/api/settings/backup/google/callback`).
5. Client ID do `GOOGLE_CLIENT_ID`, Client secret do `GOOGLE_CLIENT_SECRET` w `.env`, `docker compose up -d`.
6. W aplikacji: Ustawienia → Kopia zapasowa → Połącz z Google, ustaw hasło szyfrowania (zapisz je w bezpiecznym miejscu, bez niego kopii nie da się odtworzyć) i włącz kopie.

Kopie trafiają do folderu „Intermanage - kopie zapasowe” na Dysku. **Odtworzenie** (na maszynie z `gpg` i klientem PostgreSQL 18):

```bash
gpg --decrypt intermanage_2026-11-01_0300.dump.gpg > baza.dump        # pyta o hasło kopii
createdb -h 192.168.33.110 -U postgres intermanage_restore              # najlepiej do nowej bazy, potem podmiana
pg_restore -h 192.168.33.110 -U postgres --no-owner --role=intermanage_prod -d intermanage_restore baza.dump
```

**Wiadomości i pliki z czatu są w bazie zaszyfrowane kluczem `APP_SECRET_KEY`** (także w kopii). Odtworzona baza pokaże czat tylko z tym samym kluczem, więc przechowuj go razem z hasłem kopii, w bezpiecznym miejscu poza serwerem.

## 4b. Prywatny bucket na zdjęcia z czatu

Zdjęcia z czatu (wysłane, wklejone Ctrl+V, przeciągnięte) idą do osobnego bucketu R2 **bez publicznego dostępu**. Serwer zapisuje je sam, a przeglądarka dostaje przekierowanie na adres podpisany przez serwer, ważny ok. godziny, i to dopiero po sprawdzeniu, że osoba widzi rozmowę. Po 7 dniach aplikacja pokazuje „Zdjęcie wygasło”, a plik po 8 dniach usuwa reguła cyklu życia bucketu. Bez tego bucketu zdjęcia zapisują się w bazie (zaszyfrowane), co działa, ale powiększa bazę i kopie.

1. Cloudflare → **R2 Object Storage** → **Create bucket**:
   - nazwa `intermanage-chat`,
   - Location: Automatic (albo podpowiedź Eastern Europe). Jurysdykcja **EU** też działa, ale wtedy adres S3 ma postać `https://<konto>.eu.r2.cloudflarestorage.com/...` (krok 4),
   - Default storage class: Standard (nie Infrequent Access: zdjęcia ogląda się zaraz po wysłaniu).
2. Bucket → **Settings**:
   - **Public access**: zostaw wyłączone. Nie włączaj „R2.dev subdomain” i nie podpinaj Custom Domain. To bucket prywatny, inaczej niż `cdn.intermanage.pl`.
   - **CORS policy**: nie dodawaj. Przeglądarka nie pobiera zdjęć skryptem, tylko w `<img>` i zwykłym linkiem, a do tego CORS nie jest potrzebny.
   - **Object lifecycle rules** → Add rule: nazwa „Zdjęcia czatu po 8 dniach”, prefiks `chat/`, akcja **Delete uploaded objects after 8 days**. W tej samej regule (albo w osobnej) **Abort incomplete multipart uploads after 1 day**.
   - Druga reguła: nazwa „Zdjęcia dostaw po 60 dniach”, prefiks `dostawy/`, akcja **Delete uploaded objects after 60 days** (zdjęcia z Przyjęcia dostaw, `docs/moduly/przyjecie-dostaw.md`). Bez niej zdjęcia dostaw zostają w buckecie na zawsze, choć aplikacja po 60 dniach już ich nie pokazuje.
3. R2 → **Manage API tokens** → **Create Account API token**:
   - nazwa `intermanage-chat`,
   - uprawnienia **Object Read & Write**,
   - **Apply to specific buckets only** → `intermanage-chat`,
   - TTL: Forever.

   Skopiuj **Access Key ID** i **Secret Access Key**: sekret pokazuje się tylko raz. Osobny token tylko na ten bucket jest bezpieczniejszy niż dopisywanie bucketu do tokenu zdjęć profilowych.
4. W `/opt/intermanage/.env`:
   ```
   R2_PRIVATE_S3_API=https://<ID konta>.r2.cloudflarestorage.com/intermanage-chat
   R2_PRIVATE_ACCESS_KEY_ID=<Access Key ID z kroku 3>
   R2_PRIVATE_SECRET_ACCESS_KEY=<Secret Access Key z kroku 3>
   ```
   ID konta i adres S3 są w bucket → Settings → S3 API. Adres kończy się nazwą bucketu, bez ukośnika. Puste klucze = te same co `R2_ACCESS_KEY_ID` / `R2_SECRET_ACCESS_KEY`, ale tylko wtedy, gdy tamten token ma dostęp także do tego bucketu.
5. `cd /opt/intermanage && docker compose up -d`.
6. Sprawdzenie:
   - wyślij zdjęcie na czacie (albo wklej zrzut Ctrl+V) i otwórz je w powiększeniu,
   - w buckecie → Objects powinien pojawić się plik `chat/<id rozmowy>/<losowe id>.webp`,
   - adres `https://<ID konta>.r2.cloudflarestorage.com/intermanage-chat/chat/...` otwarty bez podpisu ma dać błąd (InvalidArgument albo AccessDenied), czyli bucket jest prywatny.

   Błąd zapisu daje użytkownikowi „Nie udało się zapisać zdjęcia na serwerze plików” (503), a w logach backendu „Nie udało się zapisać zdjęcia czatu … w R2”.
7. **Beta**: osobny bucket `intermanage-chat-beta` z tą samą regułą cyklu życia i osobnym tokenem, wpisany w `/opt/intermanage-beta/.env`. Baza bety to kopia produkcji, więc beta nie powinna mieć tokenu do zdjęć z produkcji: zdjęcia sprzed kopii nie otworzą się na becie, i tak ma być.

## 4c. Dostawy na grupę WhatsApp

Usługa `whatsapp` (folder `whatsapp/`, Node + Baileys) łączy się z WhatsApp jak WhatsApp Web i wysyła przyjęte dostawy (opis i zdjęcia palety, bez dokumentów) na grupę sklepu. To nieoficjalne połączenie, wbrew regulaminowi WhatsApp: konto może zostać zablokowane, dlatego używamy osobnego numeru sklepu, nie prywatnego.

1. W `/opt/intermanage/.env` dopisz `WHATSAPP_TOKEN=` z wynikiem `openssl rand -hex 32`, potem `docker compose up -d`.
2. Numer sklepu dodaj do grupy w WhatsApp.
3. W aplikacji: Nowe dostawy → Ustawienia → WhatsApp → „Połącz WhatsApp”, zeskanuj kod telefonem z tym numerem, wybierz grupę, wyślij wiadomość testową.

- Dane logowania są w wolumenie `whatsapp-data` (daje pełny dostęp do tego konta WhatsApp, nie kopiujemy go). Nie ma go w kopii zapasowej: po utracie wystarczy zeskanować kod od nowa.
- Telefon z tym numerem musi co jakiś czas używać WhatsApp, inaczej po ok. 14 dniach WhatsApp odłączy urządzenie.
- Logi: `docker compose logs whatsapp`. Gdy WhatsApp zmieni protokół i połączenie przestanie działać, zwykle wystarcza nowsza wersja `@whiskeysockets/baileys` w `whatsapp/package.json` (wersje przed 7.2.2 mają krytyczną lukę).
- Beta nie ma tej usługi, więc sekcji WhatsApp tam nie widać.

## 5. Tailscale (dostęp dla GitHub Actions)

1. Host `pve` udostępnia podsieć (`tailscale up --advertise-routes=192.168.33.0/24`). W Machines → pve → Edit route settings trasa `192.168.33.0/24` musi być zatwierdzona.
2. Admin → Access controls, dopisz tag i dostęp **tylko** do SSH serwera aplikacji (nie do całej podsieci):
   ```json
   "tagOwners": { "tag:ci": ["autogroup:admin"] },
   "grants": [{ "src": ["tag:ci"], "dst": ["192.168.33.113/32"], "ip": ["22"] }]
   ```
3. Settings → OAuth clients → nowy klient z zakresem **Auth Keys: write** i tagiem `tag:ci`.

Workflow dołącza do sieci jako tymczasowe urządzenie z `--accept-routes` (Linux bez tego nie korzysta z tras subnet routera) i znika po zakończeniu.

## 6. Sekrety repozytorium GitHub

Settings → Secrets and variables → Actions:

| Sekret | Wartość |
| --- | --- |
| `TS_OAUTH_CLIENT_ID`, `TS_OAUTH_SECRET` | klient OAuth z Tailscale |
| `DEPLOY_HOST` | `192.168.33.113` |
| `DEPLOY_USER` | `deploy` |
| `DEPLOY_SSH_KEY` | zawartość prywatnego `intermanage-deploy` |

Obrazy w GHCR są prywatne. Serwer loguje się do nich przy każdym wdrożeniu tokenem z workflow, więc nie trzeba trzymać na nim hasła do GitHuba.

## 7. Pierwsze uruchomienie

Push na `main` albo Actions → Deploy → Run workflow. Potem na serwerze:

```bash
cd /opt/intermanage
docker compose ps
docker compose logs backend | grep -i owner   # hasło właściciela, jeśli OWNER_PASSWORD było puste
```

## 8. Beta (https://beta.intermanage.pl)

Zmiany idą najpierw na gałąź `beta`, a po sprawdzeniu merge do `main`. Push na `beta` przechodzi te same testy, buduje obrazy z tagiem sha i `beta` i wdraża je do `/opt/intermanage-beta` na tym samym LXC ([docker-compose.beta.yml](docker-compose.beta.yml): osobny projekt Compose, własny tunel, osobna baza). Beta nie robi zadań w tle produkcji (KSeF, MEA, kopie, raporty kasowe, push, makra serwera) i domyślnie nie wysyła maili.

1. **Baza** (LXC 192.168.33.110), nigdy wspólna z produkcją, bo beta migruje schemat pierwsza:
   ```sql
   CREATE USER intermanage_beta WITH PASSWORD '...';
   CREATE DATABASE intermanage_beta OWNER intermanage_beta;
   ```
   W `pg_hba.conf`: `host  intermanage_beta  intermanage_beta  192.168.33.113/32  scram-sha-256`, potem `select pg_reload_conf();`.
   Pusta baza wystarczy (Flyway). Kopię produkcji daje [beta-refresh-db.sh](beta-refresh-db.sh) (w LXC Postgresa jako `postgres`, backend bety zatrzymany).
2. **Serwer:** `mkdir -p /opt/intermanage-beta && chown deploy:deploy /opt/intermanage-beta`, plik `.env` z [.env.beta.example](.env.beta.example), `chmod 600`.
3. **Cloudflare:** Zero Trust → Networks → Tunnels → nowy tunel `intermanage-beta`, token do `TUNNEL_TOKEN` w `.env` bety, Public Hostname `beta.intermanage.pl` → `HTTP` `web:80`. Osobny tunel, bo w jednym tunelu dwa konektory w różnych sieciach Dockera nie wiedzą, który `web` jest który. Warto dołożyć Zero Trust → Access → Application na `beta.intermanage.pl` (logowanie e-mailem), żeby beta nie była publiczna.
4. **GitHub:** Settings → Environments → nowe środowisko `beta`. Sekrety repozytorium działają w nim same; jeśli `DEPLOY_*` albo `TS_*` są sekretami środowiska `production`, dopisz je też do `beta`.
5. Gałąź: `git switch -c beta && git push -u origin beta` (pierwszy push od razu wdraża betę).

Na co dzień: commit na `beta` → sprawdzenie na beta.intermanage.pl → `git switch main && git merge beta && git push` (wdrożenie produkcji) → `git switch beta && git merge main`, żeby gałęzie się nie rozjeżdżały. Migracji z bety nie poprawia się po wdrożeniu na betę (inna suma kontrolna = backend bety nie wstanie): nowa poprawka to kolejna migracja albo odświeżenie bazy bety skryptem.

## 9. MeshCentral (https://mesh.intermanage.pl)

Zdalny dostęp do komputerów sklepów (pulpit, pliki, terminal). Osobny stos ([meshcentral/](meshcentral/)) na tym samym LXC, w `/opt/meshcentral`; workflow wdrożenia go nie dotyka. Nie ma portów na hoście: kontener siedzi w sieci `intermanage_default`, a ruch przychodzi przez cloudflared produkcji. TLS kończy się w Cloudflare, stąd w `config.json` `tlsOffload` i `ignoreAgentHashCheck` (certyfikat Cloudflare zmienia się między serwerami i przy odnowieniu, agent i tak sprawdza podpis serwera MeshCentral). `agentPong` co 60 s, bo Cloudflare zrywa bezczynne WebSockety po 100 s.

Instalacja (raz, jako `deploy`, stos produkcji musi już działać):

```bash
mkdir -p /opt/meshcentral
# z repo: deploy/meshcentral/docker-compose.yml i config.json do /opt/meshcentral
cd /opt/meshcentral && docker compose up -d && docker compose logs -f
```

W tunelu produkcji (Zero Trust → Networks → Tunnels → Public Hostname) dodaj `mesh.intermanage.pl`, Service `HTTP`, URL `meshcentral:4430`. WebSockets w strefie muszą być włączone (Network → WebSockets, domyślnie są).

Pierwsze konto założone na `https://mesh.intermanage.pl` zostaje administratorem serwera, więc załóż je od razu po starcie (potem rejestracja jest wyłączona, `newAccounts: false`). Następnie: Moje urządzenia → Dodaj grupę urządzeń (np. „Sklep 09575”, typ: zarządzane agentem) → Dodaj agenta → Windows (.exe, 64-bit) → na komputerze uruchom jako administrator i wybierz Instaluj. Komputer pojawia się w grupie jako usługa „Mesh Agent”, działa też po restarcie i bez zalogowanego użytkownika.

Aktualizacja: `cd /opt/meshcentral && docker compose pull && docker compose up -d` (agenty aktualizują się same). Zmiana `config.json` wymaga `docker compose restart`. Kopie zapasowe MeshCentral robi sam do wolumenu `meshcentral_backups`.

## Na co dzień

- Każdy commit na `main` wdraża się sam, tylko gdy przejdą testy backendu oraz build i lint frontu.
- Ręczny restart: `docker compose up -d`. Bez `IMAGE_TAG` bierze `latest`, czyli ostatnie wdrożenie.
- Powrót do starszej wersji: `IMAGE_TAG=<sha commita> docker compose up -d`.
- Kopia bazy: automatycznie na Dysk Google (sekcja 4a). Ręcznie na LXC Postgresa: `pg_dump -U intermanage_prod intermanage_prod | gzip > backup-$(date +%F).sql.gz` (albo backup całego LXC w Proxmoxie).
