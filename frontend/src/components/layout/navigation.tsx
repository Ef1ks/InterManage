import type { ReactNode } from 'react'
import {
  BadgePercentIcon,
  BanknoteIcon,
  ChefHatIcon,
  ClipboardCheckIcon,
  ClipboardListIcon,
  PackageXIcon,
  ShoppingCartIcon,
  BeefIcon,
  FlameIcon,
  CalendarClockIcon,
  MapIcon,
  RouteIcon,
  ScaleIcon,
  CookingPotIcon,
  CroissantIcon,
  DatabaseBackupIcon,
  DatabaseIcon,
  DownloadIcon,
  HandCoinsIcon,
  HashIcon,
  ListChecksIcon,
  MessageSquareWarningIcon,
  MegaphoneIcon,
  MessagesSquareIcon,
  NewspaperIcon,
  PackageCheckIcon,
  PackageIcon,
  ScanBarcodeIcon,
  ScrollTextIcon,
  SettingsIcon,
  ShieldIcon,
  StoreIcon,
  TagIcon,
  TruckIcon,
  CarrotIcon,
  UserRoundCheckIcon,
  UsersIcon,
  type LucideIcon,
} from 'lucide-react'

import { hasPermission } from '@/features/auth/api'
import { bakeryPath } from '@/features/bakery-check/paths'
import { recipesPath } from '@/features/deli-recipes/api'
import { basePath, meaPath } from '@/features/base-delivery/paths'
import { producePath } from '@/features/produce/api'
import { cadPriorityPath } from '@/features/cad-priority/paths'
import { pluPriorityPath } from '@/features/plu-priority/paths'
import { meaOnlinePath } from '@/features/mea/paths'
import { leafletLabelsPath, leafletPath } from '@/features/leaflet/paths'
import { CollectorFilesBadge } from '@/features/collectors/CollectorFilesBadge'
import { CollectorListsBadge } from '@/features/collectors/CollectorListsBadge'
import { SupplierReturnsBadge } from '@/features/supplier-returns/SupplierReturnsBadge'
import { supplierReturnsPath } from '@/features/supplier-returns/paths'
import { CollectorPromotionsBadge } from '@/features/collectors/CollectorPromotionsBadge'
import { collectorPaths } from '@/features/collectors/paths'
import { protocolEntryPath } from '@/features/protocol-entry/paths'
import { promoSetupPath } from '@/features/promo-setup/paths'
import { downloadsPath } from '@/features/downloads/paths'
import { changelogPath } from '@/features/changelog/paths'
import { PriceControlPendingBadge } from '@/features/data-entry/PriceControlPendingBadge'
import { DeliNewOrdersBadge } from '@/features/deli-order/DeliNewOrdersBadge'
import { FreshLeafletsBadge } from '@/features/leaflet/FreshLeafletsBadge'
import { NewDownloadsBadge } from '@/features/downloads/DownloadUpdatesBanner'
import { salesPaths } from '@/features/sales/paths'
import { shelfMapPaths } from '@/features/shelf-map/paths'
import { inventoryPath } from '@/features/store-inventory/paths'
import { stocktakePath } from '@/features/stocktake/paths'
import { PartnerInvitationsBadge } from '@/features/store-settings/PartnerInvitationsBadge'
import { TransfersBadge } from '@/features/transfers/TransfersBadge'
import { TimeAttentionBadge } from '@/features/staff-time/TimeAttentionBadge'
import { NewFeedbackBadge } from '@/features/feedback/FeedbackPage'
import { ChatUnreadBadge } from '@/features/chat/ChatPage'
import { useCurrentStore } from '@/features/stores/current-store'
import { TEAM_PATH } from '@/features/staff-team/api'
import { TOOL_ROUTES, usePermissionCategories } from '@/features/tools/categories'
import type { Me, PermissionCategoryInfo, StoreSummary, ToolCategory } from '@/lib/types'

