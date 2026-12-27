import { toast } from 'sonner'

import { LoadingPanel } from '@/components/LoadingPanel'
import { Card } from '@/components/ui/card'
import { Switch } from '@/components/ui/switch'
import { ApiError } from '@/lib/api'
import type { AgentFeatureKey } from '@/lib/types'

import { useAgentFeatures, useSetAgentFeature } from './api'

type Item = { key: AgentFeatureKey; title: string; description: string }

const GROUPS: { title: string; items: Item[] }[] = [
  {
    title: 'Pliki i foldery',
    items: [
      {
        key: 'FILE_SAVING',
        title: 'Zapis plików dla programu sklepu',
        description: 'Wyłączone: pliki zapisuje przeglądarka, jak bez agenta.',
      },
      {
        key: 'PRICE_FILES',
        title: 'Ceny z kasy',
        description: 'Wysyłanie zmian cen z kasy. Wyłączone: czyta je przeglądarka.',
      },
      {
        key: 'PRICE_CONTROL_FILES',
        title: 'Potwierdzanie zmian cen',
        description: 'Sprawdzanie, czy program sklepu wczytał zmianę cen. Wyłączone: sprawdza przeglądarka.',
      },
      {
        key: 'ATHOS',
        title: 'Wysyłki ATHOS',
        description: 'Odczyt dziennika zamówień MEA. Wyłączone: czyta go przeglądarka.',
      },
      {
        key: 'PRODUCT_FILE_CLEANUP',
        title: 'Czyszczenie folderu nowych artykułów',
        description: 'Usuwanie plików artykułów z poprzednich dni (agent od wersji 1.12.2).',
      },
    ],
  },
  {
    title: 'Raporty i dane',
    items: [
      {
        key: 'REPORTS',
        title: 'Wgrywanie raportów',
        description: 'Raporty z folderów Importu danych. Bez tego nie działa też aktualizacja danych.',
      },
      {
        key: 'REPORT_CLEANUP',
        title: 'Usuwanie wgranych raportów',
        description: 'Wgrany raport znika z folderu następnego dnia.',
      },
      {
        key: 'DATA_UPDATE',
        title: 'Aktualizacja danych przy starcie komputera i o 6:15',
        description:
          'O 6:15 aktualizuje brakujące raporty komputer, który był włączony przez noc. Wyłączone: raporty z Mercalys uruchamiasz z menu agenta.',
      },
    ],
  },
  {
    title: 'Program kasowy Market',
    items: [
      {
        key: 'MARKET_REPORTS_MACRO',
        title: 'Raporty z Marketu',
        description:
          'Co godzinę od 7:00 do 23:00 sprzedaż godzinowa, w tej samej minucie co ceny na kasy, a rano po innych makrach zmiany cen na kasie i brakujące dni z ostatnich 4 tygodni. Najpierw zapisz logowanie do Marketu poniżej i w „Komputer dla makr” wybierz komputer z tym programem.',
      },
    ],
  },
  {
    title: 'Makra w Mercalys',
    items: [
      {
        key: 'SALES_TODAY_MACRO',
        title: 'Sprzedaż za dziś',
        description:
          'Co godzinę od 7:00 do 23:00 raport sprzedaży za trwający dzień, żeby było widać, które działy sprzedają. Czeka, aż skończą się inne makra. Korzysta z ustawień raportu sprzedaży w Imporcie danych.',
      },
      {
        key: 'PRODUCT_FILE_MACRO',
        title: 'Nowe i zmienione artykuły',
        description: 'Po zapisie pliku komputer sklepu sam wczytuje go do Mercalys.',
      },
      {
        key: 'PRICE_CONTROL_MACRO',
        title: 'Zmiany cen',
        description: 'Zmiana cen, która pojawi się w folderze, sama wchodzi do Mercalys.',
      },
      {
        key: 'CAD_PRIORITY_MACRO',
        title: 'ITM8 z cadencier',
        description: 'Po aktualizacji danych komputer sam ustawia ITM8 priorytetowy i aktywny.',
      },
      {
        key: 'PLU_PRIORITY_MACRO',
        title: 'PLU na kodach priorytetowych',
        description:
          'Po aktualizacji danych komputer sam zakłada kod PLU na kodzie priorytetowym w rejonach 32 i 33 (stare PLU z innego kodu przenosi).',
      },
      {
        key: 'PENDING_LABELS_MACRO',
        title: 'Oczekujące etykiety i ceny na kasy',
        description:
          'Od 6:00 do 15:00 co godzinę, o stałej minucie sklepu, komputer sam drukuje oczekujące etykiety, format po formacie, a potem wysyła ceny na kasy. Odliczanie i „Wywołaj teraz” są na górze powiadomień. Błąd przychodzi od razu w powiadomieniu (RetiloDo 1.01 albo nowszy).',
      },
      {
        key: 'CORRECTION_MACRO',
        title: 'Korekty z KSeF',
        description:
          'Co 10 minut komputer sam wprowadza i kończy korekty pobrane po włączeniu, w których wszystko się zgadza: bon faktury korygowanej jest w raportach, każda zmieniona pozycja jest na bonie z ilością jak na fakturze przed korektą i makro niczego nie pomija. Resztę wprowadzasz jak dotąd z Wprowadzania danych. Nie wprowadzaj korekt w Mercalys z pominięciem Wprowadzania danych, bo automat wpisze je drugi raz. Błąd przychodzi od razu w powiadomieniu.',
      },
      {
        key: 'CORRECTION_MACRO_PRINT',
        title: 'Drukuj korekty z automatu',
        description: 'Po zakończeniu korekty jej PDF idzie do drukarki domyślnej komputera. Wyłączone: PDF się zamyka.',
      },
      {
        key: 'MEA_CODES_MACRO',
        title: 'Kody MEA',
        description:
          'Po wgraniu bonu z bazy albo gazetki wolny komputer sam wpisuje niepotwierdzone kody MEA, a wpisane potwierdza. Kod bez pliku w Mercalys zostaje na liście i wraca do makra najwcześniej po 3 godzinach, gdy komputer skończy inne makro albo przyjdzie nowa dostawa.',
      },
      {
        key: 'BASE_DELIVERY_MACRO',
        title: 'Dostawy z bazy',
        description:
          'Bon z bazy pobrany z portalu wprowadza się sam, po jednym naraz: ceny mięsa z BL, warzywa do Kontroli cen zakupów świeżych, nowe artykuły (spożywka na dostawcę 538, alkohol na 88110), ITM8, a gdy w Obsłudze BL bazy nie ma bonu, plik dostawy dla programu sklepu. Bez różnic dostawa kończy się sama, a różnice czekają w oknie „Wprowadź całą dostawę”. Kolejny bon rusza po końcu poprzedniego. Bony pobrane przed włączeniem wprowadzasz jak dotąd.',
      },
      {
        key: 'REMOTE_MACROS',
        title: 'Makra zlecane z przeglądarki',
        description:
          'Uzupełnij ITM8, kody MEA, dostawa z bazy, ITM8 z cadencier, zamknięcie faktur i korekty na wolnym komputerze.',
      },
    ],
  },
]

