import { type ReactNode, useMemo } from 'react'
import {
  BadgePercentIcon,
  PaletteIcon,
  BanknoteIcon,
  ChefHatIcon,
  ClipboardCheckIcon,
  ClipboardListIcon,
  PackageXIcon,
  ShoppingCartIcon,
  FlameIcon,
  FolderIcon,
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
import { REPORT_TILES } from '@/features/sales/report-tiles'
import { ALWAYS_VISIBLE_ITEM, arrange, type ArrangedGroup, type DefaultGroup } from '@/features/page-layout/arrange'
import { LAYOUT_ICONS } from '@/features/page-layout/icons'
import { groupPagePath, pageLayoutPath } from '@/features/page-layout/paths'
import { EMPTY_LAYOUT, type LayoutContent } from '@/features/page-layout/types'
import type { FindPageName } from '@/components/page-names'
import { shelfMapPaths } from '@/features/shelf-map/paths'
import { inventoryPath } from '@/features/store-inventory/paths'
import { stocktakePath } from '@/features/stocktake/paths'
import { PartnerInvitationsBadge } from '@/features/store-settings/PartnerInvitationsBadge'
import { TransfersBadge } from '@/features/transfers/TransfersBadge'
import { TimeAttentionBadge } from '@/features/staff-time/TimeAttentionBadge'
import { NewFeedbackBadge } from '@/features/feedback/FeedbackPage'
import { ChatUnreadBadge } from '@/features/chat/ChatPage'
import { PendingModulesBadge } from '@/features/store-roles/PendingModulesBadge'
import { STORE_SETTINGS_MODULES } from '@/features/store-settings/modules'
import { storeLabel, useCurrentStore } from '@/features/stores/current-store'
import { TEAM_PATH } from '@/features/staff-team/api'
import { TOOL_ROUTES, type ToolCategory, type ToolInfo, useTools } from '@/features/tools/categories'
import type { Me, StoreSummary } from '@/lib/types'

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
  /** Pod kafelkiem raportu: z czego się liczy. */
  source?: string
  /** Klucz kategorii, do której należy moduł stojący też w innej (np. Zakup mięsa w Raportach). */
  home?: string
}

/** Główna kategoria w menu bocznym. Grupa z jednym dostępnym narzędziem prowadzi prosto do niego. */
export type NavGroup = {
  key: string
  path: string
  label: string
  description: string
  icon: LucideIcon
  items: NavItem[]
  /** Kategoria dodana przez właściciela: w menu ma zawsze swoją nazwę, także z jednym modułem. */
  custom?: boolean
}

/** Narzędzie z kategorii uprawnień albo strona z własnym warunkiem dostępu (ustawienia, koszty garmażu). */
type ItemSpec =
  | {
      category: ToolCategory
      label?: string
      /** Opis w menu zamiast opisu modułu z tabeli uprawnień. */
      description?: string
      badge?: (me: Me) => ReactNode
      section?: string
      /** Tylko w sklepie w trybie testowym (automatyzacje w budowie). */
      testOnly?: boolean
      home?: string
    }
  /** Ten sam moduł drugi raz, w innej kategorii. */
  | { ref: string; section?: string }
  | (Omit<NavItem, 'badge'> & { visible: (me: Me) => boolean; badge?: (me: Me) => ReactNode })

type ModuleSpec = Exclude<ItemSpec, { ref: string }>