/** Narzędzie w grupie: w zakładkach nad stroną i na kafelkach strony grupy. */
export type NavItem = {
  key: string
  path: string
  label: string
  description: string
  icon: LucideIcon
  /** Np. licznik nowych zamówień; w menu bocznym przy grupie. */
  badge?: ReactNode
  /** Nagłówek sekcji na stronie grupy; kolejne narzędzia z tą samą sekcją stoją razem. */
  section?: string
}

/** Główna kategoria w menu bocznym. Grupa z jednym dostępnym narzędziem prowadzi prosto do niego. */
export type NavGroup = {
  key: string
  path: string
  label: string
  description: string
  icon: LucideIcon
  items: NavItem[]
}

/** Narzędzie z kategorii uprawnień albo strona z własnym warunkiem dostępu (ustawienia, koszty garmażu). */
type ItemSpec =
  | {
      category: ToolCategory
      label?: string
      /** Opis w menu zamiast opisu uprawnienia (ten jest pisany pod Hierarchię). */
      description?: string
      badge?: (me: Me) => ReactNode
      section?: string
      /** Tylko w sklepie w trybie testowym (automatyzacje w budowie). */
      testOnly?: boolean
    }
  | (Omit<NavItem, 'badge'> & { visible: (me: Me) => boolean; badge?: (me: Me) => ReactNode })

type GroupSpec = Omit<NavGroup, 'items'> & { items: ItemSpec[] }

const canEditDocuments = (me: Me) => hasPermission(me, 'DOCUMENTS', 'EDIT')

const RECEIVING = 'Przyjęcie towaru'
const PURCHASE_CHECKS = 'Weryfikacja zakupów'
const ORDERS = 'Zamówienia'
const KITCHEN = 'Kuchnia (garmaż)'
const SMOKEHOUSE = 'Wędzarnia (rzeźnia)'
const PRODUCTION_REPORTS = 'Sprzedaż i koszty'
const SUPPLIER_LIST = 'Dostawcy'
const STOCK = 'Towar'
const STORE_DATA = 'Dane z systemu sklepu'
const STORE_SCOPE = 'Wybrany sklep'
const COMPANY_SCOPE = 'Firma'

/**
 * Kolejność grup i narzędzi w menu; kolejne narzędzie dopisujemy do pasującej grupy.
 * Klucze grup są zapisane w kolejności menu sklepu (`store_sidebar_settings`), więc istniejących nie zmieniamy.
 */
