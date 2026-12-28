# Kolektor na Androida

Program na kolektory Zebra z Androidem 8 lub nowszym (Kotlin, Jetpack Compose). Robi to samo co `collector/` na Windows CE i rozmawia z tym samym API (`/api/collector/**`). Zachowanie i ustalenia: `docs/moduly/kolektor-android.md`.

## Układ

- `core/`: zasady bez Androida (kartoteka, listy, promocje, daty ważności, cenówki, naklejki), sprawdzane zwykłymi testami.
- `device/`: urządzenie i sieć (skaner, drukarki, wymiana z serwerem, aktualizacja, ustawienia).
- `ui/`: ekrany.
- `tools/podglad.py`: udawany serwer do podglądu ekranów, `tools/icons.py`: składa `Icons.kt`.

## Wydanie

1. Podnieś `appVersion` w `app/build.gradle.kts`. Android instaluje tylko wyższą wersję.
2. `.\build.ps1` (Java 21 lub nowsza w `JAVA_HOME`): testy, plik do instalacji i jego wersja trafiają do `backend/src/main/resources/collector`.
3. Commit razem z tymi dwoma plikami. Po wdrożeniu serwera kolektory pobiorą nową wersję same, a instalują po dotknięciu.

Gradle ma zmniejszoną pamięć (`gradle.properties`). Z włączonym emulatorem i tak potrafi jej zabraknąć („daemon disappeared”): wtedy najpierw zamknij emulator.

## Podpis

Klucz jest w `C:\Users\<użytkownik>\.retilo\retilo-kolektor.jks`, a hasło w `collector-android/keystore.properties`. **Oba pliki są poza repo i trzeba mieć ich kopię.** Bez tego klucza zainstalowane kolektory odrzucą każdą nową wersję i trzeba będzie je instalować i parować od nowa.

`keystore.properties` ma pola `storeFile`, `storePassword`, `keyAlias`, `keyPassword`.

## Testy i podgląd ekranów

```bash
./gradlew --no-daemon testDebugUnitTest                      # zasady; ekrany są pomijane
python tools/podglad.py                                      # udawany serwer na 127.0.0.1:8099
./gradlew --no-daemon testDebugUnitTest -Ppodglad=C:/zrzuty  # przechodzi ekrany i zapisuje zrzuty (folder musi istnieć)
```

Skan na emulatorze (działa tylko, gdy jest na nim program o nazwie `com.symbol.datawedge`, może być pusty):

```bash
adb shell am broadcast -a app.retilo.collector.SCAN -p app.retilo.collector --es com.symbol.datawedge.data_string 5901234123457
```