type GroupSpec = Omit<NavGroup, 'items' | 'custom'> & { items: ItemSpec[] }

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
 * To układ domyślny: właściciel zmienia go w każdym sklepie (`features/page-layout`), a zapisany układ wskazuje grupy i
 * narzędzia po kluczach, więc istniejących kluczy nie zmieniamy.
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
        visible: (me) => hasPermission(me, 'BASE_DELIVERY'),
      },
      {
        key: 'produce',
        section: RECEIVING,
        path: producePath,
        label: 'Kontrola cen zakupów świeżych',
        description: 'Ceny warzyw i mięsa z lady z dostaw z bazy i faktur: Cena BL, marża i ceny w innych sklepach.',
        icon: CarrotIcon,
        visible: (me) => hasPermission(me, 'PRODUCE_PRICES'),
      },
      { category: 'KSEF_INVOICES', section: RECEIVING },
      {
        key: 'bakery-check',
        section: PURCHASE_CHECKS,
        path: bakeryPath,
        label: 'Weryfikacja piekarni',
        description: 'Ilości z dokumentów WZ kontra faktura z korektami i bon po korektach.',
        icon: CroissantIcon,
        // Bony i faktury są częścią tej pracy: wystarczy ten moduł, bez Dokumentów i KSeF.
        visible: (me) => hasPermission(me, 'BAKERY_CHECK'),
      },
      { category: 'MEAT_PURCHASES', section: PURCHASE_CHECKS, home: 'purchases' },
      {
        key: 'cad-priority',
        section: PURCHASE_CHECKS,
        path: cadPriorityPath,
        label: 'ITM8 z cadencier',
        description: 'Artykuły z cadencier, których ITM8 nie jest priorytetowy w kartotece sklepu.',
        icon: ListChecksIcon,
        visible: (me) => hasPermission(me, 'CAD_PRIORITY'),
      },
      {
        key: 'plu-priority',
        section: PURCHASE_CHECKS,
        path: pluPriorityPath,
        label: 'PLU na kodach priorytetowych',
        description:
          'Artykuły z rejonów 32 i 33 bez kodu PLU na kodzie priorytetowym: makro przenosi albo zakłada PLU.',
        icon: ScaleIcon,
        visible: (me) => hasPermission(me, 'PLU_PRIORITY'),
      },
      {
        key: 'supplier-returns',
        section: SUPPLIER_LIST,
        path: supplierReturnsPath,
        label: 'Zwroty do dostawcy',
        description: 'Towar do oddania z kolektora albo z Protokołów: stany, bon dostawy i korekty podpinane same.',
        icon: PackageXIcon,
        visible: (me) => hasPermission(me, 'SUPPLIER_RETURNS'),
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
        visible: (me) => hasPermission(me, 'LEAFLET'),
        badge: () => <FreshLeafletsBadge />,
      },
      {
        key: 'promo-setup',
        path: promoSetupPath,
        label: 'Ustaw promocje',
        description: 'Kilka promocji naraz: artykuły, okresy, ceny lub przeceny i ceny promocji dla programu sklepu.',
        icon: BadgePercentIcon,
        visible: (me) => hasPermission(me, 'PROMO_SETUP'),
      },
      {
        key: 'leaflet-labels',
        path: leafletLabelsPath,
        label: 'Etykieta z gazetki',
        description: 'Zeskanuj artykuł: jaką etykietę wydrukować i od kiedy do kiedy obowiązuje.',
        icon: TagIcon,
        visible: (me) => hasPermission(me, 'LEAFLET_LABELS'),
      },
      {
        key: 'mea-codes',
        path: meaPath,
        label: 'Kody MEA',
        description: 'Kody MEA z dokumentów bazy i gazetek, których jeszcze nie wpisano w Mercalys.',
        icon: HashIcon,
        visible: (me) => hasPermission(me, 'MEA_CODES'),
      },
      {
        key: 'mea-online',
        path: meaOnlinePath,
        label: 'Moduł MEA',
        description: 'Lista MEA z portalu Grupy Muszkieterów: gazetki i katalogi, okresy promocji i rezerwacji.',
        icon: MegaphoneIcon,
        visible: (me) => hasPermission(me, 'MEA_ONLINE'),
      },
    ],
  },
  {
    key: 'sales',
    path: TOOL_ROUTES.SALES.path,
    label: 'Raporty',
    description: 'Sprzedaż, marża i straty, weryfikacja zakupów, promocje, braki i zerówki.',
    icon: TOOL_ROUTES.SALES.icon,
    // Każdy raport jest osobnym modułem; adres należy do strony Raporty, która sama składa kafelki.
    items: REPORT_TILES.map((tile) =>
      'ref' in tile
        ? tile
        : {
            ...tile,
            home: tile.key === 'REPORT_COUNTER' ? 'deli' : undefined,
            visible: (me: Me) => hasPermission(me, tile.key),
          },
    ),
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
        visible: (me) => hasPermission(me, 'SMOKEHOUSE_RECIPES'),
      },
      { category: 'BUTCHER_PRODUCTION', label: 'Karty HACCP', section: SMOKEHOUSE },
      { ref: 'REPORT_COUNTER', section: PRODUCTION_REPORTS },
      {
        key: 'deli-costs',
        section: PRODUCTION_REPORTS,
        path: salesPaths.deliCosts,
        label: 'Koszty garmażu',
        description: 'Sprzedaż garmażu (nomenklatura 36) z kosztem z protokołów reprezentacji.',
        icon: CookingPotIcon,
        visible: (me) => hasPermission(me, 'REPORT_DELI_COSTS'),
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
        visible: (me) => hasPermission(me, 'INVENTORY_COUNT'),
      },
      {
        key: 'stocktake',
        section: STOCK,
        path: stocktakePath,
        label: 'Weryfikacja inwentury',
        description: 'Co przeliczyć przed zamknięciem inwentury: pomyłki plus/minus, niepoliczony towar i literówki.',
        icon: ClipboardCheckIcon,
        visible: (me) => hasPermission(me, 'STOCKTAKE'),
      },
      {
        key: 'protocol-entry',
        section: STOCK,
        path: protocolEntryPath,
        label: 'Protokoły',
        description:
          'Likwidacje, potrzeby sklepu, MM i inne protokoły: skanujesz EAN, wpisujesz ilość, zapisujesz plik.',
        icon: ClipboardListIcon,
        visible: (me) => hasPermission(me, 'PROTOCOL_ENTRY'),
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
        visible: (me) => hasPermission(me, 'SHELF_EXPIRY'),
      },
      {
        key: 'shelf-rounds',
        path: shelfMapPaths.rounds,
        label: 'Obchody',
        description: 'Alejki i odcinki w kolejności, wysyłane na kolektor do porannego obchodu.',
        icon: RouteIcon,
        visible: (me) => hasPermission(me, 'SHELF_ROUNDS'),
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
        visible: (me) => hasPermission(me, 'COLLECTOR_LISTS'),
        badge: () => <CollectorListsBadge />,
      },
      {
        key: 'collector-inventories',
        path: collectorPaths.inventories,
        label: 'Inwentaryzacje',
        description: 'Z kolektorów i tabeli: wgrane do Mercalys i przygotowane na przyszłość, Excel, PDF i wydruk.',
        icon: ClipboardCheckIcon,
        visible: (me) => hasPermission(me, 'COLLECTOR_INVENTORIES'),
        badge: () => <CollectorFilesBadge kind="INVENTORY" />,
      },
      {
        key: 'collector-orders',
        path: collectorPaths.orders,
        label: 'Zamówienia',
        description: 'Z kolektorów: wgrane do Mercalys i przygotowane na później, Excel, PDF i wydruk.',
        icon: ShoppingCartIcon,
        visible: (me) => hasPermission(me, 'COLLECTOR_ORDERS'),
        badge: () => <CollectorFilesBadge kind="ORDER" />,
      },
      {
        key: 'collector-promotions',
        path: collectorPaths.promotions,
        label: 'Promocje z kolektorów',
        description: 'Promocje ustawione na kolektorze: do Ustaw promocje albo od razu w Mercalys z cenówkami.',
        icon: BadgePercentIcon,
        visible: (me) => hasPermission(me, 'COLLECTOR_PROMOTIONS'),
        badge: () => <CollectorPromotionsBadge />,
      },
      {
        key: 'collector-devices',
        path: collectorPaths.devices,
        label: 'Urządzenia',
        description: 'Instalator, kod do połączenia, stan danych na kolektorach i drukarki Bluetooth.',
        icon: ScanBarcodeIcon,
        visible: (me) => hasPermission(me, 'COLLECTOR_DEVICES'),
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
        // Każde ustawienie należy do Zarządzania swoim modułem.
        visible: (me) =>
          STORE_SETTINGS_MODULES.some((module) => hasPermission(me, module, 'EDIT')) ||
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
        visible: (me) => me.owner || hasPermission(me, 'HIERARCHY'),
        badge: (me) => me.owner && <PendingModulesBadge />,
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
        key: ALWAYS_VISIBLE_ITEM,
        section: COMPANY_SCOPE,
        path: pageLayoutPath,
        label: 'Wygląd i nazwy',
        description: 'Menu, układ kafelków, nazwy, opisy i ikony: w tym sklepie albo we wszystkich.',
        icon: PaletteIcon,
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

const itemKey = (spec: ItemSpec) => ('ref' in spec ? spec.ref : 'category' in spec ? spec.category : spec.key)
const itemPath = (spec: ModuleSpec) => ('category' in spec ? TOOL_ROUTES[spec.category].path : spec.path)

/** Wszystkie moduły po kluczu, bez względu na kategorię. */
const MODULES = new Map(
  GROUPS.flatMap((group) => group.items).flatMap((spec) => ('ref' in spec ? [] : [[itemKey(spec), spec] as const])),
)

const DEFAULT_GROUPS: DefaultGroup[] = GROUPS.map((group) => {
  const sections: DefaultGroup['sections'] = []
  for (const item of group.items) {
    const section = sections.find(({ title }) => title === item.section)
    if (section) section.items.push(itemKey(item))
    else sections.push({ title: item.section, items: [itemKey(item)] })
  }
  return { key: group.key, label: group.label, description: group.description, sections }
})

/** Ścieżki stron grup (bez Raportów z własną stroną i grup, których ścieżka to od razu narzędzie, np. Dokumenty). */
export const NAV_GROUP_PATHS = GROUPS.filter((group) => group.key !== 'sales' && !isModulePath(group.path)).map(
  (group) => group.path,
)

function isModulePath(path: string) {
  return [...MODULES.values()].some((spec) => itemPath(spec) === path)
}

/** Zapisany wygląd sklepu (bez niego domyślny). */
export function useLayoutContent(me: Me): LayoutContent {
  const store = useCurrentStore()
  return (store && me.pageLayouts?.layouts[me.pageLayouts.stores[store.id]]) || EMPTY_LAYOUT
}

const arranged = new WeakMap<LayoutContent, ArrangedGroup[]>()

/** Wszystkie kategorie w kolejności układu, także ukryte i te, których ta osoba nie widzi. */
export function arrangeGroups(content: LayoutContent): ArrangedGroup[] {
  let groups = arranged.get(content)
  if (!groups) arranged.set(content, (groups = arrange(content, DEFAULT_GROUPS)))
  return groups
}

export function groupIcon(group: Pick<ArrangedGroup, 'key' | 'icon'>): LucideIcon {
  return (
    (group.icon && LAYOUT_ICONS[group.icon]?.icon) || GROUPS.find(({ key }) => key === group.key)?.icon || FolderIcon
  )
}

/** Moduł bez względu na uprawnienia i układ: nazwa, opis i ikona domyślne. */
function defaultItem(key: string, tools: ToolInfo[]): (NavItem & { spec: ModuleSpec }) | null {
  const spec = MODULES.get(key)
  if (!spec) return null
  if ('category' in spec) {
    const info = tools.find((tool) => tool.code === spec.category)
    if (!info) return null
    return {
      key,
      path: itemPath(spec),
      icon: TOOL_ROUTES[spec.category].icon,
      label: spec.label ?? info.label,
      description: spec.description ?? info.description,
      home: spec.home,
      spec,
    }
  }
  const { path, icon, label, description, home, source } = spec
  return { key, path, icon, label, description, home, source, spec }
}

/** Moduły z domyślnymi nazwami do edytora wyglądu, wszystkie bez względu na uprawnienia. */
export function useDefaultItems() {
  const { data: tools = [] } = useTools()
  return (key: string): NavItem | null => defaultItem(key, tools)
}

function canOpen(spec: ModuleSpec, me: Me, store: StoreSummary | null) {
  if (!('category' in spec)) return spec.visible(me)
  return hasPermission(me, spec.category) && (!spec.testOnly || store?.testMode === true)
}

export const withOverride = (item: NavItem, own: LayoutContent['items'][string] | undefined): NavItem =>
  own
    ? {
        ...item,
        label: own.label ?? item.label,
        description: own.description ?? item.description,
        icon: (own.icon && LAYOUT_ICONS[own.icon]?.icon) || item.icon,
      }
    : item

/**
 * Grupy z narzędziami dostępnymi dla użytkownika w układzie sklepu; puste grupy są pominięte. {@code withHidden}: także
 * to, co właściciel ukrył w menu (ukrycie nie zabiera dostępu, więc strona otwarta z linku ma swoją nazwę).
 */
export function useNavGroups(me: Me, { withHidden = false } = {}): NavGroup[] {
  const { data: tools = [] } = useTools()
  const store = useCurrentStore()
  const content = useLayoutContent(me)
  const groups = arrangeGroups(content)
  const contains = (groupKey: string | undefined, key: string) =>
    groups.some((group) => group.key === groupKey && group.sections.some(({ items }) => items.includes(key)))

  return (
    groups
      .filter((group) => withHidden || !group.hidden)
      .map((group): NavGroup => {
        const items = group.sections.flatMap((section) =>
          section.items.flatMap((key): NavItem[] => {
            const found = defaultItem(key, tools)
            if (!found || !canOpen(found.spec, me, store)) return []
            if (!withHidden && key !== ALWAYS_VISIBLE_ITEM && content.items[key]?.hidden) return []
            const { spec, ...item } = found
            return [
              {
                ...withOverride(item, content.items[key]),
                badge: spec.badge?.(me),
                section: section.title,
                home: contains(item.home, key) ? item.home : undefined,
              },
            ]
          }),
        )
        const path = GROUPS.find(({ key }) => key === group.key)?.path
        // Adres grupy, który jest stroną narzędzia (Dokumenty), zostaje przy narzędziu, gdy dojdą do niej inne.
        const single = group.sections.reduce((count, section) => count + section.items.length, 0) === 1
        const ownPage = path && (single || !isModulePath(path))
        return {
          key: group.key,
          label: group.label,
          description: group.description,
          icon: groupIcon(group),
          custom: group.custom,
          path: ownPage ? path : groupPagePath(group.key),
          items,
        }
      })
      // Same moduły z innych kategorii nie tworzą drugiej pozycji w menu (np. Raporty przy samym Raporcie lady).
      .filter((group) => group.items.some((item) => !item.home || item.home === group.key))
  )
}

/** Nazwy nadane przez właściciela do nagłówków stron, po adresie. */
export function usePageNames(me: Me): FindPageName {
  const { data: tools = [] } = useTools()
  const store = useCurrentStore()
  const content = useLayoutContent(me)
  return useMemo(() => {
    const named = Object.entries(content.items).flatMap(([key, own]) => {
      const item = own.label || own.description ? defaultItem(key, tools) : null
      return item ? [{ item, own }] : []
    })
    return (pathname, title) => {
      const found = named.find(
        ({ item }) => pathname === item.path || (pathname.startsWith(`${item.path}/`) && title === item.label),
      )
      if (!found) return undefined
      const { label, description } = found.own
      return { label, description, store: store ? storeLabel(store) : undefined }
    }
  }, [content, tools, store])
}

/** Grupa i narzędzie, w których jest ścieżka: najdłuższa pasująca ścieżka narzędzia (koszty garmażu leżą pod /raporty). */
export function locate(groups: NavGroup[], pathname: string): { group: NavGroup; item: NavItem | null } | null {
  let found: { group: NavGroup; item: NavItem | null } | null = null
  let length = -1
  const under = (path: string) => pathname === path || pathname.startsWith(`${path}/`)
  for (const group of groups) {
    for (const item of group.items) {
      // Moduł stojący w dwóch kategoriach podświetla swoją, nie tę, która go tylko powtarza.
      const better = item.path.length > length || (item.path.length === length && item.home === group.key)
      if (under(item.path) && better) {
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
export function pageKey(pathname: string): string {
  if (pathname === '/') return 'dashboard'
  let found: string | null = null
  let length = -1
  const under = (path: string) => pathname === path || pathname.startsWith(`${path}/`)
  const consider = (path: string) => {
    if (!under(path) || path.length <= length) return
    found = `item:${path}`
    length = path.length
  }
  for (const group of GROUPS) {
    // Raporty to jedno miejsce: kolejny raport otwiera się w tej samej karcie.
    if (group.key === 'sales') {
      consider(group.path)
      continue
    }
    for (const spec of group.items) {
      const module = MODULES.get(itemKey(spec))
      if (module) consider(itemPath(module))
    }
    if (pathname === group.path && group.path.length > length) {
      found = `group:${group.key}`
      length = group.path.length
    }
  }
  return found ?? `path:${pathname.split('/').slice(0, 2).join('/')}`
}

/** Dokąd prowadzi grupa w menu: na stronę grupy, a przy jednym narzędziu prosto do niego. */
export function groupTarget(group: NavGroup): Pick<NavItem, 'path' | 'icon' | 'label'> {
  if (group.items.length !== 1) return group
  return group.custom ? { path: group.items[0].path, icon: group.icon, label: group.label } : group.items[0]
}