const GROUPS: GroupSpec[] = [
  {
    key: 'chat',
    path: '/czat',
    label: 'Czat',
    description: 'Czat sklepu, grupy i rozmowy z osobami z Twoich sklepów.',
    icon: MessagesSquareIcon,
    items: [
      {
        key: 'chat',
        path: '/czat',
        label: 'Czat',
        description: 'Czat sklepu, grupy i rozmowy z osobami z Twoich sklepów.',
        icon: MessagesSquareIcon,
        // Pisze każdy z dostępem do sklepu; zarządzanie grupami to CHAT:EDIT.
        visible: () => true,
        badge: () => <ChatUnreadBadge />,
      },
    ],
  },
  {
    key: 'assistant',
    path: TOOL_ROUTES.ASSISTANT.path,
    label: 'Asystent AI',
    description: 'Pytania o sprzedaż, zakupy i marżę zwykłymi zdaniami, z kartą artykułu obok odpowiedzi.',
    icon: TOOL_ROUTES.ASSISTANT.icon,
    items: [{ category: 'ASSISTANT' }],
  },
  {
    key: 'store-results',
    path: TOOL_ROUTES.STORE_RESULTS.path,
    label: 'Wyniki sklepów',
    description:
      'Wyniki wszystkich sklepów na jednej stronie: tydzień wobec roku wcześniej, cel marży i ostatni dzień.',
    icon: TOOL_ROUTES.STORE_RESULTS.icon,
    items: [{ category: 'STORE_RESULTS' }],
  },
  {
    key: 'documents',
    path: TOOL_ROUTES.DOCUMENTS.path,
    label: 'Dokumenty',
    description: 'Dokumenty magazynowe z systemu sklepu.',
    icon: TOOL_ROUTES.DOCUMENTS.icon,
    items: [{ category: 'DOCUMENTS' }],
  },
  {
    key: 'purchases',
    path: '/zakupy',
    label: 'Zakupy',
    description:
      'Zamówienie warzyw, przyjęcie towaru z faktur i z bazy, MM między sklepami, faktury KSeF, weryfikacja zakupów i dostawcy.',
    icon: PackageIcon,
    items: [
      {
        category: 'ORDERS',
        section: ORDERS,
        label: 'Zamówienie warzyw',
        description: 'Ile warzyw i owoców zamówić: ze sprzedaży, sezonu, promocji i strat.',
      },
      { category: 'DELIVERY_INTAKE', section: RECEIVING, testOnly: true },
      { category: 'TRANSFERS', section: RECEIVING, badge: () => <TransfersBadge /> },
      { category: 'DATA_ENTRY', section: RECEIVING, badge: () => <PriceControlPendingBadge /> },
      {
        key: 'base-delivery',
        section: RECEIVING,
        path: basePath,
        label: 'Dostawa z bazy',
        description: 'Dokument dostawy z bazy w tabeli: nośniki, krótkie terminy, kaucje, nowe artykuły i ceny.',
        icon: TruckIcon,
        visible: (me) => hasPermission(me, 'DATA_ENTRY'),
      },
      {
        key: 'produce',
        section: RECEIVING,
        path: producePath,
        label: 'Kontrola cen zakupów świeżych',
        description: 'Ceny warzyw i mięsa z lady z dostaw z bazy i faktur: Cena BL, marża i ceny w innych sklepach.',
        icon: CarrotIcon,
        visible: (me) => hasPermission(me, 'DATA_ENTRY'),
      },
      { category: 'KSEF_INVOICES', section: RECEIVING },
      {
        key: 'bakery-check',
        section: PURCHASE_CHECKS,
        path: bakeryPath,
        label: 'Weryfikacja piekarni',
        description: 'Ilości z dokumentów WZ kontra faktura z korektami i bon po korektach.',
        icon: CroissantIcon,
        // Bony i faktury są częścią tej pracy: wystarczy wprowadzanie danych, bez Dokumentów i KSeF.
        visible: (me) => hasPermission(me, 'DATA_ENTRY'),
      },
      { category: 'MEAT_PURCHASES', section: PURCHASE_CHECKS },
      {
        key: 'cad-priority',
        section: PURCHASE_CHECKS,
        path: cadPriorityPath,
        label: 'ITM8 z cadencier',
        description: 'Artykuły z cadencier, których ITM8 nie jest priorytetowy w kartotece sklepu.',
        icon: ListChecksIcon,
        visible: (me) => hasPermission(me, 'DATA_ENTRY'),
      },
      {
        key: 'plu-priority',
        section: PURCHASE_CHECKS,
        path: pluPriorityPath,
        label: 'PLU na kodach priorytetowych',
        description:
          'Artykuły z rejonów 32 i 33 bez kodu PLU na kodzie priorytetowym: makro przenosi albo zakłada PLU.',
        icon: ScaleIcon,
        visible: (me) => hasPermission(me, 'DATA_ENTRY'),
      },
      {
        key: 'supplier-returns',
        section: SUPPLIER_LIST,
        path: supplierReturnsPath,
        label: 'Zwroty do dostawcy',
        description: 'Towar do oddania z kolektora albo z Protokołów: stany, bon dostawy i korekty podpinane same.',
        icon: PackageXIcon,
        visible: (me) => hasPermission(me, 'DATA_ENTRY'),
        badge: () => <SupplierReturnsBadge />,
      },
      { category: 'SUPPLIERS', section: SUPPLIER_LIST },
      { category: 'SUPPLIER_OFFERS', section: SUPPLIER_LIST },
    ],
  },
  {
    key: 'promotions',
    path: '/promocje',
    label: 'Promocje',
    description: 'Gazetki z centrali, własne promocje, etykiety przy półce i kody MEA.',
    icon: BadgePercentIcon,
    items: [
      {
        key: 'leaflet',
        path: leafletPath,
        label: 'Opracowanie gazetki',
        description: 'Gazetka z centrali: artykuły z Mercalys, ceny promocji, etykiety i kody MEA.',
        icon: NewspaperIcon,
        visible: (me) => hasPermission(me, 'DATA_ENTRY'),
        badge: () => <FreshLeafletsBadge />,
      },
      {
        key: 'promo-setup',
        path: promoSetupPath,
        label: 'Ustaw promocje',
        description: 'Kilka promocji naraz: artykuły, okresy, ceny lub przeceny i ceny promocji dla programu sklepu.',
        icon: BadgePercentIcon,
        visible: (me) => hasPermission(me, 'DATA_ENTRY'),
      },
      {
        key: 'leaflet-labels',
        path: leafletLabelsPath,
        label: 'Etykieta z gazetki',
        description: 'Zeskanuj artykuł: jaką etykietę wydrukować i od kiedy do kiedy obowiązuje.',
        icon: TagIcon,
        visible: (me) => hasPermission(me, 'DATA_ENTRY') || hasPermission(me, 'INVENTORY'),
      },
      {
        key: 'mea-codes',
        path: meaPath,
        label: 'Kody MEA',
        description: 'Kody MEA z dokumentów bazy i gazetek, których jeszcze nie wpisano w Mercalys.',
        icon: HashIcon,
        visible: (me) => hasPermission(me, 'DATA_ENTRY'),
      },
      {
        key: 'mea-online',
        path: meaOnlinePath,
        label: 'Moduł MEA',
        description: 'Lista MEA z portalu Grupy Muszkieterów: gazetki i katalogi, okresy promocji i rezerwacji.',
        icon: MegaphoneIcon,
        visible: (me) => hasPermission(me, 'DATA_ENTRY'),
      },
    ],
  },
  {
    key: 'sales',
    path: TOOL_ROUTES.SALES.path,
    label: 'Raporty',
    description: 'Sprzedaż, marża i straty, weryfikacja zakupów, promocje, braki i zerówki.',
    icon: TOOL_ROUTES.SALES.icon,
    items: [{ category: 'SALES', label: 'Raporty' }],
  },
  {
    // Klucz zostaje „deli” (zapisana kolejność menu sklepu), a grupa to cała produkcja: garmaż, rzeźnia, potem cukiernia.
    key: 'deli',
    path: '/produkcja',
    label: 'Produkcja',
    description:
      'Kuchnia i wędzarnia: zamówienia działów, receptury z cenami, karty produkcji i HACCP, sprzedaż i koszty.',
    icon: ChefHatIcon,
    items: [
      // Kolejność pracy: zamówienia między działami, potem każdy dział od receptur do kart produkcji, na końcu
      // raporty sprzedaży i kosztów produkcji.
      { category: 'DELI_ORDERS', label: 'Zamówienia działów', section: ORDERS, badge: () => <DeliNewOrdersBadge /> },
      { category: 'DELI_PRICES', label: 'Receptury kuchni', section: KITCHEN },
      { category: 'DELI_PRODUCTION', label: 'Karty produkcji', section: KITCHEN },
      {
        key: 'deli-recipes',
        section: SMOKEHOUSE,
        path: recipesPath,
        label: 'Receptury wędzarni',
        description: 'Wyroby rzeźni ze składem, ceną i kosztem pracy, z podglądem sklepów zaprzyjaźnionych.',
        icon: FlameIcon,
        visible: (me) => hasPermission(me, 'BUTCHER_PRODUCTION'),
      },
      { category: 'BUTCHER_PRODUCTION', label: 'Karty HACCP', section: SMOKEHOUSE },
      {
        key: 'counter-report',
        section: PRODUCTION_REPORTS,
        path: salesPaths.counter,
        label: 'Raport lady',
        description: 'Mięso, garmaż i drób (24, 36, 46) w kilku sklepach naraz. Z wydrukiem.',
        icon: BeefIcon,
        visible: (me) => hasPermission(me, 'SALES'),
      },
      {
        key: 'deli-costs',
        section: PRODUCTION_REPORTS,
        path: salesPaths.deliCosts,
        label: 'Koszty garmażu',
        description: 'Sprzedaż garmażu (nomenklatura 36) z kosztem z protokołów reprezentacji.',
        icon: CookingPotIcon,
        visible: (me) => hasPermission(me, 'SALES'),
      },
    ],
  },
  {
    key: 'data',
    path: '/dane',
    label: 'Magazyn i dane',
    description: 'Kartoteka towarów, weryfikacja inwentury i codzienne raporty z systemu sklepu.',
    icon: DatabaseIcon,
    items: [
      { category: 'INVENTORY', section: STOCK },
      {
        key: 'inventory',
        section: STOCK,
        path: inventoryPath,
        label: 'Inwentaryzacja',
        description: 'Trwająca inwentura: numer z Mercalys, listy wgrane z kolektorów i policzone artykuły.',
        icon: PackageCheckIcon,
        visible: (me) => hasPermission(me, 'INVENTORY'),
      },
      {
        key: 'stocktake',
        section: STOCK,
        path: stocktakePath,
        label: 'Weryfikacja inwentury',
        description: 'Co przeliczyć przed zamknięciem inwentury: pomyłki plus/minus, niepoliczony towar i literówki.',
        icon: ClipboardCheckIcon,
        visible: (me) => hasPermission(me, 'INVENTORY'),
      },
      {
        key: 'protocol-entry',
        section: STOCK,
        path: protocolEntryPath,
        label: 'Protokoły',
        description:
          'Likwidacje, potrzeby sklepu, MM i inne protokoły: skanujesz EAN, wpisujesz ilość, zapisujesz plik.',
        icon: ClipboardListIcon,
        visible: (me) => hasPermission(me, 'DATA_ENTRY'),
      },
      { category: 'IMPORTS', section: STORE_DATA },
    ],
  },
  {
    key: 'shelf-map',
    path: shelfMapPaths.group,
    label: 'Mapa i daty ważności',
    description: 'Mapa sklepu 2D z półkami, daty ważności partii i poranny obchód na kolektorze.',
    icon: MapIcon,
    items: [
      { category: 'SHELF_MAP', label: 'Mapa sklepu' },
      {
        key: 'shelf-expiry',
        path: shelfMapPaths.expiry,
        label: 'Daty ważności',
        description: 'Partie z datami ważności: do sprawdzenia, prawdopodobnie sprzedane, przeceny i historia ruchów.',
        icon: CalendarClockIcon,
        visible: (me) => hasPermission(me, 'SHELF_MAP'),
      },
      {
        key: 'shelf-rounds',
        path: shelfMapPaths.rounds,
        label: 'Obchody',
        description: 'Alejki i odcinki w kolejności, wysyłane na kolektor do porannego obchodu.',
        icon: RouteIcon,
        visible: (me) => hasPermission(me, 'SHELF_MAP'),
      },
    ],
  },
  {
    key: 'collectors',
    path: collectorPaths.group,
    label: 'Kolektory',
    description: 'Listy i promocje z kolektorów, protokoły z nich i urządzenia sklepu.',
    icon: ScanBarcodeIcon,
    items: [
      {
        key: 'collector-lists',
        path: collectorPaths.lists,
        label: 'Dane z kolektorów',
        description: 'Listy po włożeniu kolektora na podstawkę: protokół, Excel, PDF i wydruk.',
        icon: ClipboardListIcon,
        visible: (me) => hasPermission(me, 'DATA_ENTRY'),
        badge: () => <CollectorListsBadge />,
      },
      {
        key: 'collector-inventories',
        path: collectorPaths.inventories,
        label: 'Inwentaryzacje',
        description: 'Z kolektorów i tabeli: wgrane do Mercalys i przygotowane na przyszłość, Excel, PDF i wydruk.',
        icon: ClipboardCheckIcon,
        visible: (me) => hasPermission(me, 'DATA_ENTRY'),
        badge: () => <CollectorFilesBadge kind="INVENTORY" />,
      },
      {
        key: 'collector-orders',
        path: collectorPaths.orders,
        label: 'Zamówienia',
        description: 'Z kolektorów: wgrane do Mercalys i przygotowane na później, Excel, PDF i wydruk.',
        icon: ShoppingCartIcon,
        visible: (me) => hasPermission(me, 'DATA_ENTRY'),
        badge: () => <CollectorFilesBadge kind="ORDER" />,
      },
      {
        key: 'collector-promotions',
        path: collectorPaths.promotions,
        label: 'Promocje z kolektorów',
        description: 'Promocje ustawione na kolektorze: do Ustaw promocje albo od razu w Mercalys z cenówkami.',
        icon: BadgePercentIcon,
        visible: (me) => hasPermission(me, 'DATA_ENTRY'),
        badge: () => <CollectorPromotionsBadge />,
      },
      {
        key: 'collector-devices',
        path: collectorPaths.devices,
        label: 'Urządzenia',
        description: 'Instalator, kod do połączenia, stan danych na kolektorach i drukarki Bluetooth.',
        icon: ScanBarcodeIcon,
        visible: (me) => hasPermission(me, 'INVENTORY', 'EDIT'),
      },
    ],
  },
  {
    key: 'store',
    path: '/zespol',
    label: 'Zespół',
    description: 'Kto jest w pracy, pracownicy, grafik, czas pracy i kadry.',
    icon: UsersIcon,
    items: [
      {
        key: 'team-now',
        path: TEAM_PATH,
        label: 'Aktualnie w pracy',
        description: 'Kto jest teraz w sklepie, działami, z liderem na górze. Wiadomość i telefon od razu.',
        icon: UserRoundCheckIcon,
        visible: (me) => me.seesTeam === true,
      },
      { category: 'STAFF' },
      { category: 'STAFF_SCHEDULE' },
      { category: 'STAFF_TIME', badge: () => <TimeAttentionBadge /> },
      { category: 'STAFF_RECORDS' },
    ],
  },
  {
    key: 'cash',
    path: '/kasy',
    label: 'Kasy',
    description: 'Raport kasowy: dokumenty KP i KW z wydrukiem i pieczątką sklepu.',
    icon: BanknoteIcon,
    items: [{ category: 'CASH_REPORT' }],
  },
  {
    key: 'settings',
    path: '/ustawienia',
    label: 'Ustawienia',
    description:
      'Ustawienia, hierarchia i dziennik wybranego sklepu oraz sklepy, użytkownicy, kopia zapasowa i pliki do pobrania.',
    icon: SettingsIcon,
    items: [
      {
        key: 'store-settings',
        section: STORE_SCOPE,
        path: '/ustawienia-sklepu',
        label: 'Ustawienia sklepu',
        description: 'Budżet rejonów, marże, ceny dostawców, sklepy zaprzyjaźnione, protokoły i zmiana cen.',
        icon: SettingsIcon,
        // Budżet i marże (sprzedaż), sklepy zaprzyjaźnione (dokumenty), pliki PROTO (też wprowadzanie danych i garmaż), agent.
        visible: (me) =>
          canEditDocuments(me) ||
          hasPermission(me, 'SALES', 'EDIT') ||
          hasPermission(me, 'DATA_ENTRY', 'EDIT') ||
          hasPermission(me, 'DELI_ORDERS', 'EDIT') ||
          hasPermission(me, 'STORE_AGENT'),
        badge: (me) => canEditDocuments(me) && <PartnerInvitationsBadge />,
      },
      {
        key: 'roles',
        section: STORE_SCOPE,
        path: '/ustawienia/hierarchia',
        label: 'Hierarchia i rangi',
        description: 'Kto jest pod kim w sklepie i co wolno każdej randze.',
        icon: ShieldIcon,
        visible: (me) => me.owner || hasPermission(me, 'STAFF'),
      },
      {
        category: 'ACCOUNTS',
        section: STORE_SCOPE,
        label: 'Użytkownicy',
        description: 'Konta z dostępem do sklepu i zakładanie kont pracownikom.',
      },
      { category: 'STORE_LOG', section: STORE_SCOPE },
      {
        key: 'stores',
        section: COMPANY_SCOPE,
        path: '/ustawienia/sklepy',
        label: 'Sklepy',
        description: 'Sklepy firmy: numer, nazwa, adres, NIP.',
        icon: StoreIcon,
        visible: (me) => me.owner,
      },
      {
        key: 'supplier-turnover',
        section: COMPANY_SCOPE,
        path: '/ustawienia/obroty-z-dostawcami',
        label: 'Obroty z dostawcami',
        description: 'Kolumny pliku obrotów z portalu i ich nomenklatura.',
        icon: HandCoinsIcon,
        visible: (me) => me.owner,
      },
      {
        key: 'backup',
        section: COMPANY_SCOPE,
        path: '/ustawienia/kopia-zapasowa',
        label: 'Kopia zapasowa',
        description: 'Codzienna kopia bazy na Dysk Google.',
        icon: DatabaseBackupIcon,
        visible: (me) => me.owner,
      },
      {
        key: 'downloads',
        section: COMPANY_SCOPE,
        path: downloadsPath,
        label: 'Do pobrania',
        description: 'Programy do zainstalowania na komputerze, np. RetiloDo.',
        icon: DownloadIcon,
        // Pobiera każdy zalogowany, więc Ustawienia widzi każdy (z samym tym kafelkiem bez innych uprawnień).
        visible: () => true,
        badge: () => <NewDownloadsBadge />,
      },
      {
        key: 'changelog',
        section: COMPANY_SCOPE,
        path: changelogPath,
        label: 'Lista zmian',
        description: 'Co nowego w aplikacji, na telefonie i w programach sklepu.',
        icon: ScrollTextIcon,
        visible: () => true,
      },
    ],
  },
  {
    key: 'feedback',
    path: '/zgloszenia',
    label: 'Zgłoszenia',
    description: 'Poprawki i błędy zgłoszone przez pracowników, ze zrzutami ekranu.',
    icon: MessageSquareWarningIcon,
    items: [
      {
        key: 'feedback',
        path: '/zgloszenia',
        label: 'Zgłoszenia',
        description: 'Poprawki i błędy zgłoszone przez pracowników, ze zrzutami ekranu.',
        icon: MessageSquareWarningIcon,
        visible: (me) => me.owner,
        badge: () => <NewFeedbackBadge />,
      },
    ],
  },
]

