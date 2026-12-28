import {
  ActivityIcon,
  ArrowLeftRightIcon,
  BadgeAlertIcon,
  BadgePercentIcon,
  BeefIcon,
  CalendarDaysIcon,
  ChevronRightIcon,
  CircleMinusIcon,
  ClockIcon,
  CircleOffIcon,
  ClipboardListIcon,
  FileStackIcon,
  GiftIcon,
  HandshakeIcon,
  ListTreeIcon,
  type LucideIcon,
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
} from 'lucide-react'
import { Link } from 'react-router'

import { hasPermission, useCurrentUser } from '@/features/auth/api'
import { formatDocumentDate } from '@/features/documents/format'
import { useSalesReportsOverview } from '@/features/sales/api'
import { salesPaths } from '@/features/sales/paths'
import { TOOL_ROUTES } from '@/features/tools/categories'
import type { PermissionCategory } from '@/lib/types'
import { cn } from '@/lib/utils'

/**
 * {@code fromDocuments}: raport liczy się z dokumentów, więc pod kafelkiem zamiast zakresu sprzedaży jest ten opis.
 * {@code permission}: narzędzie z własnej kategorii uprawnień, kafelek tylko dla osób, które ją mają.
 */
type Report = {
  path: string
  title: string
  description: string
  icon: LucideIcon
  fromDocuments?: string
  permission?: PermissionCategory
}

