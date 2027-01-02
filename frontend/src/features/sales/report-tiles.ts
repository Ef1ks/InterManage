import {
  ActivityIcon,
  ArrowLeftRightIcon,
  BadgeAlertIcon,
  BadgePercentIcon,
  BeefIcon,
  CalendarDaysIcon,
  CircleMinusIcon,
  ClockIcon,
  CircleOffIcon,
  ClipboardListIcon,
  FileStackIcon,
  GiftIcon,
  HandshakeIcon,
  ListTreeIcon,
  PackageOpenIcon,
  PackageSearchIcon,
  ListChecksIcon,
  PackageXIcon,
  PercentIcon,
  ReceiptTextIcon,
  ScaleIcon,
  SparklesIcon,
  StoreIcon,
  TagIcon,
  TagsIcon,
  TrendingDownIcon,
  TrendingUpIcon,
  TrophyIcon,
  TruckIcon,
  type LucideIcon,
} from 'lucide-react'

import { salesPaths } from '@/features/sales/paths'
import type { PermissionModule } from '@/lib/types'

/** Kafelek raportu; {@code source}: raport liczy się z dokumentów, więc pod kafelkiem zamiast zakresu sprzedaży jest ten opis. */
export type ReportTile = {
  key: PermissionModule
  path: string
  label: string
  description: string
  icon: LucideIcon
  source?: string
  section: string
}

/** Moduł spoza raportów, który stoi też między nimi. */
type LinkedTile = { ref: 'MEAT_PURCHASES'; section: string }

const section = (title: string, tiles: (Omit<ReportTile, 'section'> | Omit<LinkedTile, 'section'>)[]) =>
  tiles.map((tile): ReportTile | LinkedTile => ({ ...tile, section: title }))