/** Dawne adresy stron grup (zakładki, historia przeglądarki) i dokąd prowadzą teraz. */
export const MOVED_GROUP_PATHS: Record<string, string> = { '/sklep': '/zespol', '/garmaz': '/produkcja' }

/** Wszystkie kategorie menu do ustawienia kolejności, także te, których ta osoba nie widzi. */
export type SidebarGroup = Pick<GroupSpec, 'key' | 'label' | 'icon'>
export const SIDEBAR_GROUPS: SidebarGroup[] = GROUPS.map(({ key, label, icon }) => ({ key, label, icon }))

/** Układa kategorie według zapisanej kolejności; kategorie spoza niej (np. nowe) idą na koniec w kolejności z `GROUPS`. */
export function orderByKeys<T extends { key: string }>(groups: T[], order: string[] = []): T[] {
  const place = (group: T) => {
    const index = order.indexOf(group.key)
    return index === -1 ? order.length : index
  }
  return [...groups].sort((a, b) => place(a) - place(b))
}

/** Ścieżki stron grup (bez grup, których ścieżka to od razu narzędzie, np. Sprzedaż). */
export const NAV_GROUP_PATHS = GROUPS.filter((group) =>
  group.items.every((item) => ('category' in item ? TOOL_ROUTES[item.category].path : item.path) !== group.path),
).map((group) => group.path)