/** Raporty sprzedaży w sekcjach; kolejne dopisujemy tutaj jako następne kafelki. */
const REPORT_GROUPS: { title: string; reports: Report[] }[] = [
  {
    title: 'Sprzedaż i marża',
    reports: [
      {
        path: salesPaths.periodSummary,
        title: 'Podsumowanie sprzedaży i strat',
        description: 'Okres wg grup i rejonów: marża, likwidacje i marża po stratach względem budżetu. Z wydrukiem.',
        icon: ClipboardListIcon,
      },
      {
        path: salesPaths.periodSales,
        title: 'Sprzedaż za okres',
        description:
          'Sama sprzedaż za wybrane dni: nomenklatura, marka, dostawca, od rejonu do artykułów. Z wydrukiem.',
        icon: ListTreeIcon,
      },
      {
        path: salesPaths.dailySales,
        title: 'Sprzedaż dzienna',
        description:
          'Tydzień albo miesiąc dzień po dniu: rejony i rodziny w wierszach, dni w kolumnach. Wydruk na jednej kartce.',
        icon: CalendarDaysIcon,
      },
      {
        path: salesPaths.todaySales,
        title: 'Sprzedaż dzisiaj',
        description:
          'Które działy sprzedają w trakcie dnia: od rejonu do artykułów, z udziałem w obrocie wobec zeszłego tygodnia.',
        icon: ActivityIcon,
        fromDocuments: 'Z Mercalys, co godzinę',
      },
      {
        path: salesPaths.hourlySales,
        title: 'Sprzedaż godzinowa',
        description: 'Klienci, sprzedaż i koszyk w każdej godzinie dnia, obok tego samego dnia tydzień wcześniej.',
        icon: ClockIcon,
        fromDocuments: 'Z programu kasowego, co godzinę',
      },
      {
        path: salesPaths.comparison,
        title: 'Porównanie sprzedaży',
        description:
          'Dzień, tydzień, miesiąc albo własny okres z poprzednim: ilość, zakup, sprzedaż i marża wg nomenklatury.',
        icon: ArrowLeftRightIcon,
      },
      {
        path: salesPaths.departmentGrowth,
        title: 'Działy na tle sklepu',
        description:
          'Działy, które rosną wyraźnie szybciej albo wolniej niż sklep: AI podaje przyczynę, porównuje sklepy i mówi, co zrobić.',
        icon: TrendingUpIcon,
      },
      {
        path: salesPaths.topSales,
        title: 'Topy sprzedażowe',
        description:
          'Najlepsze artykuły okresu: ilość, marża zł albo marża %, wg nomenklatury i w porównaniu ze sklepami.',
        icon: TrophyIcon,
      },
      {
        path: salesPaths.priceOpportunities,
        title: 'Okazje cenowe',
        description:
          'Mocne artykuły, na których można podnieść cenę bez utraty sprzedaży albo kupić je taniej, z uzasadnieniem AI.',
        icon: SparklesIcon,
      },
      {
        path: salesPaths.counter,
        title: 'Raport lady',
        description: 'Mięso, garmaż i drób w kilku sklepach naraz: ilość, zakup, sprzedaż i marża wg nomenklatury.',
        icon: BeefIcon,
      },
    ],
  },
  {
    title: 'Weryfikacja zakupów',
    // Najpierw Weryfikacja przyjęć (zbiera wszystkie anomalie bonu), za nią raporty jej części,
    // potem kartoteka i dostawcy.
    reports: [
      {
        path: salesPaths.tillPriceChanges,
        title: 'Zmiany cen na kasie',
        description:
          'Ceny poprawiane ręcznie przez kasjerów: co trzeba poprawić w systemie i ile sklep na tym stracił. Bez papierosów.',
        icon: ReceiptTextIcon,
        fromDocuments: 'Z programu kasowego, co rano',
      },
      {
        path: salesPaths.lowMargins,
        title: 'Weryfikacja przyjęć',
        description:
          'Całe bony PZ z anomaliami: za niska albo za wysoka marża, zakup drożej niż wcześniej i zakup poza bazą.',
        icon: TrendingDownIcon,
        fromDocuments: 'Z przyjęć PZ i ich korekt',
      },
      {
        path: salesPaths.priceCheck,
        title: 'Zakup bazowy poza bazą',
        description:
          'Artykuły z cadencier kupione u innego dostawcy niż baza w ostatnich 30 dniach. Do wyjaśnienia z dostawcą.',
        icon: ScaleIcon,
        fromDocuments: 'Z przyjęć PZ i ich korekt',
      },
      {
        path: salesPaths.overpayments,
        title: 'Przepłacone artykuły',
        description:
          'Artykuły kupione o ponad 5% drożej niż w jednej z trzech poprzednich dostaw. Do wyjaśnienia z dostawcą.',
        icon: BadgeAlertIcon,
        fromDocuments: 'Z przyjęć PZ i ich korekt',
      },
      {
        path: salesPaths.purchasePrices,
        title: 'Artykuły w sklepach',
        description:
          'Ten sam towar w Twoich sklepach obok siebie: cena sprzedaży i w promocji, a pod nią ceny zakupu z przyjęć PZ, z fakturą i bonem.',
        icon: StoreIcon,
        fromDocuments: 'Z przyjęć PZ',
      },
      {
        path: salesPaths.articleMargins,
        title: 'Artykuły z za niską marżą',
        description:
          'Cała kartoteka: marża z aktualnej ceny na kasie i ostatniego zakupu poniżej wymaganej o wybrany próg. Cadencier osobno.',
        icon: PercentIcon,
        fromDocuments: 'Z kartoteki i ostatnich przyjęć PZ',
      },
      {
        path: salesPaths.shelfPrices,
        title: 'Ceny na półce',
        description:
          'Dzisiejsza cena na kasie wobec reguł: gazetka po cenie z gazetki, cadencier nie taniej niż cadencier, reszta w marży wymaganej.',
        icon: TagsIcon,
        fromDocuments: 'Z kartoteki, gazetki, cadencier i ostatnich przyjęć PZ',
      },
      {
        path: salesPaths.supplierTurnover,
        title: 'Obroty z dostawcami',
        description:
          'Za ile netto kupiliśmy od dostawcy w każdym miesiącu, po nomenklaturze, z korektami. Suma zaznaczonych pozycji.',
        icon: TruckIcon,
        fromDocuments: 'Z przyjęć PZ i ich korekt',
      },
      {
        path: salesPaths.loyalty,
        title: 'Wierność',
        description:
          'Wierność na bieżąco, jak w raporcie z portalu: zakup z bazy i od dostawców DDD wobec obrotu FIFO, po rejonach i departamentach.',
        icon: HandshakeIcon,
        fromDocuments: 'Z przyjęć PZ i sprzedaży',
      },
      {
        path: salesPaths.missingAssortment,
        title: 'Brakujący asortyment',
        description:
          'Towar kupiony poza bazą, którego nie ma na stanie i który się nie sprzedaje: czego brakuje od którego dostawcy i ile schodziło, gdy był.',
        icon: PackageOpenIcon,
        fromDocuments: 'Z przyjęć PZ, kartoteki i sprzedaży',
      },
      {
        path: TOOL_ROUTES.MEAT_PURCHASES.path,
        title: 'Zakup mięsa',
        description:
          'Ceny zakupu mięsa z dokumentów WZ (skan odczytuje AI) i porównanie cen, sprzedaży i marży sklepów.',
        icon: TOOL_ROUTES.MEAT_PURCHASES.icon,
        fromDocuments: 'Z papierowych dokumentów WZ',
        permission: 'MEAT_PURCHASES',
      },
    ],
  },
  {
    title: 'Promocje, gratisy i protokoły',
    reports: [
      {
        path: salesPaths.currentPromotions,
        title: 'Aktualne promocje',
        description:
          'Promocje trwające dziś z marżą na cenie promocyjnej, żeby wyłapać za tanie. Bez gazetki, na którą sklep nie ma wpływu.',
        icon: BadgePercentIcon,
        fromDocuments: 'Z kartoteki, promocji i ostatnich przyjęć PZ',
      },
      {
        path: salesPaths.promotions,
        title: 'Skuteczność promocji',
        description:
          'Czy promocja dała więcej marży niż sprzedaż bez niej: wzrost sprzedaży, próg opłacalności, marża FIFO.',
        icon: TagIcon,
      },
      {
        path: salesPaths.gratis,
        title: 'Przyjęte gratisy',
        description:
          'Gratisy od dostawców po miesiącach i rejonach: za handel i ekspozycję, za straty i ich udział w obrocie.',
        icon: GiftIcon,
        fromDocuments: 'Z przeniesień stanów zarejestrowanych jako gratis',
      },
      {
        path: salesPaths.protocols,
        title: 'Raport protokołów',
        description:
          'Likwidacje, potrzeby sklepu, reprezentacja i inne protokoły po artykule, marce, dostawcy albo nomenklaturze.',
        icon: FileStackIcon,
        fromDocuments: 'Z protokołów w raporcie Wejścia/Wyjścia',
      },
    ],
  },
  {
    title: 'Stany',
    reports: [
      {
        path: salesPaths.zeroStock,
        title: 'Raport zerówek',
        description:
          'Artykuły aktywne w cadencier ze stanem 0 w wybranej nomenklaturze: wydruk z kodami kreskowymi i plik zamówienia.',
        icon: CircleOffIcon,
        fromDocuments: 'Z kartoteki i listy cadencier',
      },
      {
        path: salesPaths.slowMoving,
        title: 'Niesprzedające się artykuły',
        description:
          'Towar na stanie z niską rotacją tygodniową w wybranym okresie, wartość stanu i dostawy z takimi artykułami. Z wydrukiem.',
        icon: PackageXIcon,
      },
      {
        path: salesPaths.stockGaps,
        title: 'Braki towaru',
        description:
          'Artykuły, które regularnie się sprzedają, a skończyły się albo zaraz skończą: ile dni bez sprzedaży i ile marży na tydzień.',
        icon: PackageSearchIcon,
      },
      {
        path: salesPaths.negativeStock,
        title: 'Ujemne stany',
        description:
          'Towar ze stanem na minusie bez dostawy od 14 dni (albo w ogóle, albo z dostawą w okresie): sprzedaż pod złym EAN-em i pomieszane stany.',
        icon: CircleMinusIcon,
      },
      {
        path: salesPaths.articleList,
        title: 'Lista artykułów',
        description:
          'Dowolna lista z kartoteki: filtry po każdym polu, podział na rejony, rodziny i podrodziny, wybór kolumn. Wydruk i Excel.',
        icon: ListChecksIcon,
        fromDocuments: 'Z kartoteki i przyjęć PZ',
      },
    ],
  },
]