const errorMessage = (error: unknown) =>
  error instanceof ApiError ? error.message : 'Nie udało się zapisać ustawienia.'

/** Co agent robi w sklepie: każdą funkcję włącza i wyłącza osoba z edycją wprowadzania danych, zapis od razu. */
export function AgentFeatures({ storeId }: { storeId: string }) {
  const features = useAgentFeatures(storeId)
  const setFeature = useSetAgentFeature(storeId)
  if (features.isPending) return <LoadingPanel className="h-96 rounded-xl" />
  if (features.isError) return <p className="text-sm text-red-700 dark:text-red-300">{errorMessage(features.error)}</p>
  const enabled = new Map(features.data.map((item) => [item.feature, item.enabled]))

  const change = (item: Item, value: boolean) =>
    setFeature.mutate(
      { feature: item.key, enabled: value },
      {
        onSuccess: () =>
          toast.success(`${item.title}: ${value ? 'włączone' : 'wyłączone'}`, {
            action: { label: 'Cofnij', onClick: () => setFeature.mutate({ feature: item.key, enabled: !value }) },
          }),
        onError: (error) => toast.error(errorMessage(error)),
      },
    )

  return (
    <div className="grid gap-4">
      <p className="text-sm text-muted-foreground">
        Przełączniki dotyczą całego sklepu. Pliki, które czekały na wyłączone makro, zostają do wczytania ręcznie. Jeden
        komputer wyłączysz w oknie ustawień agenta na tym komputerze.
      </p>
      {GROUPS.map((group) => (
        <Card key={group.title} className="grid gap-3 p-4">
          <h3 className="font-medium">{group.title}</h3>
          {group.items.map((item) => (
            <div key={item.key} className="flex items-start justify-between gap-4 border-t pt-3">
              <div className="grid gap-1">
                <h4 className="text-sm font-medium">{item.title}</h4>
                <p className="text-sm text-muted-foreground">{item.description}</p>
              </div>
              <Switch
                aria-label={item.title}
                checked={enabled.get(item.key) ?? false}
                disabled={setFeature.isPending}
                onCheckedChange={(value) => change(item, value)}
              />
            </div>
          ))}
        </Card>
      ))}
    </div>
  )
}