function resolveItem(
  spec: ItemSpec,
  me: Me,
  categories: PermissionCategoryInfo[],
  store: StoreSummary | null,
): NavItem | null {
  if ('category' in spec) {
    const info = categories.find((category) => category.code === spec.category)
    if (!info || !hasPermission(me, spec.category)) return null
    if (spec.testOnly && !store?.testMode) return null
    const { path, icon } = TOOL_ROUTES[spec.category]
    return {
      key: spec.category,
      path,
      icon,
      label: spec.label ?? info.label,
      description: spec.description ?? info.description,
      badge: spec.badge?.(me),
      section: spec.section,
    }
  }
  if (!spec.visible(me)) return null
  const { visible: _visible, badge, ...item } = spec
  return { ...item, badge: badge?.(me) }
}

/** Grupy z narzędziami dostępnymi dla użytkownika w kolejności sklepu; puste grupy są pominięte. */
export function useNavGroups(me: Me): NavGroup[] {
  const { data: categories = [] } = usePermissionCategories()
  const store = useCurrentStore()
  return orderByKeys(GROUPS, store ? me.sidebarOrders[store.id] : undefined)
    .map((group) => ({
      ...group,
      items: group.items.map((spec) => resolveItem(spec, me, categories, store)).filter((item) => item !== null),
    }))
    .filter((group) => group.items.length > 0)
}