/** Raporty w domyślnych sekcjach strony Raporty; kolejne dopisujemy tutaj. Układ sklepu może je ułożyć inaczej. */
export const REPORT_TILES: (ReportTile | LinkedTile)[] = [
  ...section('Sprzedaż i marża', [
    {
      key: 'REPORT_PERIOD_SUMMARY',
      path: salesPaths.periodSummary,
      label: 'Podsumowanie sprzedaży i strat',
      description: 'Okres wg grup i rejonów: marża, likwidacje i marża po stratach względem budżetu. Z wydrukiem.',
      icon: ClipboardListIcon,
    },
    {
      key: 'REPORT_PERIOD_SALES',
      path: salesPaths.periodSales,
      label: 'Sprzedaż za okres',
      description: 'Sama sprzedaż za wybrane dni: nomenklatura, marka, dostawca, od rejonu do artykułów. Z wydrukiem.',
      icon: ListTreeIcon,
    },
    {
      key: 'REPORT_DAILY_SALES',
      path: salesPaths.dailySales,
      label: 'Sprzedaż dzienna',
      description:
        'Tydzień albo miesiąc dzień po dniu: rejony i rodziny w wierszach, dni w kolumnach. Wydruk na jednej kartce.',
      icon: CalendarDaysIcon,
    },
    {
      key: 'REPORT_TODAY_SALES',
      path: salesPaths.todaySales,
      label: 'Sprzedaż dzisiaj',
      description:
        'Które działy sprzedają w trakcie dnia: od rejonu do artykułów, z udziałem w obrocie wobec zeszłego tygodnia.',
      icon: ActivityIcon,
      source: 'Z Mercalys, co godzinę',
    },
    {
      key: 'REPORT_HOURLY_SALES',
      path: salesPaths.hourlySales,
      label: 'Sprzedaż godzinowa',
      description: 'Klienci, sprzedaż i koszyk w każdej godzinie dnia, obok tego samego dnia tydzień wcześniej.',
      icon: ClockIcon,
      source: 'Z programu kasowego, co godzinę',
    },
    {
      key: 'REPORT_COMPARISON',
      path: salesPaths.comparison,
      label: 'Porównanie sprzedaży',
      description:
        'Dzień, tydzień, miesiąc albo własny okres z poprzednim: ilość, zakup, sprzedaż i marża wg nomenklatury.',
      icon: ArrowLeftRightIcon,
    },
    {
      key: 'REPORT_DEPARTMENT_GROWTH',
      path: salesPaths.departmentGrowth,
      label: 'Działy na tle sklepu',
      description:
        'Działy, które rosną wyraźnie szybciej albo wolniej niż sklep: AI podaje przyczynę, porównuje sklepy i mówi, co zrobić.',
      icon: TrendingUpIcon,
    },
    {
      key: 'REPORT_TOP_SALES',
      path: salesPaths.topSales,
      label: 'Topy sprzedażowe',
      description:
        'Najlepsze artykuły okresu: ilość, marża zł albo marża %, wg nomenklatury i w porównaniu ze sklepami.',
      icon: TrophyIcon,
    },
    {
      key: 'REPORT_PRICE_OPPORTUNITIES',
      path: salesPaths.priceOpportunities,
      label: 'Okazje cenowe',
      description:
        'Mocne artykuły, na których można podnieść cenę bez utraty sprzedaży albo kupić je taniej, z uzasadnieniem AI.',
      icon: SparklesIcon,
    },
    {
      key: 'REPORT_COUNTER',
      path: salesPaths.counter,
      label: 'Raport lady',
      description: 'Mięso, garmaż i drób w kilku sklepach naraz: ilość, zakup, sprzedaż i marża wg nomenklatury.',
      icon: BeefIcon,
    },
  ]),
  ...section('Weryfikacja zakupów', [
    // Najpierw Weryfikacja przyjęć (zbiera wszystkie anomalie bonu), za nią raporty jej części,
    // potem kartoteka i dostawcy.
    {
      key: 'REPORT_TILL_PRICES',
      path: salesPaths.tillPriceChanges,
      label: 'Zmiany cen na kasie',
      description:
        'Ceny poprawiane ręcznie przez kasjerów: co trzeba poprawić w systemie i ile sklep na tym stracił. Bez papierosów.',
      icon: ReceiptTextIcon,
      source: 'Z programu kasowego, co rano',
    },
    {
      key: 'REPORT_RECEIPTS',
      path: salesPaths.lowMargins,
      label: 'Weryfikacja przyjęć',
      description:
        'Całe bony PZ z anomaliami: za niska albo za wysoka marża, zakup drożej niż wcześniej i zakup poza bazą.',
      icon: TrendingDownIcon,
      source: 'Z przyjęć PZ i ich korekt',
    },
    {
      key: 'REPORT_BASE_PURCHASES',
      path: salesPaths.priceCheck,
      label: 'Zakup bazowy poza bazą',
      description:
        'Artykuły z cadencier kupione u innego dostawcy niż baza w ostatnich 30 dniach. Do wyjaśnienia z dostawcą.',
      icon: ScaleIcon,
      source: 'Z przyjęć PZ i ich korekt',
    },
    {
      key: 'REPORT_OVERPAYMENTS',
      path: salesPaths.overpayments,
      label: 'Przepłacone artykuły',
      description:
        'Artykuły kupione o ponad 5% drożej niż w jednej z trzech poprzednich dostaw. Do wyjaśnienia z dostawcą.',
      icon: BadgeAlertIcon,
      source: 'Z przyjęć PZ i ich korekt',
    },
    {
      key: 'REPORT_STORE_ARTICLES',
      path: salesPaths.purchasePrices,
      label: 'Artykuły w sklepach',
      description:
        'Ten sam towar w Twoich sklepach obok siebie: cena sprzedaży i w promocji, a pod nią ceny zakupu z przyjęć PZ, z fakturą i bonem.',
      icon: StoreIcon,
      source: 'Z przyjęć PZ',
    },
    {
      key: 'REPORT_LOW_MARGINS',
      path: salesPaths.articleMargins,
      label: 'Artykuły z za niską marżą',
      description:
        'Cała kartoteka: marża z aktualnej ceny na kasie i ostatniego zakupu poniżej wymaganej o wybrany próg. Cadencier osobno.',
      icon: PercentIcon,
      source: 'Z kartoteki i ostatnich przyjęć PZ',
    },
    {
      key: 'REPORT_SHELF_PRICES',
      path: salesPaths.shelfPrices,
      label: 'Ceny na półce',
      description:
        'Dzisiejsza cena na kasie wobec reguł: gazetka po cenie z gazetki, cadencier nie taniej niż cadencier, reszta w marży wymaganej.',
      icon: TagsIcon,
      source: 'Z kartoteki, gazetki, cadencier i ostatnich przyjęć PZ',
    },
    {
      key: 'REPORT_SUPPLIER_TURNOVER',
      path: salesPaths.supplierTurnover,
      label: 'Obroty z dostawcami',
      description:
        'Za ile netto kupiliśmy od dostawcy w każdym miesiącu, po nomenklaturze, z korektami. Suma zaznaczonych pozycji.',
      icon: TruckIcon,
      source: 'Z przyjęć PZ i ich korekt',
    },
    {
      key: 'REPORT_LOYALTY',
      path: salesPaths.loyalty,
      label: 'Wierność',
      description:
        'Wierność na bieżąco, jak w raporcie z portalu: zakup z bazy i od dostawców DDD wobec obrotu FIFO, po rejonach i departamentach.',
      icon: HandshakeIcon,
      source: 'Z przyjęć PZ i sprzedaży',
    },
    {
      key: 'REPORT_MISSING_ASSORTMENT',
      path: salesPaths.missingAssortment,
      label: 'Brakujący asortyment',
      description:
        'Towar kupiony poza bazą, którego nie ma na stanie i który się nie sprzedaje: czego brakuje od którego dostawcy i ile schodziło, gdy był.',
      icon: PackageOpenIcon,
      source: 'Z przyjęć PZ, kartoteki i sprzedaży',
    },
    { ref: 'MEAT_PURCHASES' },
  ]),
  ...section('Promocje, gratisy i protokoły', [
    {
      key: 'REPORT_CURRENT_PROMOTIONS',
      path: salesPaths.currentPromotions,
      label: 'Aktualne promocje',
      description:
        'Promocje trwające dziś z marżą na cenie promocyjnej, żeby wyłapać za tanie. Bez gazetki, na którą sklep nie ma wpływu.',
      icon: BadgePercentIcon,
      source: 'Z kartoteki, promocji i ostatnich przyjęć PZ',
    },
    {
      key: 'REPORT_PROMOTIONS',
      path: salesPaths.promotions,
      label: 'Skuteczność promocji',
      description:
        'Czy promocja dała więcej marży niż sprzedaż bez niej: wzrost sprzedaży, próg opłacalności, marża FIFO.',
      icon: TagIcon,
    },
    {
      key: 'REPORT_GRATIS',
      path: salesPaths.gratis,
      label: 'Przyjęte gratisy',
      description:
        'Gratisy od dostawców po miesiącach i rejonach: za handel i ekspozycję, za straty i ich udział w obrocie.',
      icon: GiftIcon,
      source: 'Z przeniesień stanów zarejestrowanych jako gratis',
    },
    {
      key: 'REPORT_PROTOCOLS',
      path: salesPaths.protocols,
      label: 'Raport protokołów',
      description:
        'Likwidacje, potrzeby sklepu, reprezentacja i inne protokoły po artykule, marce, dostawcy albo nomenklaturze.',
      icon: FileStackIcon,
      source: 'Z protokołów w raporcie Wejścia/Wyjścia',
    },
  ]),
  ...section('Stany', [
    {
      key: 'REPORT_ZERO_STOCK',
      path: salesPaths.zeroStock,
      label: 'Raport zerówek',
      description:
        'Artykuły aktywne w cadencier ze stanem 0 w wybranej nomenklaturze: wydruk z kodami kreskowymi i plik zamówienia.',
      icon: CircleOffIcon,
      source: 'Z kartoteki i listy cadencier',
    },
    {
      key: 'REPORT_SLOW_MOVING',
      path: salesPaths.slowMoving,
      label: 'Niesprzedające się artykuły',
      description:
        'Towar na stanie z niską rotacją tygodniową w wybranym okresie, wartość stanu i dostawy z takimi artykułami. Z wydrukiem.',
      icon: PackageXIcon,
    },
    {
      key: 'REPORT_STOCK_GAPS',
      path: salesPaths.stockGaps,
      label: 'Braki towaru',
      description:
        'Artykuły, które regularnie się sprzedają, a skończyły się albo zaraz skończą: ile dni bez sprzedaży i ile marży na tydzień.',
      icon: PackageSearchIcon,
    },
    {
      key: 'REPORT_NEGATIVE_STOCK',
      path: salesPaths.negativeStock,
      label: 'Ujemne stany',
      description:
        'Towar ze stanem na minusie bez dostawy od 14 dni (albo w ogóle, albo z dostawą w okresie): sprzedaż pod złym EAN-em i pomieszane stany.',
      icon: CircleMinusIcon,
    },
    {
      key: 'REPORT_ARTICLE_LIST',
      path: salesPaths.articleList,
      label: 'Lista artykułów',
      description:
        'Dowolna lista z kartoteki: filtry po każdym polu, podział na rejony, rodziny i podrodziny, wybór kolumn. Wydruk i Excel.',
      icon: ListChecksIcon,
      source: 'Z kartoteki i przyjęć PZ',
    },
  ]),
]