/**
 * Siatka bez pustych miejsc w ostatnim wierszu: 4 kolumny, a gdy liczba kafelków się w nie nie dzieli,
 * 3 kolumny (6 kafelków = 2 pełne wiersze). Przy 5 pierwszy kafelek jest podwójny (2 + 1, potem 3).
 */
function gridLayout(count: number) {
  if (count % 4 === 0 || count < 3) return { grid: 'xl:grid-cols-4', first: '' }
  if (count % 3 === 0) return { grid: 'xl:grid-cols-3', first: '' }
  if (count === 5) return { grid: 'xl:grid-cols-3', first: 'sm:col-span-2' }
  return { grid: 'xl:grid-cols-4', first: '' }
}

export function ReportsGrid({ storeId }: { storeId: string }) {
  const me = useCurrentUser()
  const { data } = useSalesReportsOverview(storeId)
  const coverage = !data
    ? ' '
    : data.lastSaleDate
      ? `Sprzedaż od ${formatDocumentDate(data.firstSaleDate!)} do ${formatDocumentDate(data.lastSaleDate)}`
      : 'Brak sprzedaży · wgraj raport w Imporcie danych'

  return (
    <div className="space-y-8">
      {REPORT_GROUPS.map((group) => {
        const reports = group.reports.filter((report) => !report.permission || hasPermission(me, report.permission))
        const layout = gridLayout(reports.length)
        return (
          <section key={group.title}>
            <h2 className="mb-3 text-base font-semibold">{group.title}</h2>
            <div className={cn('grid gap-3 sm:grid-cols-2', layout.grid)}>
              {reports.map((report, index) => (
                <Link
                  key={report.path}
                  to={report.path}
                  className={cn(
                    'group flex flex-col gap-3 rounded-xl border bg-card p-4 transition-[border-color,box-shadow] duration-150 outline-none',
                    'hover:border-foreground/20 hover:shadow-[0_2px_8px_-2px_rgb(0_0_0/0.08)] focus-visible:ring-3 focus-visible:ring-ring/50',
                    index === 0 && layout.first,
                  )}
                >
                  <div className="flex items-start justify-between gap-3">
                    <span className="flex size-10 items-center justify-center rounded-lg bg-muted text-foreground">
                      <report.icon aria-hidden className="size-5" />
                    </span>
                    <ChevronRightIcon
                      aria-hidden
                      className="size-4 text-muted-foreground transition-transform duration-150 group-hover:translate-x-0.5"
                    />
                  </div>
                  <div className="min-w-0">
                    <h3 className="font-semibold">{report.title}</h3>
                    <p className="mt-0.5 text-sm text-muted-foreground">{report.description}</p>
                  </div>
                  <p className="mt-auto text-sm text-muted-foreground tabular-nums">
                    {report.fromDocuments ?? coverage}
                  </p>
                </Link>
              ))}
            </div>
          </section>
        )
      })}
    </div>
  )
}