/** Grupa i narzędzie, w których jest ścieżka: najdłuższa pasująca ścieżka narzędzia (koszty garmażu leżą pod /raporty). */
export function locate(groups: NavGroup[], pathname: string): { group: NavGroup; item: NavItem | null } | null {
  let found: { group: NavGroup; item: NavItem | null } | null = null
  let length = -1
  const under = (path: string) => pathname === path || pathname.startsWith(`${path}/`)
  for (const group of groups) {
    for (const item of group.items) {
      if (under(item.path) && item.path.length > length) {
        found = { group, item }
        length = item.path.length
      }
    }
    if (pathname === group.path && group.path.length > length) {
      found = { group, item: null }
      length = group.path.length
    }
  }
  return found
}

/**
 * Strona aplikacji, do której należy ścieżka (narzędzie, a bez niego kategoria), bez względu na uprawnienia i
 * wczytanie listy kategorii: po niej okna aplikacji poznają, czy to to samo miejsce. Ścieżka spoza menu daje swój
 * pierwszy człon.
 */
const itemPath = (item: ItemSpec) => ('category' in item ? TOOL_ROUTES[item.category].path : item.path)

export function pageKey(pathname: string): string {
  if (pathname === '/') return 'dashboard'
  let found: string | null = null
  let length = -1
  const under = (path: string) => pathname === path || pathname.startsWith(`${path}/`)
  for (const group of GROUPS) {
    for (const item of group.items) {
      if (under(itemPath(item)) && itemPath(item).length > length) {
        found = `item:${itemPath(item)}`
        length = itemPath(item).length
      }
    }
    if (pathname === group.path && group.path.length > length) {
      found = `group:${group.key}`
      length = group.path.length
    }
  }
  return found ?? `path:${pathname.split('/').slice(0, 2).join('/')}`
}

/** Dokąd prowadzi grupa w menu: na stronę grupy, a przy jednym narzędziu prosto do niego. */
export const groupTarget = (group: NavGroup) => (group.items.length === 1 ? group.items[0] : group)
