import type { PageLayouts } from '@/features/page-layout/types'

/** Typy odpowiadające DTO z backendu (com.intermanage.backend). */

/** Dostęp do dowolnego raportu i do dowolnego narzędzia danych: wynikają z modułów, nie nadaje się ich. */
type DerivedPermission = 'SALES' | 'DATA_TOOLS'

/** Moduł z tabeli uprawnień: pozycja menu albo raport (PermissionCategory.java). */
export type PermissionModule =
  | 'DASHBOARD'
  | 'STORE_RESULTS'
  | 'ASSISTANT'
  | 'CHAT'
  | 'DOCUMENTS'
  | 'ORDERS'
  | 'DELIVERY_INTAKE'
  | 'TRANSFERS'
  | 'DATA_ENTRY'
  | 'BASE_DELIVERY'
  | 'PRODUCE_PRICES'
  | 'BAKERY_CHECK'
  | 'CAD_PRIORITY'
  | 'PLU_PRIORITY'
  | 'SUPPLIER_RETURNS'
  | 'KSEF_INVOICES'
  | 'MEAT_PURCHASES'
  | 'SUPPLIERS'
  | 'SUPPLIER_OFFERS'
  | 'LEAFLET'
  | 'PROMO_SETUP'
  | 'LEAFLET_LABELS'
  | 'MEA_CODES'
  | 'MEA_ONLINE'
  | 'REPORT_PERIOD_SUMMARY'
  | 'REPORT_PERIOD_SALES'
  | 'REPORT_DAILY_SALES'
  | 'REPORT_TODAY_SALES'
  | 'REPORT_HOURLY_SALES'
  | 'REPORT_COMPARISON'
  | 'REPORT_DEPARTMENT_GROWTH'
  | 'REPORT_TOP_SALES'
  | 'REPORT_PRICE_OPPORTUNITIES'
  | 'REPORT_TILL_PRICES'
  | 'REPORT_RECEIPTS'
  | 'REPORT_BASE_PURCHASES'
  | 'REPORT_OVERPAYMENTS'
  | 'REPORT_STORE_ARTICLES'
  | 'REPORT_LOW_MARGINS'
  | 'REPORT_SHELF_PRICES'
  | 'REPORT_SUPPLIER_TURNOVER'
  | 'REPORT_LOYALTY'
  | 'REPORT_MISSING_ASSORTMENT'
  | 'REPORT_CURRENT_PROMOTIONS'
  | 'REPORT_PROMOTIONS'
  | 'REPORT_GRATIS'
  | 'REPORT_PROTOCOLS'
  | 'REPORT_ZERO_STOCK'
  | 'REPORT_SLOW_MOVING'
  | 'REPORT_STOCK_GAPS'
  | 'REPORT_NEGATIVE_STOCK'
  | 'REPORT_ARTICLE_LIST'
  | 'DELI_ORDERS'
  | 'DELI_PRICES'
  | 'DELI_PRODUCTION'
  | 'SMOKEHOUSE_RECIPES'
  | 'BUTCHER_PRODUCTION'
  | 'REPORT_COUNTER'
  | 'REPORT_DELI_COSTS'
  | 'INVENTORY'
  | 'INVENTORY_COUNT'
  | 'STOCKTAKE'
  | 'PROTOCOL_ENTRY'
  | 'IMPORTS'
  | 'ARTICLE_CHANGES'
  | 'SHELF_MAP'
  | 'SHELF_EXPIRY'
  | 'SHELF_ROUNDS'
  | 'COLLECTOR_LISTS'
  | 'COLLECTOR_INVENTORIES'
  | 'COLLECTOR_ORDERS'
  | 'COLLECTOR_PROMOTIONS'
  | 'COLLECTOR_DEVICES'
  | 'STAFF'
  | 'STAFF_SCHEDULE'
  | 'STAFF_TIME'
  | 'STAFF_RECORDS'
  | 'CASH_REPORT'
  | 'HIERARCHY'
  | 'ACCOUNTS'
  | 'STORE_LOG'
  | 'STORE_AGENT'

export type PermissionCategory = PermissionModule | DerivedPermission

export type PermissionLevel = 'VIEW' | 'EDIT'

export type Permissions = Partial<Record<PermissionCategory, PermissionLevel>>

export type Me = {
  id: string
  username: string
  displayName: string
  email: string | null
  roleName: string
  owner: boolean
  permissions: Permissions
  /** Nowe konto albo hasło tymczasowe: zanim zrobi cokolwiek innego, musi ustawić własne hasło. */
  passwordChangeRequired: boolean
  /** Sklepy do wyboru w przełączniku: właściciel wszystkie aktywne, pracownik przypisane aktywne. */
  stores: StoreSummary[]
  /** Wygląd i nazwy ustawione przez właściciela (id sklepu → wersja → układ); sklep bez wpisu ma domyślne. */
  pageLayouts?: PageLayouts
  /** Własne zdjęcie w tle aplikacji tego konta (Moje konto), `null` = bez zdjęcia. */
  background: UserBackground | null
  /** Zdjęcie profilowe tego konta (Moje konto), `null` = inicjały. */
  avatar: UserAvatar | null
  /** Po tylu minutach bez ruchu myszy i klawiatury konto się blokuje (wraca po PIN-ie), `null` = bez blokady. */
  idleLockMinutes: number | null
  /**
   * Konto zleca zadania w bieżącym sklepie: właściciel i Aderon zawsze, inni z kimś pod sobą w hierarchii albo po
   * włączeniu przez właściciela (Ustawienia → Użytkownicy).
   */
  canAssignTasks: boolean
  /** Uprawnienia w każdym sklepie (ranga konta w sklepie). `permissions` to już uprawnienia bieżącego sklepu. */
  storePermissions: Record<string, Permissions>
  /** Ranga konta w sklepie (id sklepu → nazwa rangi). */
  storeRoles: Record<string, string>
  /** Sklepy, w których konto jest Aderonem (właściciel wszystkie). */
  adminStores?: string[]
  /** Sklepy, w których konto zleca zadania. */
  taskAssignStores: string[]
  /** Sklepy, w których konto widzi liderów i „Aktualnie w pracy” (od zastępcy kierownika w górę). */
  teamStores?: string[]
  /** To samo dla wybranego sklepu, liczone w przeglądarce (`inStore`). */
  seesTeam?: boolean
  /** Sklepy z włączoną mapą sklepu i datami ważności (włącza właściciel). */
  shelfMapStores?: string[]
  /** Pasek i licznik nowych wersji programów z „Do pobrania” (Moje konto, domyślnie wyłączone). */
  downloadNotifications?: boolean
}

/** Drugi krok logowania: aplikacja uwierzytelniająca albo kod na e-mail. */
export type TwoFactorMethod = 'TOTP' | 'EMAIL'

/** Hasło się zgadza, ale konto ma weryfikację dwuetapową: trzeba jeszcze podać kod. */
export type TwoFactorChallenge = {
  twoFactorRequired: true
  /** Token kroku, wraca z kodem. */
  challenge: string
  method: TwoFactorMethod
  /** Zakryty adres, na który poszedł kod (przy `EMAIL`). */
  destination: string | null
  expiresAt: string
}

/** Weryfikacja dwuetapowa własnego konta (Moje konto). */
export type TwoFactorStatus = {
  /** `null` = wyłączona. */
  method: TwoFactorMethod | null
  enabledAt: string | null
  email: string | null
}

/** Połączenie aplikacji uwierzytelniającej: kod QR albo klucz do przepisania. */
export type TotpSetup = {
  secret: string
  uri: string
  qrSvg: string
  account: string
}

export type UserBackground = {
  id: string
  /** Adres pliku: publiczny z CDN (R2) albo backendu dla starszych zdjęć z bazy. */
  url: string
  /** Ile procent zdjęcia przesłania kolor tła pod treścią (0-95), żeby tekst był czytelny. */
  veilPercent: number
}

export type UserAvatar = {
  id: string
  /** Adres pliku: publiczny z CDN (R2) albo backendu dla zdjęć z bazy. */
  url: string
}

export type AvatarChange = {
  avatar: UserAvatar | null
  /** Zdjęcie, które przestało obowiązywać, do „Przywróć”. */
  previousId: string | null
}

/** Czego wymaga przejście na konto zalogowane w tle: nic (właściciel konta wyłączył PIN), PIN albo hasło. */
export type SwitchUnlock = 'NONE' | 'PIN' | 'PASSWORD'

/** Konto zalogowane w tle w tej przeglądarce (Zmień konto). */
export type SwitchAccount = {
  id: string
  displayName: string
  username: string
  avatar: UserAvatar | null
  unlock: SwitchUnlock
  /** Liczba cyfr PIN-u: po jej wpisaniu konto przełącza się samo (puste = trzeba kliknąć „Przełącz”). */
  pinLength: number | null
}

/** Własne automatyczne wylogowywanie (Moje konto). */
export type AutoLogout = {
  enabled: boolean
  /** Po ilu minutach bez ruchu. */
  minutes: number | null
  /** Także o `workdayLockAt` (GG:MM); `null` = aplikacja nie ma tej godziny. */
  workdayLock: boolean
  workdayLockAt: string | null
}

/** PIN do przełączania na to konto (Moje konto). */
export type PinSettings = {
  hasPin: boolean
  pinRequired: boolean
}

export type BackgroundChange = {
  background: UserBackground | null
  /** Zdjęcie, które przestało obowiązywać, do „Przywróć”. */
  previousId: string | null
}

export type StoreSummary = {
  id: string
  /** Numer punktu sprzedaży z systemu Intermarché, np. 10023. */
  number: string
  name: string
  active: boolean
  /** Tryb testowy (przełącznik właściciela): automatyzacje w budowie, np. przyjęcie dostaw, działają tylko tu. */
  testMode: boolean
}

export type Store = StoreSummary & {
  address: string | null
  /** NIP firmy, do której należy sklep; po nim KSeF łączy sklepy jednej firmy. */
  nip: string | null
  /** Pracownicy z przypisanym sklepem (bez właścicieli, którzy widzą wszystkie). */
  userCount: number
  createdAt: string
}

export type StoreRequest = {
  number: string
  name: string
  address: string
  nip: string
  active: boolean
  /** Brak = bez zmian. */
  testMode?: boolean
}

export type PermissionCategoryInfo = {
  code: PermissionModule
  label: string
  description: string
  /** Kategoria w tabeli uprawnień, w kolejności z listy. */
  group: string
  groupLabel: string
  /** Moduł ma Zarządzanie; bez niego tylko Brak i Użytkowanie. */
  manageable: boolean
  /** Nowy moduł, któremu właściciel nie ustawił jeszcze uprawnień. */
  pending: boolean
}

/** Ranga w hierarchii sklepu: rola z uprawnieniami, ułożona od najwyższej. */
export type StoreRole = {
  id: string
  /** Ten sam w każdym sklepie (np. MANAGER): po nim stanowiska wskazują rangę, a przesłana hierarchia się łączy. */
  key: string
  name: string
  description: string | null
  /** Aderon: wszystko w obrębie sklepu, zawsze na górze. */
  admin: boolean
  /** Poza hierarchią (Księgowość, Kadry): same uprawnienia, bez nikogo pod sobą. */
  outsideHierarchy: boolean
  position: number
  permissions: Permissions
  userCount: number
  /** Osoba może zmienić nazwę i uprawnienia (ranga niżej od jej własnej, albo właściciel i Aderon). */
  editable: boolean
  deletable: boolean
  /** Osoba może nadać tę rangę kontu. */
  grantable: boolean
}

export type StoreRoleOffer = {
  id: string
  storeId: string
  storeNumber: string
  storeName: string
  roleNames: string[]
  createdAt: string
  createdBy: string | null
}

export type StoreRoles = {
  roles: StoreRole[]
  /** Ranga pytającego w tym sklepie; null = właściciel albo brak rangi. */
  myRoleId: string | null
  /** Właściciel albo Aderon: cała hierarchia, przesyłanie i przyjmowanie. */
  admin: boolean
  /** Może zmieniać rangi pod swoją (Zarządzanie Hierarchią). */
  canEdit: boolean
  incoming: StoreRoleOffer[]
  outgoing: StoreRoleOffer[]
}

export type StoreRoleRequest = {
  name: string
  description: string
  outsideHierarchy?: boolean
  permissions: Permissions
}

export type User = {
  id: string
  username: string
  displayName: string
  email: string | null
  /** Rangi w sklepach jednym napisem (właściciel: „Właściciel”). */
  roleName: string | null
  owner: boolean
  enabled: boolean
  /** Zaproszony, ale jeszcze nie kliknął linku aktywacyjnego. */
  pendingActivation: boolean
  storeIds: string[]
  /** Ranga w każdym przypisanym sklepie (id sklepu → id rangi). */
  storeRoles: Record<string, string>
  /** Stanowisko z panelu Pracownicy; to ono ustala rangę konta w jego sklepie. */
  positionName: string | null
  /** Właściciel włączył temu kontu zlecanie zadań (właściciel zleca zawsze). */
  canAssignTasks: boolean
  /** Weryfikacja dwuetapowa konta, `null` = wyłączona. */
  twoFactorMethod?: TwoFactorMethod | null
  createdAt: string
}

/** Konto z dostępem do sklepu (Użytkownicy sklepu). */
export type StoreUser = {
  id: string
  displayName: string
  username: string
  email: string | null
  owner: boolean
  enabled: boolean
  pendingActivation: boolean
  /** Ranga w tym sklepie („Właściciel” dla właściciela aplikacji), brak = bez rangi. */
  rankName: string | null
  /** Wpis w Pracownikach tego sklepu (do ponownego linku aktywacyjnego). */
  employeeId: string | null
  positionName: string | null
  /** Numer innego sklepu, w którym konto pracuje na stanowisku. */
  positionStoreNumber: string | null
  createdAt: string
  /** Oglądający stoi wyżej w hierarchii sklepu: może zmienić stanowisko (a nim rangę) albo je przypisać. */
  manageable: boolean
}

export type StaffDay = 'MONDAY' | 'TUESDAY' | 'WEDNESDAY' | 'THURSDAY' | 'FRIDAY' | 'SATURDAY' | 'SUNDAY'

/** Godziny pracy jako GG:MM; koniec przed początkiem to zmiana przez północ. */
export type StaffShift = {
  dayOfWeek: StaffDay
  start: string
  end: string
}

export type StaffPosition = {
  id: string
  departmentId: string
  name: string
  roleId: string
  roleName: string
  /** Godziny do wyboru przy pracowniku, w sklepie z adresu (każdy sklep ma swoje). */
  shifts: StaffShift[]
  employeeCount: number
}

export type StaffDepartment = {
  id: string
  name: string
  positions: StaffPosition[]
}

export type StaffEmployee = {
  id: string
  /** Puste = pracownik bez konta w aplikacji (samo imię i nazwisko). */
  userId: string | null
  hasAccount: boolean
  displayName: string
  username: string | null
  email: string | null
  enabled: boolean
  pendingActivation: boolean
  /** Konto właściciela: stanowisko nie zmienia jego roli. */
  ownerAccount: boolean
  roleName: string
  /** Sklep firmy, w którym pracuje teraz. */
  storeId: string
  storeNumber: string
  storeName: string
  departmentId: string
  departmentName: string
  positionId: string
  positionName: string
  /** Stałe godziny; mogą być spoza godzin stanowiska. */
  shifts: StaffShift[]
  createdAt: string
  /** Koniec pracy w sklepie; da się cofnąć. */
  endedAt: string | null
  /** Stanowiska działu poza stałym, na których pracownik może pracować w poszczególne dni (grafik). */
  extraPositionIds: string[]
  /** Numer do dzwonienia z pulpitu; pusty = numer z profilu w czacie, jeśli osoba go podała. */
  phone: string | null
}

export type StaffTreeNode = {
  kind: 'DEPARTMENT' | 'POSITION'
  id: string
  parentId: string | null
  name: string
  leaderId: string | null
  deputyId: string | null
  /** Lider działu jest na pulpicie. */
  pinned: boolean
}

export type StaffTreePerson = { id: string; name: string; positionId: string; positionName: string }

/** Schemat zespołu przesłany między sklepami; sklep to ten drugi. */
export type StaffTreeOffer = {
  id: string
  storeId: string
  storeNumber: string
  storeName: string
  departments: string[]
  positions: number
  createdAt: string
  createdBy: string
}

/** Drzewo zespołu sklepu; kolejność węzłów = kolejność rodzeństwa. */
export type StaffTree = {
  /** Pusta = układu jeszcze nikt nie zapisał. */
  versionId: string | null
  nodes: StaffTreeNode[]
  people: StaffTreePerson[]
  canEdit: boolean
  canSend: boolean
  canAccept: boolean
  incoming: StaffTreeOffer[]
  outgoing: StaffTreeOffer[]
  /** Stanowiska, które przy przyjęciu schematu dostały najniższą rangę. */
  loweredPositions: string[]
}

/** PRESENT = odbita karta, EXPECTED = ma zmianę i nie odbił karty, ABSENT = nie ma go teraz. */
export type TeamState = 'PRESENT' | 'EXPECTED' | 'ABSENT'

export type TeamPerson = {
  employeeId: string
  /** Konto do rozmowy w czacie; puste = bez konta. */
  userId: string | null
  name: string
  avatarUrl: string | null
  position: string
  phone: string | null
  state: TeamState
  /** Godziny tylko z dostępem do Czasu pracy. */
  start: string | null
  end: string | null
  since: string | null
  /** Numer sklepu osoby, która przyszła na zmianę z innego sklepu firmy. */
  otherStore: string | null
}

export type TeamDepartment = {
  id: string
  name: string
  depth: number
  onDashboard: boolean
  leader: TeamPerson | null
  deputy: TeamPerson | null
  people: TeamPerson[]
}

export type TeamNow = {
  at: string
  hours: boolean
  canSetLeaders: boolean
  /** Schematy zespołu od sklepów zaprzyjaźnionych czekające na przyjęcie. */
  pendingOffers: number
  departments: TeamDepartment[]
}

export type ContractKind = 'EMPLOYMENT' | 'MANDATE' | 'AGENCY' | 'B2B'
export type EmploymentType = 'TRIAL' | 'FIXED' | 'INDEFINITE'
export type DisabilityDegree = 'LIGHT' | 'MODERATE' | 'SEVERE'
export type WorkPeriodKind = 'EMPLOYMENT' | 'MANDATE' | 'BUSINESS' | 'ABROAD'
export type EducationLevel =
  'NONE' | 'VOCATIONAL' | 'SECONDARY_VOCATIONAL' | 'GENERAL_SECONDARY' | 'POST_SECONDARY' | 'HIGHER'
export type LeaveKind =
  | 'ANNUAL'
  | 'ON_DEMAND'
  | 'CHILD_CARE'
  | 'FORCE_MAJEURE'
  | 'CARE'
  | 'REHABILITATION'
  | 'OCCASIONAL'
  | 'UNPAID'
  /** Płatna przerwa przy umowie B2B; dni w roku z umowy. */
  | 'B2B_PAID'
  /** Zwolnienie lekarskie (L4), w dniach kalendarzowych. */
  | 'SICK'

export type StaffWarning = { severity: 'ERROR' | 'WARNING' | 'INFO'; message: string; basis: string | null }

/** Pracownik na liście Kadr; pola umowy puste, gdy nie ma obowiązującej. */
export type StaffRecordRow = {
  employeeId: string
  displayName: string
  storeId: string
  storeNumber: string
  storeName: string
  departmentId: string
  departmentName: string
  positionName: string
  endedAt: string | null
  contractKind: ContractKind | null
  employmentType: EmploymentType | null
  contractEnd: string | null
  fteNumerator: number | null
  fteDenominator: number | null
  /** Tylko przy umowie o pracę. */
  remainingLeave: number | null
  warningCount: number
  worstWarning: StaffWarning['severity'] | null
}

export type StaffProfile = {
  birthDate: string | null
  educationLevel: EducationLevel | null
  educationEndDate: string | null
  firstJob: boolean
  medicalExamUntil: string | null
  bhpTrainingUntil: string | null
  sanitaryUntil: string | null
  /** Ustawienia do szacunku wypłaty netto w grafiku. */
  pit2: boolean
  higherCosts: boolean
  youthReliefWaived: boolean
  student: boolean
  voluntarySickness: boolean
}

export type StaffContract = {
  id: string
  kind: ContractKind
  employmentType: EmploymentType | null
  startDate: string
  endDate: string | null
  fteNumerator: number
  fteDenominator: number
  /** Wyjątek z art. 25¹ § 4 KP: nie liczy się do limitu 33 miesięcy. */
  fixedTermExempt: boolean
  /** Płatne dni wolne w roku z umowy B2B; puste = umowa ich nie przewiduje. */
  paidLeaveDays: number | null
  /** Aneksy: etat od wskazanego dnia, od najwcześniejszego. {@code fteNumerator} to etat z chwili zawarcia. */
  changes: StaffContractChange[]
}

export type StaffContractChange = { id: string; validFrom: string; fteNumerator: number; fteDenominator: number }

export type StaffWorkPeriod = {
  id: string
  kind: WorkPeriodKind
  employer: string | null
  startDate: string
  endDate: string
  documented: boolean
}

export type StaffDisability = {
  id: string
  degree: DisabilityDegree
  startDate: string
  /** Puste = orzeczenie na stałe. */
  endDate: string | null
  doctorConsent: boolean
}

export type StaffLeave = { id: string; kind: LeaveKind; startDate: string; endDate: string; days: number }

export type SeniorityLength = { years: number; months: number; days: number }

export type StaffRecord = {
  person: {
    employeeId: string
    displayName: string
    username: string
    email: string | null
    storeNumber: string
    storeName: string
    departmentName: string
    positionName: string
    roleName: string
    endedAt: string | null
    /** Numer karty RCP nadany w aplikacji, do wpisania w Symfonii. */
    rcpNumber: number | null
  }
  profile: StaffProfile | null
  contracts: StaffContract[]
  workPeriods: StaffWorkPeriod[]
  disabilities: StaffDisability[]
  /** Z wybranego roku. */
  leaves: StaffLeave[]
  opening: { year: number; days: number } | null
  seniority: {
    work: SeniorityLength
    inCompany: SeniorityLength
    forLeave: SeniorityLength
    /** Dzień 10 lat stażu urlopowego; pusty bez trwającej umowy o pracę. */
    higherLeaveFrom: string | null
    /** Pierwsza praca w życiu, jak liczy ją urlop: pusty staż = tak. */
    firstJob: boolean
    /** Wpisane wcześniejsze zatrudnienie: pierwsza praca odznaczona i zablokowana. */
    firstJobLocked: boolean
  }
  leaveYear: {
    year: number
    /** 20 albo 26 dni z art. 154 KP, przed etatem i częścią roku. */
    fullDays: number
    annualDays: number
    additionalDays: number
    carriedDays: number
    usedDays: number
    remainingDays: number
    usage: Partial<Record<LeaveKind, number>>
  }
  /** Płatna przerwa B2B w roku; puste bez umowy B2B z płatnymi dniami. */
  b2bLeave: { year: number; days: number; usedDays: number; remainingDays: number } | null
  warnings: StaffWarning[]
  /** Uprawnienia z ustawy o rehabilitacji wynikające z orzeczenia. */
  rights: string[]
}

/** Konto bez stanowiska, które można podpiąć jako pracownika. */
export type StaffAccount = {
  id: string
  displayName: string
  username: string
  roleName: string
  owner: boolean
}

/** {@code grantable}: wybierający sam ma wszystkie uprawnienia tej roli. */
export type StaffRoleOption = {
  id: string
  name: string
  grantable: boolean
}

export type CreateUserRequest = {
  username: string
  displayName: string
  email: string
  owner: boolean
  storeIds: string[]
  /** Ranga w każdym sklepie; brak = Pracownik. */
  storeRoles: Record<string, string>
}

export type UpdateUserRequest = {
  displayName: string
  email: string | null
  owner: boolean
  enabled: boolean
  newPassword?: string
  storeIds: string[]
  /** Ranga w każdym sklepie; brak wpisu = bez zmian (nowy sklep: Pracownik). */
  storeRoles: Record<string, string>
  /** Zlecanie zadań; brak = bez zmian. */
  canAssignTasks?: boolean
}

/**
 * Import kartoteki w tle: `result` jest dopiero po zakończeniu. Nieudany import API zwraca jako błąd. `percent` liczy
 * cały import (odczyt do 30%, zapis do 95%), wiersze są znane od zapisu.
 */
export type ProductImportJob = {
  id: string
  fileName: string
  status: 'RUNNING' | 'DONE' | 'FAILED'
  phase: 'WAITING' | 'READING' | 'SAVING' | 'FINISHING'
  percent: number
  processedRows: number
  totalRows: number
  startedAt: string
  result: ProductImport | null
}

export type ProductImport = {
  id: string
  fileName: string
  /** Data z nagłówka raportu (czas lokalny sklepu, bez strefy); brak, gdy plik jej nie zawierał. */
  reportGeneratedAt: string | null
  importedBy: string | null
  importedAt: string
  totalRows: number
  createdCount: number
  updatedCount: number
  unchangedCount: number
  /** Produkty z bazy, których nie było w tym pliku. Zostają w bazie z danymi z wcześniejszego importu. */
  missingCount: number
  /** Produkty (ITM8), które dostały inny EAN niż w poprzednim imporcie. */
  eanChangedCount: number
  /** EAN-y, które wcześniej należały do innego ITM8. */
  eanMovedCount: number
  /** Szkice artykułów z potwierdzonych plików CADBEZP, których artykuł pojawił się w tym raporcie. */
  draftsMatchedCount: number
  /** Szkice artykułów usunięte, bo pierwszy raport po potwierdzeniu nie miał ich artykułu. */
  draftsRemovedCount: number
}

/** Zmiana przypisania EAN wykryta przy imporcie. */
export type EanChange = {
  itm8: string
  name: string | null
  ean: string
  /** Poprzedni EAN tego ITM8 (zmiana EAN). */
  previousEan: string | null
  /** ITM8, do którego ten EAN należał wcześniej (przeniesienie). */
  previousItm8: string | null
  previousName: string | null
}

export type ProductImportOverview = {
  productCount: number
  imports: ProductImport[]
}

/** Formularz zamówienia garmażu sklepu: działy (zakładki) → kategorie → produkty z kartoteki. */
export type OrderForm = {
  sections: OrderSection[]
}

export type OrderSection = {
  id: string
  name: string
  categories: OrderCategory[]
}

export type OrderCategory = {
  id: string
  name: string
  products: OrderProduct[]
}

export type OrderProduct = {
  /** Pozycja w kategorii (do usuwania). */
  id: string
  productId: string
  itm8: string
  ean: string
  name: string | null
  unit: string | null
  salePrice: number | null
  active: boolean | null
  brand: string | null
  /** W czym zamawia się ten produkt. */
  orderUnit: OrderUnit
}

export type OrderUnit = 'KG' | 'SZT'

export type ProductSearchResult = Omit<OrderProduct, 'productId' | 'orderUnit'>

export type InvitationStatus = 'PENDING' | 'ACCEPTED' | 'DECLINED'

/** Zaproszenie do formularza: `formStore` zaprasza, `store` jest zaproszony. */
export type DeliInvitation = {
  id: string
  formStore: StoreSummary
  store: StoreSummary
  status: InvitationStatus
  invitedAt: string
  respondedAt: string | null
}

export type DeliSupplier = {
  store: StoreSummary
  /** Własny formularz sklepu. */
  own: boolean
}

export type DeliOverview = {
  suppliers: DeliSupplier[]
  newIncomingCount: number
  pendingInvitations: DeliInvitation[]
}

/** NEW: dostawca jeszcze go nie otworzył, READ: odczytane, czeka na realizację. */
export type DeliOrderStatus = 'NEW' | 'READ' | 'FULFILLED'

export type DeliOrderSummary = {
  id: string
  formStore: StoreSummary
  store: StoreSummary
  status: DeliOrderStatus
  /** Data bez godziny, RRRR-MM-DD. */
  deliveryDate: string
  /** Data dostawy z chwili złożenia; różna od deliveryDate, gdy ktoś ją zmienił. */
  orderedDeliveryDate: string
  submittedAt: string
  submittedBy: string | null
  itemCount: number
  corrected: boolean
  /** Powstało z połączenia kilku zamówień. */
  merged: boolean
  /** Usunięte u zamawiającego (wycofane) albo u dostawcy. Dane zostają, stronę, która usunęła, można przywrócić. */
  storeDeletedAt: string | null
  formStoreDeletedAt: string | null
}

export type DeliOrderItem = {
  id: string
  productId: string
  itm8: string
  ean: string
  name: string | null
  brand: string | null
  sectionName: string
  categoryName: string
  unit: OrderUnit
  orderedQuantity: number
  quantity: number
  /** Dopisane po złożeniu zamówienia (kiedy i kto); przy złożeniu `null`. */
  addedAt: string | null
  addedBy: string | null
}

export type DeliOrder = Omit<DeliOrderSummary, 'itemCount' | 'corrected' | 'merged'> & {
  deliveryDateChangedAt: string | null
  deliveryDateChangedBy: string | null
  /** Pierwsze otwarcie u dostawcy. */
  readAt: string | null
  readBy: string | null
  /** Zamówienie powstało z połączenia zamówień mergedFrom. */
  mergedAt: string | null
  mergedBy: string | null
  mergedFrom: DeliOrderSummary[]
  /** Zamówienie weszło do połączonego; dopóki połączenie trwa, nie ma go na listach. */
  mergedIntoId: string | null
  /** Połączenie cofnięte: zamówienie nie obowiązuje, źródłowe wróciły na listy. */
  splitAt: string | null
  correctedAt: string | null
  correctedBy: string | null
  fulfilledAt: string | null
  fulfilledBy: string | null
  storeDeletedBy: string | null
  formStoreDeletedBy: string | null
  items: DeliOrderItem[]
  /** Dokumenty ruchu międzymagazynowego, na których jedzie zamówienie (przypina dostawca). */
  documents: DeliOrderDocument[]
}

/** Dokument ruchu międzymagazynowego przy zamówieniu garmażu (bez kwot - moduł nie pokazuje cen). */
export type DeliOrderDocument = {
  documentId: string
  number: string
  documentDate: string
  lineCount: number
  linkedBy: string | null
  linkedAt: string
}

/** Ruch międzymagazynowy dostawcy do przypięcia; {@code linked}, gdy już jest przy tym zamówieniu. */
export type DeliDocumentCandidate = {
  documentId: string
  number: string
  documentDate: string
  lineCount: number
  linked: boolean
}

/** Wgranie raportu Wejścia/Wyjścia (dokumenty magazynowe). */
export type DocumentImport = {
  id: string
  fileName: string
  reportGeneratedAt: string | null
  /** RRRR-MM-DD, zakres dat raportu. */
  periodFrom: string | null
  periodTo: string | null
  importedBy: string | null
  importedAt: string
  totalLines: number
  /** Linie zapisanych typów oraz dokumenty nowe i uzupełnione. */
  savedLines: number
  createdCount: number
  updatedCount: number
  /** Linie typów, których nie obsługujemy, i kody tych typów ("MM"). */
  skippedLines: number
  skippedTypes: string | null
}

/**
 * Typ dokumentu (przyjęcia, likwidacje, zwroty...). {@code code} to kod z systemu sklepu, używany tylko w ścieżkach;
 * w interfejsie pokazujemy wyłącznie pełne nazwy.
 */
export type DocumentTypeSummary = {
  code: string
  label: string
  singular: string
  description: string
  documentCount: number
  lastDocumentDate: string | null
}

export type DocumentsOverview = {
  lastReportGeneratedAt: string | null
  types: DocumentTypeSummary[]
}

/** Dokument na liście. Kwoty jako liczby (zł), data jako RRRR-MM-DDTgg:mm:ss bez strefy; dostawca pusty, gdy różni. */
export type DocumentSummary = {
  id: string
  number: string
  documentDate: string
  supplierCode: string | null
  supplierName: string | null
  supplierDocumentNumber: string | null
  lineCount: number
  purchaseValue: number
  saleValueGross: number
  /** Artykuł z listy gratisów sklepu jest na minusie - przeniesienie może być gratisem. */
  gratisCandidate: boolean
  /** Artykuł z listy gratisów sklepu jest na plusie - coś jest nie tak. */
  gratisOnPlus: boolean
  /** Rejestracja jako gratis od dostawcy; wartością gratisu jest sprzedaż brutto dokumentu. */
  gratis: DocumentGratis | null
  /**
   * Faktury KSeF przyjęcia albo korekty od dostawcy: przypięte i dopasowane po numerze; przy przyjęciu także faktury
   * jego korekt od dostawcy ({@code viaCorrection}).
   */
  ksefInvoices: LinkedKsefInvoice[]
  /** Przyjęcie z przypiętymi korektami: ich liczba i wartości po korektach. */
  correctionTotals: CorrectionTotals | null
  /** Korekta: przyjęcie, do którego ją przypięto. */
  correctionOf: LinkedDelivery | null
  /** Przyjęcie z fakturą: porównanie kwot netto z fakturami ({@code null} bez faktury). */
  invoiceAmountCheck: InvoiceAmountCheck | null
  /** Faktury spoza KSeF wpisane ręcznie (przyjęcia i ich korekty). */
  manualInvoices: ManualInvoice[]
  /** Przyjęcie PZ w zamkniętym raporcie okresowym ({@code null}, gdy jeszcze w żadnym). */
  reportClosing: DocumentReportClosing | null
  /** Ruch międzymagazynowy: sklep zaprzyjaźniony, dla którego go wystawiono. */
  transferTarget: TransferTarget | null
  /** Przyjęcie oznaczone jako błąd (na liście tylko z filtrem „Oznaczone jako błąd”). */
  errorMarkedAt: string | null
}

/** Zamknięty raport przyjęć, w którym przyjęcie poszło razem ze swoim okresem (daty RRRR-MM-DD). */
export type DocumentReportClosing = {
  id: string
  periodFrom: string
  periodTo: string
  closedAt: string
}

/** Faktura spoza KSeF: dostawca z listy dostawców sklepu i numer wpisany ręcznie. */
export type ManualInvoice = {
  id: string
  invoiceNumber: string
  issueDate: string | null
  supplierId: string
  supplierName: string
  createdAt: string
  createdBy: string | null
  /** Dołączony plik faktury (PDF albo zdjęcie); treść pod `…/manual-invoices/{id}/file`. */
  file: ManualInvoiceFile | null
}

export type ManualInvoiceFile = {
  fileName: string
  contentType: string
  sizeBytes: number
  uploadedAt: string
}

/**
 * Suma netto faktur przyjęcia (z fakturami jego korekt od dostawcy) i wartość zakupu netto po korektach;
 * {@code difference} = faktury - przyjęcie. {@code confirmedAt}: różnicę ktoś potwierdził (dla tych kwot).
 */
export type InvoiceComparisonStatus =
  'MATCH' | 'PRICE' | 'QUANTITY' | 'MISSING_ON_INVOICE' | 'MISSING_IN_DELIVERY' | 'NO_CODE' | 'DEPOSIT'

/** Artykuł przyjęcia i pozycje faktur z tym samym EAN; {@code difference} = faktura - przyjęcie. */
export type InvoiceComparisonRow = {
  status: InvoiceComparisonStatus
  ean: string | null
  itm8: string | null
  name: string | null
  invoiceName: string | null
  deliveryQuantity: number | null
  deliveryPrice: number | null
  deliveryValue: number | null
  invoiceQuantity: number | null
  invoicePrice: number | null
  invoiceValue: number | null
  difference: number | null
  /** Artykuły przyjęcia w wierszu (kilka, gdy połączone). */
  itm8s: string[]
  /** Pozycje faktury w wierszu: "ean:…" albo "name:…" (bez kodu). */
  invoiceKeys: string[]
  /** Ręczne połączenia, które złożyły wiersz (puste, gdy połączył go EAN). */
  matchIds: string[]
}

/** Przyjęcie porównane z XML faktur KSeF pozycja po pozycji; {@code unavailable}: faktury, których nie dało się pobrać. */
export type InvoiceComparison = {
  invoices: string[]
  unavailable: { invoiceNumber: string; message: string }[]
  /** Pozycje faktur bez kaucji; kaucje są osobno w `depositNet`, bo przyjęcie nigdy ich nie ma. */
  invoiceNet: number
  depositNet: number
  deliveryValue: number
  rows: InvoiceComparisonRow[]
}

export type InvoiceAmountCheck = {
  invoiceNet: number
  documentValue: number
  difference: number
  matches: boolean
  confirmedAt: string | null
  confirmedBy: string | null
}

export type CorrectionTotals = {
  count: number
  purchaseValue: number
  saleValueGross: number
}

export type LinkedDelivery = {
  id: string
  number: string
  documentDate: string
  supplierName: string | null
}

/** Korekta (błędu sklepu, od dostawcy) przypięta do przyjęcia. */
export type DeliveryCorrection = {
  id: string
  type: string
  typeSingular: string
  number: string
  documentDate: string
  lineCount: number
  purchaseValue: number
  saleValueGross: number
  linkedAt: string
  linkedBy: string | null
}

/**
 * Linia przyjęcia po korektach. {@code key}: id linii przyjęcia albo linii korekty (artykuł dopisany korektą);
 * {@code originalQuantity} / {@code originalPurchaseValue}: z przyjęcia, {@code null} przy artykule dopisanym.
 */
export type CorrectedLine = {
  key: string
  lineNumber: number
  itm8: string
  ean: string | null
  name: string | null
  brand: string | null
  unit: string | null
  nomenclatureCode: string | null
  quantity: number
  purchasePrice: number | null
  salePriceDocument: number | null
  purchaseValue: number | null
  saleValueGross: number | null
  saleValueNet: number | null
  vatRate: number | null
  vatValue: number | null
  marginValue: number | null
  marginPercent: number | null
  originalQuantity: number | null
  originalPurchaseValue: number | null
  corrected: boolean
}

export type CorrectedDelivery = {
  purchaseValue: number
  saleValueGross: number
  lines: CorrectedLine[]
}

/**
 * Dokument do przypięcia: korekta do przyjęcia albo przyjęcie do korekty; {@code commonItems}: wspólne artykuły,
 * {@code commonArticles}: one z ilością i ceną zakupu w kandydacie i w dokumencie, z którego się przypina
 * (przy przyjęciu od innego sklepu pusta lista).
 */
export type CorrectionCandidate = {
  id: string
  type: string
  typeSingular: string
  number: string
  documentDate: string
  supplierName: string | null
  supplierDocumentNumber: string | null
  lineCount: number
  purchaseValue: number
  commonItems: number
  commonArticles: CorrectionCommonArticle[]
}

/** Wspólny artykuł kandydata; ilości to sumy linii ze znakiem (korekta zwykle na minus). */
export type CorrectionCommonArticle = {
  itm8: string
  name: string | null
  unit: string | null
  candidateQuantity: number
  candidatePrice: number | null
  documentQuantity: number
  documentPrice: number | null
}

/**
 * Faktura KSeF dokumentu; {@code matchedByNumber}: dopasowana sama po numerze dokumentu dostawcy w przyjęciu (nie da
 * się jej odpiąć - zmienia się ją poprawką numeru).
 */
export type LinkedKsefInvoice = {
  id: string
  ksefNumber: string
  invoiceNumber: string
  issueDate: string | null
  sellerName: string | null
  netAmount: number | null
  grossAmount: number | null
  correction: boolean
  matchedByNumber: boolean
  /** Faktura korekty od dostawcy przypiętej do przyjęcia (numer korekty); odpina się ją w korekcie. */
  viaCorrection: string | null
}

/**
 * Korekty z KSeF faktury przyjęcia PZ (po fakturze korygowanej z XML korekty, który pobiera się w tle);
 * {@code pendingCount}: korekty dostawcy, których XML jeszcze nie odczytano.
 */
export type DeliveryKsefCorrections = {
  corrections: DeliveryKsefCorrection[]
  pendingCount: number
}

/**
 * Korekta z KSeF przyjęcia: {@code documents} to korekty od dostawcy (WZ) z tą fakturą ({@code attached}: przypięta do
 * tego przyjęcia), {@code candidates} - podpowiedzi WZ (ten sam dostawca, zbliżona kwota i data), gdy żadnej nie ma.
 */
export type DeliveryKsefCorrection = {
  id: string
  ksefNumber: string
  invoiceNumber: string
  issueDate: string
  sellerName: string | null
  netAmount: number
  grossAmount: number
  correctedInvoiceNumber: string
  documents: {
    id: string
    type: string
    typeSingular: string
    number: string
    documentDate: string
    purchaseValue: number
    attached: boolean
    otherDeliveryBon: string | null
  }[]
  candidates: {
    id: string
    number: string
    documentDate: string
    purchaseValue: number
    difference: number
    attached: boolean
  }[]
}

/** Faktura do przypięcia; {@code difference}: różnica kwoty netto od wartości dokumentu (bez znaku). */
/**
 * Propozycja automatycznego przypięcia faktury KSeF do przyjęcia bez faktury: ten sam dostawca, kwota netto różna
 * od wartości zakupu najwyżej o 10 zł ({@code difference} bez znaku).
 */
export type AutoInvoiceMatch = {
  documentId: string
  documentNumber: string
  documentDate: string
  supplierName: string | null
  supplierDocumentNumber: string | null
  purchaseValue: number
  invoiceId: string
  ksefNumber: string
  invoiceNumber: string
  issueDate: string
  sellerName: string | null
  netAmount: number
  difference: number
}

export type KsefInvoiceCandidate = {
  id: string
  ksefNumber: string
  invoiceNumber: string
  issueDate: string | null
  sellerName: string | null
  sellerNip: string
  netAmount: number | null
  grossAmount: number | null
  correction: boolean
  sameSupplier: boolean
  difference: number
  /** Numery dokumentów sklepu, do których faktura jest już przypięta. */
  documents: string[]
}

/** Przyjęcie albo korekta od dostawcy do przypięcia faktury. */
export type DocumentCandidate = {
  id: string
  type: string
  typeSingular: string
  number: string
  documentDate: string
  supplierName: string | null
  supplierDocumentNumber: string | null
  purchaseValue: number
  sameSupplier: boolean
  difference: number
}

/** Za co jest gratis: handel / ekspozycja albo pokrycie strat. */
export type GratisKind = 'TRADE' | 'LOSSES'

export type DocumentGratis = {
  supplierId: string
  /** Pusty u dostawcy dodanego ręcznie. */
  supplierCode: string | null
  supplierName: string
  kind: GratisKind
  /** Miesiąc wybrany ręcznie (RRRR-MM); pusty = miesiąc daty dokumentu. */
  reportMonth: string | null
  /** Miesiąc, do którego gratis liczy się w raporcie (RRRR-MM). */
  effectiveMonth: string
  registeredBy: string | null
  registeredAt: string
}

/**
 * Dostawca, który ostatnio przywoził artykuły z dokumentu (z przyjęć PZ). Przy bazie (538, 88110) {@code brand} to marka
 * artykułów. {@code supplierId} pusty, gdy dostawcy nie ma na liście sklepu.
 */
export type GratisSupplierSuggestion = {
  supplierId: string | null
  supplierCode: string
  supplierName: string | null
  brand: string | null
  lastDeliveryDate: string
  productCount: number
}

/** Dostawca sklepu: z listy z systemu sklepu albo dodany ręcznie ({@code manual}, bez kodu). */
/** Skopiowane makro zakładania dostawcy w Mercalys: kod zarezerwowany do wgrania nowej listy dostawców. */
export type MercalysSupplierCreation = {
  id: string
  nip: string
  code: string
  name: string
  createdAt: string
  createdBy: string | null
}

/** Dane do makra nowego dostawcy, przycięte do pól Mercalys (wielkie litery bez polskich znaków). */
export type MercalysSupplierDraft = {
  nip: string
  code: string
  keyword: string
  name1: string
  name2: string
  street: string
  postalCode: string
  city: string
  fromGus: boolean
  gusProblem: string | null
  previous: MercalysSupplierCreation | null
  /** Kroki makra raportów zapisujące listę dostawców (puste, gdy brakuje ustawień: `listSaveProblem`). */
  listSaveSteps: string[]
  listSaveProblem: string | null
}

export type Supplier = {
  id: string
  code: string | null
  keyword: string | null
  name: string
  nip: string | null
  city: string | null
  manual: boolean
  website: string | null
  phone: string | null
  email: string | null
  contactCount: number
  /** Pierwszy przedstawiciel z kartoteki dostawców. */
  representative: SupplierContact | null
}

/** Dostawca w propozycji zmiany NIP-u (SupplierNipSide.java): daty pierwszego i ostatniego przyjęcia. */
export type SupplierNipSide = {
  supplierId: string
  code: string
  name: string
  nip: string
  firstDelivery: string
  lastDelivery: string
}

/** Podobna nazwa na dwóch kodach z różnymi NIP-ami: stary nie dostarcza od 60 dni, nowy dostarcza. */
export type SupplierNipSuggestion = {
  oldSupplier: SupplierNipSide
  newSupplier: SupplierNipSide
  commonWords: string[]
}

/** Decyzja firmy o parze NIP-ów; nazwy z bieżącego sklepu. */
export type SupplierNipLink = {
  id: string
  oldNip: string
  oldName: string | null
  newNip: string
  newName: string | null
  sameSupplier: boolean
  createdBy: string | null
  createdAt: string
}

export type SupplierNipChanges = {
  suggestions: SupplierNipSuggestion[]
  decisions: SupplierNipLink[]
}

/** Kto to jest u dostawcy (SupplierContactKind.java). */
export type SupplierContactKind = 'REPRESENTATIVE' | 'ORDERS' | 'ACCOUNTING' | 'COMPLAINTS' | 'OTHER'

export type SupplierContact = {
  id: string
  kind: SupplierContactKind
  name: string | null
  jobTitle: string | null
  phone: string | null
  email: string | null
  notes: string | null
  createdAt: string
  updatedAt: string | null
  updatedBy: string | null
}

/** Karta dostawcy: dane z listy z systemu sklepu (u dodanego ręcznie z aplikacji) i kontakty. */
export type SupplierDetails = {
  id: string
  code: string | null
  keyword: string | null
  name: string
  nip: string | null
  address: string | null
  postalCode: string | null
  city: string | null
  origin: string | null
  manual: boolean
  listReportGeneratedAt: string | null
  createdAt: string
  createdBy: string | null
  website: string | null
  email: string | null
  phone: string | null
  notes: string | null
  detailsUpdatedAt: string | null
  detailsUpdatedBy: string | null
  contacts: SupplierContact[]
  /** Pozostałe sklepy firmy (ten sam NIP): strona, telefon, e-mail, notatki i kontakty są z nimi wspólne. */
  sharedWithStores: string[]
}

/** Wgranie raportu "Lista dostawców". */
export type SupplierImport = {
  id: string
  fileName: string
  reportGeneratedAt: string | null
  importedBy: string | null
  importedAt: string
  totalRows: number
  createdCount: number
  updatedCount: number
  missingCount: number
}

export type SupplierImportOverview = {
  supplierCount: number
  manualCount: number
  imports: SupplierImport[]
}

/** Raporty z Importu danych (nazwy jak w backendzie, `ImportReportKind`). */
export type ImportReportKind =
  | 'PRODUCTS'
  | 'PRODUCT_CODES'
  | 'PROMOTIONS'
  | 'SALES'
  | 'DOCUMENTS'
  | 'CADENCIER'
  | 'SUPPLIERS'
  | 'NOMENCLATURES'
  | 'DEPOSIT_KINDS'

/** Wgranie listy opakowań zwrotnych (kody kaucji z wartością). */
export type DepositKindImport = {
  id: string
  fileName: string
  reportGeneratedAt: string | null
  importedBy: string | null
  importedAt: string
  totalRows: number
  createdCount: number
  updatedCount: number
  missingCount: number
}

/** Rodzaj opakowania zwrotnego: kod kaucji z kartoteki i multikodów, nazwa i wartość w zł. */
export type DepositKind = {
  code: number
  name: string
  vatCode: number | null
  value: number
}

export type DepositKindImportOverview = {
  kinds: DepositKind[]
  imports: DepositKindImport[]
}

/** Instrukcja właściciela do raportu: jak wygenerować plik i w jakim folderze go szukać. */
export type ImportGuide = {
  kind: ImportReportKind
  content: string
  folderPath: string | null
  createdBy: string | null
  createdAt: string
}

/** Wgranie listy bieżących i przyszłych promocji (Taryfy.pdf); {@code missingCount}: promocje z zakresu raportu, których w nim zabrakło. */
export type PromotionImport = {
  id: string
  fileName: string
  reportGeneratedAt: string | null
  /** RRRR-MM-DD: zakres dat końca promocji objęty raportem. */
  endFrom: string | null
  endTo: string | null
  importedBy: string | null
  importedAt: string
  totalRows: number
  createdCount: number
  updatedCount: number
  missingCount: number
}

export type PromotionImportOverview = {
  /** Promocje, które trwają albo dopiero się zaczną. */
  activeCount: number
  imports: PromotionImport[]
}

/** Wgranie multikodów: pary ITM8 + EAN; {@code missingCount}: pary sklepu, których nie było w pliku. */
export type ProductCodeImport = {
  id: string
  fileName: string
  reportGeneratedAt: string | null
  importedBy: string | null
  importedAt: string
  totalRows: number
  createdCount: number
  updatedCount: number
  missingCount: number
}

export type ProductCodeImportOverview = {
  /** Pary i artykuły z najnowszych multikodów. */
  codeCount: number
  articleCount: number
  imports: ProductCodeImport[]
}

/**
 * Wgranie raportu sprzedaży wg artykułu i dnia. Zapisana sprzedaż się nie zmienia: dni, które już były w bazie,
 * są pomijane, a {@code conflictCount} mówi, ile z nich ma w pliku inne wartości niż zapisane.
 */
export type SalesImport = {
  id: string
  fileName: string
  reportGeneratedAt: string | null
  /** RRRR-MM-DD */
  periodFrom: string
  periodTo: string
  importedBy: string | null
  importedAt: string
  totalRows: number
  createdCount: number
  existingCount: number
  conflictCount: number
  /** Wiersze z dnia, w którym wygenerowano raport: dzień niezakończony, nie został zapisany. */
  incompleteCount: number
}

export type SalesImportOverview = {
  rowCount: number
  /** RRRR-MM-DD, puste, gdy sklep nie ma jeszcze sprzedaży. */
  firstSaleDate: string | null
  lastSaleDate: string | null
  imports: SalesImport[]
}

export type NomenclatureImport = {
  id: string
  fileName: string
  reportGeneratedAt: string | null
  importedBy: string | null
  importedAt: string
  totalRows: number
  createdCount: number
  updatedCount: number
  /** Znane pozycje, których zabrakło w pliku; zostają w bazie. */
  missingCount: number
}

export type NomenclatureImportOverview = {
  regionCount: number
  familyCount: number
  subfamilyCount: number
  imports: NomenclatureImport[]
}

/** Kafelki raportów sprzedaży: za jakie dni jest sprzedaż i z kiedy jest najnowszy raport. */
export type SalesReportsOverview = {
  /** RRRR-MM-DD, puste, gdy sklep nie ma jeszcze sprzedaży. */
  firstSaleDate: string | null
  lastSaleDate: string | null
  lastReportGeneratedAt: string | null
}

/**
 * Sprzedaż za okres; % marży i zmiany liczy front z sum. W raporcie kosztów garmażu koszt to wartość protokołów
 * reprezentacji, a koszt i marża są puste poniżej całego garmażu (kosztu nie da się przypisać do rodzin i artykułów).
 */
export type SalesFigures = {
  quantity: number
  /** Koszt zakupu FIFO netto (w kosztach garmażu: protokoły reprezentacji). */
  costValue: number | null
  saleValueGross: number
  saleValueNet: number
  marginValue: number | null
}

/** Skąd są koszty garmażu: najnowszy raport dokumentów i do którego dnia sięgają wgrane raporty (RRRR-MM-DD). */
export type DeliCostsOverview = {
  documentsReportGeneratedAt: string | null
  costsCoveredUntil: string | null
}

export type SalesComparisonLevel = 'REGION' | 'FAMILY' | 'SUBFAMILY' | 'PRODUCT'

/** Raport lady: sumy pozycji w jednym sklepie; marża % od brutto, udział w sprzedaży brutto wybranych rejonów. */
/** Marża po likwidacjach: sprzedaż netto − zakup FIFO − lossValue (likwidacje PL z okresu, wartość zakupu netto). */
export type CounterFigures = {
  quantity: number
  costValue: number
  saleValueGross: number
  saleValueNet: number
  marginValue: number
  marginPercent: number | null
  sharePercent: number | null
  lossValue: number
}

/** Wartości pozycji w kolejności {@code CounterReport.stores}; {@code null} = brak sprzedaży w sklepie. */
export type CounterValues = (CounterFigures | null)[]

export type CounterReport = {
  from: string
  to: string
  regionCodes: string[]
  stores: { id: string; number: string; name: string; lastSaleDate: string | null }[]
  total: CounterValues
  regions: {
    code: string
    name: string | null
    values: CounterValues
    families: {
      code: string
      name: string | null
      values: CounterValues
      subfamilies: {
        code: string
        name: string | null
        values: CounterValues
        articles: CounterArticle[]
      }[]
    }[]
  }[]
}

/** Artykuł sklepu w wierszu; inny ITM8 niż wiersza albo linkId = dołączony połączeniem między sklepami. */
export type CounterSource = { itm8: string; name: string | null; linkId: string | null }

export type CounterArticle = {
  /** Klucz wiersza: ITM8 artykułu pierwszego sklepu, w którym jest. */
  itm8: string
  name: string | null
  brand: string | null
  values: CounterValues
  /** Kolejność CounterReport.stores; null = brak sprzedaży w sklepie. */
  sources: (CounterSource | null)[]
}

/** Ten sam towar w dwóch sklepach o różnych kodach (raport lady, porównanie cen mięsa). */
export type ArticleLinkRequest = { storeId: string; itm8: string; linkedStoreId: string; linkedItm8: string }

/** Artykuły w sklepach (ceny sprzedaży i zakupu): wiersz = towar, kolumna = sklep; strona wierszy od `offset`. */
export type PurchasePriceComparison = {
  from: string
  to: string
  stores: { id: string; number: string; name: string }[]
  /** Wiersze po filtrach (wszystkie strony). */
  total: number
  offset: number
  hasMore: boolean
  rows: PurchasePriceRow[]
}

export type PurchasePriceView = 'ALL' | 'COMPARED' | 'DIFFERENT' | 'TO_LINK' | 'PACK' | 'ONLY'
export type PurchasePriceCadencier = 'ALL' | 'IN' | 'OUT'
/** Zakupy od wszystkich dostawców albo bez bazy (SCAPR). */
export type PurchasePriceSuppliers = 'ALL' | 'WITHOUT_SCAPR' | 'WITHOUT_BASE_DIFFERENCES'
export type PurchasePriceSort = 'NAME' | 'EAN' | 'SPREAD'

export type PurchasePriceRow = {
  key: string
  ean: string | null
  name: string | null
  /** Marka, a przy mięsie gatunek (WIEPRZOWE, WOLOWINA). */
  brand: string | null
  nomenclature: string | null
  /** Towar wagowy (rejony 32-35) albo bez wspólnego EAN-u: łączy się ręcznie. */
  weighted: boolean
  linked: boolean
  /** Ceny sklepów różnią się mniej więcej całą wielokrotnością (2, 4, 12…): najpewniej inne opakowanie. */
  packSuspect: boolean
  /** Artykuł choć jednego sklepu jest w cadencier. */
  cadencier: boolean
  /** O ile % najwyższa z najniższych cen sklepów jest wyższa od najniższej; `null` = kupił jeden sklep albo `packSuspect`. */
  spread: number | null
  /** W kolejności `stores`. */
  cells: PurchasePriceCell[]
}

export type PurchasePriceCell = {
  storeId: string
  /** `null` = sklep nie ma artykułu w tym wierszu. */
  itm8: string | null
  name: string | null
  brand: string | null
  linkId: string | null
  /**
   * Ile sztuk porównania (sztuk artykułu pierwszego sklepu) to sztuka tego artykułu: 4 = sklep przyjmuje 4-pak jako
   * sztukę (z multikodów), 1 = ta sama jednostka. Ceny w `prices` są już przeliczone na sztukę porównania.
   */
  packFactor: number | null
  /** Cena z cadencier za sztukę tego sklepu, `null` = poza cadencier. */
  cadencierPrice: number | null
  /** Zwykła (katalogowa) cena sprzedaży brutto sztuki tego sklepu, `null` = bez ceny w kartotece. */
  salePrice: number | null
  /** Promocja trwająca dziś, spoza gazetki. */
  promo: { price: number; from: string | null; to: string | null } | null
  /** Różne ceny z okresu (za sztukę porównania) od najniższej; pusta = sklep nie kupił. */
  prices: PurchasePricePrice[]
  /**
   * Towar przyjęty pod kodem, który w kartotece ma (albo miał) inny towar (ITM8 dany po usunięciu artykułu innemu):
   * `name` z linii przyjęcia, bez statystyk i łączenia.
   */
  formerCode: boolean
}

export type PurchasePricePrice = {
  price: number
  /** Co najmniej 3 razy taniej niż mediana dostaw sklepu (gratis na bonie, krótki termin): bez udziału w porównaniu. */
  outlier: boolean
  deliveries: PurchasePriceDelivery[]
}

export type PurchasePriceDelivery = {
  documentId: string
  number: string
  date: string
  supplierCode: string | null
  supplierName: string | null
  quantity: number
  /** Cena za sztukę z przyjęcia (przed przeliczeniem opakowania). */
  price: number
  packFactor: number
  invoiceId: string | null
  invoiceNumber: string | null
}

export type PurchasePriceLinkTarget = {
  storeId: string
  candidates: { itm8: string; name: string | null; brand: string | null; nomenclature: string | null; hint: string }[]
}

export type CounterStoreOption = { id: string; number: string; name: string; partner: boolean }

export type CounterMetric = 'QUANTITY' | 'COST' | 'SALE' | 'MARGIN' | 'MARGIN_PERCENT' | 'SHARE' | 'LOSSES'

export type SalesComparisonRow = {
  /** Kod nomenklatury bez spacji ("01", "0101", "010101") albo ITM8; pusty = sprzedaż bez nomenklatury. */
  code: string
  /** Pusta, gdy kodu nie ma w nomenklaturze sklepu albo artykułu w kartotece. */
  name: string | null
  ean: string | null
  brand: string | null
  previous: SalesFigures
  current: SalesFigures
  /** Sprzedaż drugiego sklepu w aktualnym okresie (porównanie ze sklepem); bez porównania null. */
  other: SalesFigures | null
  /** Gazetki artykułu nachodzące na któryś z okresów (przy nomenklaturze puste). */
  leaflets: ArticleLeafletMark[]
  /** Stan, rotacja i ostatnia dostawa artykułu z kartoteki (przy nomenklaturze i spoza kartoteki null). */
  stock?: ComparisonArticleStock | null
  /** Artykuł do okna łączenia przy porównaniu ze sklepem; jego sklep inny niż bieżący = kod tamtego sklepu. */
  link?: ArticleLinkSource | null
}

export type ComparisonArticleStock = {
  stock: number | null
  /** Rotacja tygodniowa z raportu kartoteki. */
  rotation: number | null
  /** Dzień ostatniego przyjęcia PZ (RRRR-MM-DD); null = nigdy nie przyjęto. */
  lastDeliveryDate: string | null
  lastDeliverySupplierCode: string | null
  lastDeliverySupplierName: string | null
}

/** Sprzedaż brutto z dni promocji w okresie porównania i aktualnym, z liczbą artykułów, które ją dały. */
export type SalesPromotionShare = {
  previousSaleValueGross: number
  currentSaleValueGross: number
  previousSaleValueNet: number
  currentSaleValueNet: number
  previousMarginValue: number
  currentMarginValue: number
  previousArticles: number
  currentArticles: number
}

/** Gazetka artykułu: MEA z numerem i tytułem albo gazetka sklepu z pliku (bez numeru). */
export type ArticleLeafletMark = {
  number: string | null
  title: string | null
  from: string
  to: string
  /** Nachodzi na okres porównania. */
  previous: boolean
  /** Nachodzi na okres aktualny. */
  current: boolean
}

export type SalesComparison = {
  previousFrom: string
  previousTo: string
  currentFrom: string
  currentTo: string
  /** Rozwinięta pozycja; pusty tekst = cały sklep, null = sprzedaż bez nomenklatury. */
  parent: string | null
  level: SalesComparisonLevel
  rows: SalesComparisonRow[]
  previousTotal: SalesFigures
  currentTotal: SalesFigures
  /** Suma drugiego sklepu w aktualnym okresie; bez porównania ze sklepem null. */
  otherTotal: SalesFigures | null
}

/** Pozycja nomenklatury sklepu (filtr raportów, ścieżka artykułu). */
export type NomenclatureOption = {
  /** Bez spacji: "01", "0101", "010101". */
  code: string
  name: string
  level: Exclude<SalesComparisonLevel, 'PRODUCT'>
}

/** Artykuł wiersza raportu kilku sklepów do okna łączenia: `itm8` w sklepie `storeId`. */
export type ArticleLinkSource = {
  storeId: string
  itm8: string
  /** Połączony ręcznie z artykułem innego sklepu. */
  linked: boolean
  /** Któryś sklep raportu nie ma w wierszu swojego artykułu. */
  missing: boolean
}

type ArticleLinkOptionStore = { id: string; number: string; name: string }
type ArticleLinkOptionItem = {
  itm8: string
  name: string | null
  brand: string | null
  nomenclature: string | null
  hint: string | null
}

export type ArticleLinkOptions = {
  store: ArticleLinkOptionStore
  item: Omit<ArticleLinkOptionItem, 'hint'>
  targets: {
    store: ArticleLinkOptionStore
    linked: Omit<ArticleLinkOptionItem, 'hint'> | null
    linkId: string | null
    /** Ten sam krajowy ITM8, który raporty łączą bez ręcznego połączenia. */
    same: Omit<ArticleLinkOptionItem, 'hint'> | null
    candidates: ArticleLinkOptionItem[]
  }[]
}

export type TopSalesMetric = 'QUANTITY' | 'MARGIN' | 'MARGIN_PERCENT'
export type TopSalesLevel = 'STORE' | 'REGION' | 'FAMILY' | 'SUBFAMILY'

export type TopSalesPartner = { id: string; number: string; name: string }

export type TopSalesOtherStore = {
  storeId: string
  /** Miejsce w tej samej pozycji nomenklatury w tamtym sklepie. */
  rank: number
  quantity: number
  marginValue: number
  marginPercent: number | null
}

export type TopSalesRow = {
  rank: number
  itm8: string
  ean: string | null
  name: string | null
  brand: string | null
  quantity: number
  saleValueGross: number
  saleValueNet: number
  marginValue: number
  marginPercent: number | null
  others: TopSalesOtherStore[]
  /** Do okna łączenia; bez porównania `null`. */
  link: ArticleLinkSource | null
}

export type TopSalesGroup = {
  /** Pusty = bez nomenklatury, null = cały sklep. */
  code: string | null
  name: string | null
  articleCount: number
  quantity: number
  saleValueNet: number
  marginValue: number
  marginPercent: number | null
  rows: TopSalesRow[]
}

/** Sprzedaż za okres: sumy tylko z artykułów spełniających filtry, marża % od sprzedaży brutto. */
export type PeriodSalesFigures = {
  quantity: number
  costValue: number
  saleValueGross: number
  saleValueNet: number
  marginValue: number
  marginPercent: number | null
}

export type PeriodSalesLevel = 'REGION' | 'FAMILY' | 'SUBFAMILY'

/** Kod pusty = bez nomenklatury. Podrodzina nie ma `children`, jej artykuły to osobne zapytanie. */
export type PeriodSalesNode = {
  code: string
  name: string | null
  level: PeriodSalesLevel
  figures: PeriodSalesFigures
  articleCount: number
  /** Sprzedaż sklepu porównania z tymi samymi filtrami; `null` bez porównania. */
  other: PeriodSalesFigures | null
  children: PeriodSalesNode[]
}

export type PeriodSalesArticle = {
  itm8: string
  ean: string | null
  name: string | null
  brand: string | null
  figures: PeriodSalesFigures
  /** Ten sam krajowy ITM8 albo połączony artykuł w sklepie porównania; `null` bez porównania. */
  other: PeriodSalesFigures | null
  /** Numer innego złączonego sklepu, gdy to jego lokalny ITM8 (u nas ten kod to inny towar). */
  localStore: string | null
  /** Do okna łączenia; w raporcie jednego sklepu `null`. */
  link: ArticleLinkSource | null
}

/** Sklep w złączonej sprzedaży; `lastSaleDate`: do kiedy ma wgraną sprzedaż. */
export type PeriodSalesStore = {
  id: string
  number: string
  name: string
  lastSaleDate: string | null
  articleCount: number
  figures: PeriodSalesFigures
}

export type PeriodSalesReport = {
  from: string
  to: string
  total: PeriodSalesFigures
  articleCount: number
  brands: { name: string; articleCount: number }[]
  regions: PeriodSalesNode[]
  /** Suma sklepu porównania (`compareStore`); `null` bez porównania. */
  otherTotal: PeriodSalesFigures | null
  otherArticleCount: number | null
  /** Udział każdego sklepu przy złączeniu (`joinStores`), bieżący pierwszy; bez złączenia puste. */
  stores: PeriodSalesStore[]
}

export type PeriodSalesDepth = 'REGION' | 'FAMILY' | 'SUBFAMILY' | 'ARTICLE'

/** Podział wydruku i Excela sprzedaży za okres. */
export type PeriodSalesBreakdown = 'NONE' | 'DAY' | 'WEEK' | 'MONTH' | 'QUARTER'

/** Pierwszy dzień tygodnia w podziale na tygodnie (jak `java.time.DayOfWeek`). */
export type PeriodSalesWeekStart = 'MONDAY' | 'THURSDAY'

/** Jeden okres podziału z sumami (te same filtry co raport). */
export type PeriodSalesSlice = {
  label: string
  from: string
  to: string
  articleCount: number
  figures: PeriodSalesFigures
}

/** Sumy pozycji w dniu albo w okresie (sprzedaż dzienna). */
export type DailySalesFigures = {
  quantity: number
  saleValueGross: number
  saleValueNet: number
  marginValue: number
}

/** `days`: jedna pozycja na każdy dzień raportu, `null` = brak sprzedaży. Kod pusty = bez nomenklatury. */
export type DailySalesLine = {
  code: string
  name: string | null
  /** CATEGORY: kod = id kategorii albo `pozostale`. */
  level: 'CATEGORY' | 'REGION' | 'FAMILY' | 'TOTAL'
  days: (DailySalesFigures | null)[]
  sum: DailySalesFigures | null
  children: DailySalesLine[]
}

export type DailySalesReport = {
  from: string
  to: string
  days: string[]
  lastSaleDate: string | null
  total: DailySalesLine
  regions: DailySalesLine[]
}

export type DailySalesLevel = 'REGION' | 'FAMILY'
export type DailySalesMeasure = 'GROSS' | 'NET' | 'MARGIN' | 'MARGIN_PERCENT' | 'QUANTITY'
export type DailySalesLayout = 'DAYS_AS_COLUMNS' | 'DAYS_AS_ROWS'
export type DailySalesGrouping = 'NOMENCLATURE' | 'CATEGORY'

export type TopSalesReport = {
  from: string
  to: string
  metric: TopSalesMetric
  level: TopSalesLevel
  limit: number
  minQuantity: number
  maxPromotionMarginPercent: number
  rankStoreId: string
  /** Sklep rankingu na początku, dalej porównywane. */
  stores: {
    id: string
    number: string
    name: string
    articleCount: number
    promotionSkipped: number
    noCostSkipped: number
  }[]
  groups: TopSalesGroup[]
  /** Marki do filtra (wielkimi literami) z artykułów sklepu rankingu po filtrze nomenklatury. */
  brands: { name: string; articleCount: number }[]
}

/** Sprzedaż dzień po dniu do wykresu; każdy dzień okresu, bez sprzedaży z zerami. */
/** Co pokazuje wykres wyników sklepu na pulpicie: ilość, sprzedaż brutto albo marża zł (ustawienie konta). */
export type DashboardChartMetric = 'QUANTITY' | 'SALES' | 'MARGIN'

export type DashboardSettings = { salesChartMetric: DashboardChartMetric }

export type SalesHistory = {
  from: string
  to: string
  /** {@code lossValue}: straty dnia, likwidacje w wartości zakupu netto (0 = bez likwidacji). */
  days: { date: string; figures: SalesFigures; lossValue: number }[]
  total: SalesFigures
  /** Straty okresu (likwidacje, wartość zakupu netto). */
  lossValue: number
}

/** Połączony artykuł: ITM8, nazwa z kartoteki i EAN (bez zer wiodących), przez który się połączył. */
export type MergedArticle = {
  itm8: string
  name: string | null
  ean: string
}

/** Ceny artykułu w obowiązującym cadencier: zakup netto i sprzedaż brutto sztuki, numer i dzień jego wejścia. */
export type CadencierPrice = {
  nrCad: string
  from: string
  purchasePrice: number | null
  salePrice: number | null
}

/** Karta sklepu i ITM8 z cadencier z tym samym EAN-em, który ma być na niej priorytetowy. */
export type CadPriorityItem = {
  topItm8: string
  topEan: string | null
  topName: string
  topBrand: string | null
  topMark: string | null
  topPurchasePrice: number | null
  topSalePrice: number | null
  itm8: string
  ean: string | null
  name: string | null
  brand: string | null
  subfamilyCode: string | null
  supplier: string | null
  stock: number | null
  salePrice: number | null
  purchasePrice: number | null
  active: boolean
  /** Co jest do zrobienia na karcie. */
  task: 'PRIORITY' | 'ACTIVE' | 'PRIORITY_AND_ACTIVE'
  match: 'MAIN_EAN' | 'MULTI_CODE' | 'SCALE_CODE'
  /** ITM8 z cadencier był kiedyś w kartotece sklepu. */
  topKnown: boolean
  /** Inne ITM8 z cadencier z tym EAN-em (paletowy, inny rozmiar). */
  alternatives: { itm8: string; name: string; purchasePrice: number | null }[]
  /** FAILED: zlecono, ale nowszy raport kartoteki dalej ma inny ITM8. */
  status: 'TODO' | 'WAITING' | 'FAILED'
  run: {
    id: string
    /** `AGENT`: zlecił sam serwer po aktualizacji danych. */
    source: 'MACRO' | 'MANUAL' | 'AGENT'
    createdAt: string
    createdBy: string | null
    /** Dlaczego makro pominęło artykuł. */
    failure: string | null
  } | null
  /**
   * ITM8 z cadencier jest w Mercalys już na innej karcie („Ten kod ITM jest już przyznany”): do ręcznej poprawy.
   * `otherItm8`: karta, na której jest dziś EAN widziany z tym ITM8; `reason`: powód z makra.
   */
  conflict: { ean: string | null; otherItm8: string | null; otherName: string | null; reason: string | null } | null
}

export type CadPriorityReport = {
  nrCad: string | null
  from: string | null
  catalogGeneratedAt: string | null
  topCount: number
  setCount: number
  variantCount: number
  absentCount: number
  /** Po aktualizacji danych poprawia je komputer sklepu. */
  automatic: boolean
  items: CadPriorityItem[]
}

export type CadPriorityRunResult = { macro: string | null; runIds: string[]; report: CadPriorityReport }

/** Artykuł rejonów 32/33 bez PLU na EAN-ie priorytetowym (PluPriorityReport.Item). */
export type PluPriorityItem = {
  itm8: string
  /** EAN priorytetowy z kartoteki. */
  ean: string
  name: string | null
  brand: string | null
  nomenclature: string | null
  subfamilyCode: string | null
  active: boolean
  stock: number | null
  salePrice: number | null
  /** Inne kody wagi artykułu (multikody): tam bywa stare PLU. */
  otherEans: string[]
  /** Powód, dla którego makro tego nie zrobi; `null` = do makra. */
  manual: string | null
  status: 'TODO' | 'WAITING' | 'FAILED'
  run: {
    id: string
    source: 'MACRO' | 'MANUAL' | 'AGENT'
    createdAt: string
    createdBy: string | null
    failure: string | null
  } | null
}

export type PluPriorityReport = {
  regions: string[]
  catalogGeneratedAt: string | null
  total: number
  withPlu: number
  /** Bez wartości PLU, bo raport kartoteki był bez tej kolumny. */
  unknown: number
  /** Po aktualizacji danych PLU zakłada komputer sklepu. */
  automatic: boolean
  items: PluPriorityItem[]
}

export type PluPriorityRunResult = { macro: string | null; runIds: string[]; report: PluPriorityReport }

/** Artykuł z kartoteki: ceny, stan i rotacja z ostatniego raportu kartoteki, w którym był. */
export type SalesArticle = {
  itm8: string
  ean: string
  name: string | null
  brand: string | null
  supplier: string | null
  unit: string | null
  active: boolean | null
  salePrice: number | null
  purchasePrice: number | null
  /** Z kodu stawki z kartoteki, bez niego z ostatniego dokumentu artykułu. */
  vatPercent: number | null
  /** STAN, może być ujemny. */
  stock: number | null
  rotation: number | null
  caseSize: number | null
  /** PLU z raportu kartoteki; ten sam numer może mieć kilka artykułów (różne działy). */
  plu: string | null
  reportGeneratedAt: string | null
  /** Rejon, rodzina, podrodzina (te, które są w nomenklaturze sklepu). */
  nomenclaturePath: NomenclatureOption[]
  /** Artykuł na bieżącej liście cadencier sklepu. */
  cadencier: boolean
  /** CENA_CAD z ostatniego raportu kartoteki (cena narzucona przez centralę). */
  cadencierPrice: number | null
  /** Dzisiejsze ceny artykułu aktywnego w cadencier (plik TOP); puste, gdy artykułu w nim nie ma. */
  cadencierCurrent: CadencierPrice | null
  /** Trwająca dziś promocja z kasy; `salePrice` jest wtedy ceną regularną. */
  promoPrice: number | null
  promoFrom: string | null
  promoTo: string | null
  /**
   * Artykuły usunięte z kartoteki, których EAN przeszedł na ten artykuł (multikod): ich sprzedaż i dokumenty liczą
   * się na tej karcie.
   */
  mergedArticles: MergedArticle[]
  /** Artykuł, z którym połączono ten, gdy sam został usunięty z kartoteki. */
  mergedInto: MergedArticle | null
}

/**
 * Kody artykułu w sklepie: główny EAN z kartoteki (`mainEan`, pusty spoza kartoteki), EAN-y z multikodów (obowiązujące
 * i dawne) i pary ITM8 + EAN z raportów kartoteki, a przy każdym EAN-ie inne artykuły, do których jest przypisany teraz.
 */
export type ArticleCodes = {
  itm8: string
  name: string | null
  mainEan: string | null
  eans: ArticleCode[]
}

export type ArticleCode = {
  ean: string
  /** Bieżący EAN z kartoteki. */
  main: boolean
  /** Pierwszy i ostatni raport kartoteki z tą parą ITM8 + EAN. */
  catalogFirstSeen: string | null
  catalogLastSeen: string | null
  /** Wpis z multikodów; `current` = w najnowszym raporcie multikodów. */
  multicode: {
    prio: boolean
    current: boolean
    saleUnit: string | null
    salePack: number | null
    priceFactor: number | null
    salePrice: number | null
    removalDate: string | null
    firstSeen: string | null
    lastSeen: string | null
  } | null
  /** Inne artykuły z tym kodem: MAIN (ich główny EAN), MULTICODE, CATALOG (para z raportu kartoteki). */
  otherArticles: { itm8: string; name: string | null; source: 'MAIN' | 'MULTICODE' | 'CATALOG' }[]
}

/**
 * Dostawa artykułu (przyjęcie PZ): ilość i cena zakupu netto sztuki po korektach przypiętych do przyjęcia.
 * `original*` to wartości z bonu, gdy korekty je zmieniły, inaczej `null`.
 */
export type ArticleDelivery = {
  documentId: string
  documentNumber: string
  documentDate: string
  supplierCode: string | null
  supplierName: string | null
  quantity: number
  purchasePrice: number | null
  purchaseValue: number
  corrected: boolean
  originalQuantity: number | null
  originalPurchasePrice: number | null
  originalPurchaseValue: number | null
  /**
   * Kody MEA, na które przyszła dostawa: z dostawy z bazy tego przyjęcia (Nr_Bl = nr dok. dostawcy) i z formularzy
   * MEA (ITM8 promocyjny w linii przyjęcia); pusta, gdy towar nie przyszedł na gazetkę.
   */
  meaCodes: string[]
  /** Te same kody z nazwą i okresem promocji (bez pobranego formularza sam numer). */
  mea: { number: string; title: string | null; promoFrom: string | null; promoTo: string | null }[]
  /** Cena zakupu poprzedniej (starszej) dostawy, bez względu na sortowanie i wyszukiwanie. */
  previousPurchasePrice: number | null
}

/** Strona listy w karcie artykułu: wiersze i ile pasuje do wyszukiwania na wszystkich stronach. */
export type ArticleRowsPage<T> = { items: T[]; total: number }

/**
 * Stan zamówienia gazetki MEA artykułu: z aplikacji z kartonami (ORDERED) albo bez tego artykułu (NOT_ORDERED), plik
 * w kolejce do ATHOS (QUEUED), wysłane z ATHOS bez znanych ilości (SENT), rezerwacja otwarta (OPEN), zamknięta i nic
 * nie wysłano (CLOSED), zamknięta bez wczytanego dziennika ATHOS (UNKNOWN).
 */
export type ArticleMeaStatus = 'ORDERED' | 'NOT_ORDERED' | 'QUEUED' | 'SENT' | 'OPEN' | 'CLOSED' | 'UNKNOWN'

/** Gazetka MEA artykułu, która trwa albo dopiero będzie; `colis` rozrzutu `null` = ilości nie znamy. */
export type ArticleMea = {
  number: string
  title: string | null
  promoFrom: string | null
  promoTo: string | null
  reservationTo: string | null
  meaItm8: string
  unitsPerPack: number | null
  status: ArticleMeaStatus
  orderedAt: string | null
  orderedBy: string | null
  athosSentAt: string | null
  athosColis: number | null
  dispatches: { index: number; date: string; colis: number | null }[]
}

/** Protokół artykułu: dokument inny niż przyjęcie i korekta; {@code label} to rodzaj do pokazania. */
export type ArticleProtocol = {
  documentId: string
  documentType: string
  documentNumber: string
  documentDate: string
  label: string
  gratis: boolean
  quantity: number
}

/**
 * Strona listy dokumentów (po 100). {@code type.documentCount} to wszystkie dokumenty typu, {@code matchingCount}
 * i sumy - pasujące do wyszukiwania (wiersz "Razem").
 */
export type DocumentPage = {
  type: DocumentTypeSummary
  lastReportGeneratedAt: string | null
  documents: DocumentSummary[]
  page: number
  hasMore: boolean
  matchingCount: number
  purchaseTotal: number
  saleTotal: number
}

/**
 * Zamknięty raport przyjęć za okres (daty RRRR-MM-DD). {@code pendingChanges}: przyjęcia z tego okresu zmienione po
 * zamknięciu, trafią do następnego raportu; {@code cancellable}: ostatnie zamknięcie, da się je cofnąć.
 */
export type DeliveryReportClosing = {
  id: string
  periodFrom: string
  periodTo: string
  closedAt: string
  closedBy: string | null
  cancelledAt: string | null
  pendingChanges: number
  cancellable: boolean
}

/** Dostawca pomijany w raporcie przyjęć (kod z linii dokumentów). */
export type DeliveryReportExcludedSupplier = {
  code: string
  name: string | null
}

export type DeliveryReportClosingsOverview = {
  closings: DeliveryReportClosing[]
  pendingChanges: number
  excludedSuppliers: DeliveryReportExcludedSupplier[]
}

export type DocumentLine = {
  id: string
  lineNumber: number
  supplierCode: string | null
  supplierName: string | null
  nomenclatureCode: string | null
  nomenclatureName: string | null
  itm8: string
  ean: string | null
  name: string | null
  brand: string | null
  unit: string | null
  quantity: number
  purchasePrice: number | null
  salePriceCurrent: number | null
  salePriceDocument: number | null
  purchaseValue: number | null
  saleValueGross: number | null
  saleValueNet: number | null
  vatRate: number | null
  vatValue: number | null
  marginValue: number | null
  marginPercent: number | null
}

export type Document = DocumentSummary & {
  type: string
  typeLabel: string
  typeSingular: string
  /** Typ można rejestrować jako gratis (przeniesienia stanów). */
  gratisAllowed: boolean
  /** ITM8 artykułów z listy gratisów sklepu, które są w liniach dokumentu. */
  gratisItm8s: string[]
  /** Do dokumentu można przypiąć fakturę z KSeF (przyjęcia i korekty od dostawcy). */
  ksefLinkable: boolean
  /** Do dokumentu można wpisać fakturę spoza KSeF (przyjęcia i ich korekty). */
  manualInvoiceAllowed: boolean
  /** Numer dokumentu dostawcy z raportu; inny niż obowiązujący, gdy ktoś go poprawił. */
  reportSupplierDocumentNumber: string | null
  /** Ręczna poprawka numeru dokumentu dostawcy ({@code null} = numer z raportu). */
  supplierDocumentNumberEditedAt: string | null
  supplierDocumentNumberEditedBy: string | null
  /** Numer dokumentu dostawcy można poprawić (przyjęcia PZ). */
  supplierDocumentNumberEditable: boolean
  /** Przyjęcie PZ można oznaczyć jako błąd: znika z listy dokumentów i z raportów. */
  errorMarkable: boolean
  /** Kto oznaczył dokument jako błąd ({@code errorMarkedAt} w podsumowaniu). */
  errorMarkedBy: string | null
  updatedAt: string
  lines: DocumentLine[]
  /** Zamówienia garmażu jadące na tym dokumencie (tylko ruchy międzymagazynowe). */
  deliOrders: LinkedDeliOrder[]
  /** Dokument można wystawić dla sklepu zaprzyjaźnionego (ruchy międzymagazynowe). */
  transferTargetAllowed: boolean
  /** Do przyjęcia PZ można przypinać korekty; wartości i wydruk bonu liczą się razem z nimi. */
  correctable: boolean
  /** Korekty przypięte do przyjęcia, od najstarszej. */
  corrections: DeliveryCorrection[]
  /** Przyjęcie po korektach; {@code null}, gdy nie ma korekt. */
  corrected: CorrectedDelivery | null
  /** Korektę (błędu sklepu, od dostawcy) można przypiąć do przyjęcia. */
  attachableToDelivery: boolean
  /** Ruch międzymagazynowy innego sklepu, który ten dokument potwierdza jako przyjęty. */
  transferReceiptOf: { id: string; number: string; fromStore: StoreSummary } | null
}

export type LinkedDeliOrder = {
  orderId: string
  storeNumber: string
  storeName: string
  deliveryDate: string
}

/** Skład na 1 kg wyrobu albo na cały przepis (wtedy z wydajnością w kg). */
export type CalculationMode = 'PER_KG' | 'PER_BATCH'

/** Gotowy wyrób z kartoteki (nomenklatury 24, 36, 46); {@code calculationId}, gdy ma już kalkulację. */
export type FinishedProduct = {
  productId: string
  itm8: string
  ean: string
  name: string | null
  brand: string | null
  nomenclature: string | null
  unit: string
  /** Obecna cena na półce. */
  salePrice: number | null
  active: boolean | null
  calculationId: string | null
}

/** Kalkulacja na liście: koszt 1 kg z zapamiętanych cen składników i cena sprzedaży (narzut + VAT, do ,99 zł). */
export type PriceCalculationSummary = {
  id: string
  /** Pusty, gdy wyrobu jeszcze nie ma w kartotece (wtedy `name` wpisano w kreatorze) i w starych kalkulacjach. */
  product: FinishedProduct | null
  name: string
  mode: CalculationMode
  batchYield: number | null
  vatRate: number
  /** Marża doliczana do kosztu: docelowa wyrobu, a bez niej standardowa. */
  markupPercent: number
  /** Marża ustawiona na wyrobie. */
  targetMarkup: number | null
  /** 0 = kalkulacja bez przepisu (z automatycznego importu). */
  itemCount: number
  totalCost: number
  /** Pusty, gdy przy całym przepisie brakuje wydajności. */
  costPerKg: number | null
  /** Wyrób na sztuki: ile sztuk z 1 kg albo z przepisu i średnia waga sztuki w kg; puste = na wagę. */
  pieceCount: number | null
  pieceWeight: number | null
  /** Koszt sprzedawanej jednostki (sztuki albo 1 kg); tej samej jednostki dotyczą ceny. */
  unitCost: number | null
  /** Cena do eksportu: własna, a bez niej wyliczona. */
  salePrice: number | null
  /** Koszt + marża + VAT, w górę do ,99 zł. */
  calculatedPrice: number | null
  /** Własna cena zamiast wyliczonej. */
  manualPrice: number | null
  manualPriceSetBy: string | null
  manualPriceSetAt: string | null
  /** Czas pracy w minutach (na przepis, przy składzie na 1 kg na 1 kg) i stawka zł/h; koszt pracy wliczony w koszt. */
  laborMinutes: number | null
  laborRate: number | null
  laborCost: number | null
  /** Receptura rzeźni, z której powstaje kalkulacja (zmienia się w recepturze). */
  recipeId: string | null
  /** Składniki bez ceny - koszt jest wtedy zaniżony. */
  missingPriceCount: number
  pricesRefreshedAt: string | null
  updatedBy: string | null
  updatedAt: string
}

export type PriceSource = 'DELIVERY' | 'CATALOG'

/**
 * Produkt z kartoteki jako składnik. {@code unit}: jednostka ilości (kg, L, szt.), {@code unitCost}: cena zakupu
 * tej jednostki z ostatniej dostawy PZ albo z kartoteki. W wynikach wyszukiwania {@code quantity}, {@code cost}
 * i {@code pricedAt} są puste.
 */
export type PriceProduct = {
  productId: string
  itm8: string
  ean: string
  name: string | null
  brand: string | null
  /** Kod podrodziny bez spacji ("366002"), pusty bez nomenklatury w kartotece. */
  nomenclature: string | null
  unit: string
  /** Średnia waga 1 sztuki w kg (składniki liczone na sztuki), zapamiętana dla produktu w sklepie. */
  pieceWeight: number | null
  unitCost: number | null
  priceSource: PriceSource | null
  priceDocumentId: string | null
  priceDocumentNumber: string | null
  priceDate: string | null
  active: boolean | null
  quantity: number | null
  cost: number | null
  pricedAt: string | null
}

export type PriceCalculation = Omit<PriceCalculationSummary, 'itemCount'> & {
  items: PriceProduct[]
}

/** Kalkulacja do pliku CADBEZP: ceny zakupu za sprzedawaną sztukę i dostawca z kartoteki (osobny plik na dostawcę). */
export type PurchaseFileLine = {
  calculationId: string
  name: string
  ean: string
  supplier: string | null
  currentPrice: number | null
  purchasePrice: number
  /** Składniki bez ceny: koszt jest zaniżony. */
  missingPriceCount: number
  /** Artykuł na sztuki, a koszt kalkulacji jest na 1 kg. */
  countedInPieces: boolean
}

/** Sklep zaprzyjaźniony: zakładka u góry kalkulatora. */
export type PartnerStore = {
  id: string
  number: string
  name: string
}

/** Kalkulacja sklepu zaprzyjaźnionego z jego ceną i artykułem, do którego sklep ją przypisał. */
export type PartnerCalculation = {
  calculationId: string
  sourceProductId: string
  name: string
  ean: string
  /** Cena sąsiada; przy `withoutRecipe` jego cena z półki. */
  salePrice: number | null
  vatRate: number
  withoutRecipe: boolean
  link: {
    id: string
    /** Z automatycznego przypisania: do sprawdzenia. */
    auto: boolean
    itm8: string
    ean: string
    name: string | null
    brand: string | null
    /** Nasza cena na półce. */
    salePrice: number | null
  } | null
}

/** Automatyczne przypisanie: nowe przypisania ({@code ids}, do cofnięcia) i ile wyrobów zostało bez artykułu. */
export type AutoLink = {
  ids: string[]
  left: number
}

/** Kalkulacje bez przepisu założone importem ({@code ids}, do cofnięcia) i wyroby pominięte, bo już mają kalkulację. */
export type CalculationImport = {
  ids: string[]
  skipped: number
}

export type PriceCalculationRequest = {
  /** {@code null}: wyrobu nie ma jeszcze w kartotece, kalkulacja nosi nazwę `name`. */
  productId: string | null
  name: string | null
  mode: CalculationMode
  batchYield: number | null
  vatRate: number
  /** Marża docelowa w procentach; {@code null} - standardowa. */
  targetMarkup: number | null
  /** Własna cena sprzedaży 1 kg; {@code null} - wyliczona. */
  manualPrice: number | null
  /** {@code pieceWeight}: waga 1 sztuki w kg, tylko przy składnikach na sztuki; {@code null} ją czyści. */
  items: { productId: string; quantity: number; pieceWeight: number | null }[]
  /** Czas pracy w minutach i stawka zł/h; bez któregoś nie ma kosztu pracy. */
  laborMinutes: number | null
  laborRate: number | null
  /** Wyrób na sztuki: ile sztuk wychodzi z 1 kg albo z całego przepisu; {@code null} - na wagę. */
  pieceCount: number | null
}

/**
 * Podgląd "Odśwież ceny" dla kalkulacji: cena teraz (własna albo wyliczona), wyliczona przed i po odświeżeniu.
 * {@code needsDecision}: ma własną cenę, a wyliczona się zmienia, albo wyliczona zmienia się o 10% i więcej.
 */
export type PriceChange = {
  calculationId: string
  name: string
  ean: string | null
  currentPrice: number | null
  manualPrice: number | null
  previousCalculatedPrice: number | null
  newCalculatedPrice: number | null
  changePercent: number | null
  needsDecision: boolean
}

/** KEEP: zostaje cena sprzed odświeżenia; ACCEPT: nowa wyliczona. */
export type RefreshChoice = 'KEEP' | 'ACCEPT'

/** Połączenie sklepu z KSeF bez sekretów; stan pobierania faktur (wspólny dla firmy) jest w {@link KsefOverview}. */
export type KsefConnection = {
  nip: string
  certificateSubject: string
  certificateValidTo: string
  updatedBy: string | null
  updatedAt: string
  testedAt: string | null
  testOk: boolean | null
  testMessage: string | null
}

/** Firma (NIP) połączona z KSeF w innych sklepach użytkownika - może do niej podłączyć sklep bez certyfikatu. */
export type KsefCompany = {
  nip: string
  stores: string[]
}

/** IDWew sklepu: faktury z nim w Podmiocie 3 trafiają do listy tego sklepu. */
export type KsefInternalId = {
  id: string
  internalId: string
  name: string | null
  createdBy: string | null
  createdAt: string
}

export type KsefSkippedSupplier = {
  id: string
  nip: string
  name: string | null
  createdBy: string | null
  createdAt: string
}

/** IDWew z pobranych faktur; {@code assigned} = sklep ma go już na liście. */
export type KsefSeenInternalId = {
  internalId: string
  name: string | null
  invoiceCount: number
  assigned: boolean
}

export type KsefSettings = {
  /** NIP firmy z ustawień sklepu ({@code null} = nie wpisany). */
  storeNip: string | null
  connection: KsefConnection | null
  internalIds: KsefInternalId[]
  seenInternalIds: KsefSeenInternalId[]
  skippedSuppliers: KsefSkippedSupplier[]
  companies: KsefCompany[]
  /** Inne aktywne sklepy użytkownika z NIP-em tej firmy (przy połączonym sklepie). */
  otherStores: KsefCompanyStore[]
  /** Ile innych sklepów użytkownika nie ma NIP-u - nie wiadomo, czy należą do tej firmy. */
  otherStoresWithoutNip: number
}

/** Inny sklep użytkownika z NIP-em tej samej firmy; {@code connected} = ma już jej połączenie z KSeF. */
export type KsefCompanyStore = {
  id: string
  number: string
  name: string
  connected: boolean
}

export type KsefOverview = {
  configured: boolean
  nip: string | null
  syncedAt: string | null
  syncOk: boolean | null
  syncMessage: string | null
  /** Pobieranie trwa w tle (przycisk albo harmonogram); {@code syncNewInvoices}: ile nowych już zapisano. */
  syncRunning: boolean
  syncStartedAt: string | null
  syncNewInvoices: number
  invoiceCount: number
  internalIds: KsefInternalId[]
}

/**
 * Wiersz faktury; {@code entered}: faktura ma dokument sklepu ({@code deliveries}: przyjęcie z jej numerem albo
 * przypięty dokument) albo oznaczono ją ręcznie.
 */
export type KsefInvoice = {
  id: string
  ksefNumber: string
  invoiceNumber: string
  issueDate: string
  invoicingDate: string
  sellerNip: string
  sellerName: string | null
  netAmount: number
  grossAmount: number
  vatAmount: number
  currency: string
  invoiceType: string
  correction: boolean
  hasAttachment: boolean
  internalIds: string[]
  entered: boolean
  enteredBy: string | null
  enteredAt: string | null
  /** Sklep firmy, w którym oznaczono ją ręcznie (faktura wprowadzona w jednym sklepie jest wprowadzona we wszystkich). */
  enteredStoreId: string | null
  enteredStore: string | null
  deliveries: KsefInvoiceDocument[]
  supplierSkipped: boolean
  /** Przy korekcie: numery faktur, które koryguje (z XML); `null`, dopóki XML korekty nie został odczytany. */
  correctedInvoices: string[] | null
  /** Przy korekcie: czy zmienia ilości, a nie tylko kwoty (z XML); `null` przed odczytem i przy fakturze. */
  quantityChange: boolean | null
  /** Refaktura bazy: kod dostawcy w bazie z XML (np. 09295), `null` przy zwykłej fakturze. */
  baseSupplierCode: string | null
  /** Refaktura bazy: numer faktury dostawcy (baza ucina go do 10 znaków). */
  baseSupplierInvoice: string | null
  /** Dostawca przypisany do kodu z bazy w ustawieniach okna wczytywania faktur. */
  baseSupplierName: string | null
  /** Numery WZ z XML faktury (np. 09516050250 w fakturze zbiorczej bazy); puste, dopóki XML nie został odczytany. */
  deliveryNotes: string[]
}

/**
 * Dokument sklepu firmy z fakturą; {@code linked} = przypięty ręcznie (da się odpiąć), inaczej przyjęcie z jej
 * numerem. {@code storeId}/{@code store}: sklep dokumentu - może to być inny sklep tej samej firmy.
 */
export type KsefInvoiceDocument = {
  id: string
  type: string
  typeSingular: string
  number: string
  linked: boolean
  storeId: string
  store: string
}

export type KsefInvoicePage = {
  invoices: KsefInvoice[]
  page: number
  hasMore: boolean
  matchingCount: number
  netTotal: number
  grossTotal: number
  /** Konto widzi tylko faktury dostawców z listy dostawców sklepu. */
  listedSuppliersOnly: boolean
  /** Wpisany NIP dostawcy spoza listy: najwyżej 3 jego faktury z ostatniego miesiąca. */
  nipLookup: boolean
}

/** Konto sklepu i to, czy w Fakturach KSeF widzi wszystkich dostawców (z urzędu albo włączone przez Aderona). */
export type KsefSupplierAccess = {
  userId: string
  name: string
  rankName: string | null
  reason: 'OWNER' | 'ADERON' | 'ACCOUNTING' | 'GRANTED' | 'NONE'
  allSuppliers: boolean
}

/** Sklep, dla którego wystawiono ruch międzymagazynowy; {@code enteredAt}, gdy sklep wprowadził go u siebie. */
/** Dokument sklepu docelowego potwierdzający wprowadzenie ruchu międzymagazynowego. */
export type TransferReceipt = {
  documentId: string
  number: string
  documentDate: string
  purchaseValue: number
  linkedBy: string | null
  linkedAt: string
}

export type TransferTarget = {
  store: StoreSummary
  createdBy: string | null
  createdAt: string
  enteredBy: string | null
  enteredAt: string | null
  /** Pusty = dokument czeka, aż sklep przypnie swój dokument przyjęcia. */
  receipt: TransferReceipt | null
}

/** Ruch międzymagazynowy innego sklepu wystawiony dla tego sklepu; {@code id} to id wpisu, nie dokumentu. */
export type IncomingTransfer = {
  id: string
  fromStore: StoreSummary
  number: string
  documentDate: string
  lineCount: number
  purchaseValue: number
  saleValueGross: number
  createdBy: string | null
  createdAt: string
  enteredBy: string | null
  enteredAt: string | null
  /** Kto i kiedy ostatnio wpisał ilości, które naprawdę przyjechały. */
  receivedBy: string | null
  receivedAt: string | null
  /** Dokument tego sklepu potwierdzający wprowadzenie; pusty = ruch czeka. */
  receipt: TransferReceipt | null
  /** Numery poprawek sklepu wysyłającego: linie i wartości są już po nich. */
  corrections: string[]
  /** Pusta na liście, z liniami w szczegółach. */
  lines: DocumentLine[]
  /** Przyjęte ilości; linia bez wpisu przyjechała w ilości z dokumentu. */
  received: { lineId: string; quantity: number }[]
}

/** Znajomość albo zaproszenie od strony sklepu: {@code store} to drugi sklep, {@code sent} - ten sklep zapraszał. */
export type StorePartner = {
  id: string
  store: StoreSummary
  sent: boolean
  invitedBy: string | null
  invitedAt: string
  acceptedBy: string | null
  /** Pusty = zaproszenie czeka na odpowiedź. */
  acceptedAt: string | null
}

export type StorePartners = {
  partners: StorePartner[]
  invitableStores: StoreSummary[]
}

/**
 * Liczby wiersza podsumowania sprzedaży i strat (zł i %). Marża i marża po stratach w % od sprzedaży brutto, straty
 * w % od sprzedaży brutto, udział = sprzedaż brutto w sprzedaży brutto sklepu. Procent pusty, gdy nie ma od czego liczyć.
 */
export type PeriodSummaryFigures = {
  saleValueNet: number
  saleValueGross: number
  costValue: number
  marginValue: number
  marginPercent: number | null
  lossValue: number
  lossPercent: number | null
  marginAfterLossesValue: number
  marginAfterLossesPercent: number | null
  sharePercent: number | null
}

/** Wiersz podsumowania: nagłówek grupy (bez liczb), rejon albo suma grupy; {@code depth} 0 = grupa najwyższa. */
export type PeriodSummaryLine = {
  kind: 'GROUP' | 'REGION' | 'SUBTOTAL'
  depth: number
  /** Kod rejonu; pusty = bez nomenklatury. */
  code: string | null
  name: string | null
  figures: PeriodSummaryFigures | null
  marginBudgetPercent: number | null
  maxLossPercent: number | null
}

/** Rozwinięty wiersz podsumowania: rodziny, podrodziny albo artykuły (udział pusty, liczy go przeglądarka). */
export type PeriodSummaryLevel = {
  level: SalesComparisonLevel
  rows: {
    /** Kod nomenklatury albo ITM8 artykułu. */
    code: string
    name: string | null
    ean: string | null
    brand: string | null
    figures: PeriodSummaryFigures
  }[]
}

export type PeriodSummary = {
  storeNumber: string
  storeName: string
  from: string
  to: string
  lastSaleDate: string | null
  documentsCoveredUntil: string | null
  salesReportGeneratedAt: string | null
  documentsReportGeneratedAt: string | null
  budgetsSet: boolean
  lines: PeriodSummaryLine[]
  total: PeriodSummaryFigures
}

/** Gratisy za handel / ekspozycję i za straty, sprzedaż brutto i udział gratisów w niej (pusty bez sprzedaży). */
export type GratisFigures = {
  tradeValue: number
  lossValue: number
  gratisValue: number
  saleValueGross: number
  gratisPercent: number | null
  /** Straty: likwidacje wg daty dokumentu w cenach sprzedaży brutto (jak gratis); w Razem całego sklepu. */
  liquidationValue: number
  /** Ile % strat pokrywają gratisy za pokrycie strat (pusty bez likwidacji). */
  lossCoverPercent: number | null
}

/** Gratisy jednego dostawcy w rejonie; wartości dokumentów to tylko ich linie z tego rejonu. */
export type GratisReportSupplier = {
  supplierId: string
  /** Pusty u dostawcy dodanego ręcznie. */
  code: string | null
  name: string
  tradeValue: number
  lossValue: number
  gratisValue: number
  documents: {
    documentId: string
    documentType: string
    documentNumber: string
    documentDate: string
    kind: 'TRADE' | 'LOSSES'
    saleValueGross: number
  }[]
}

export type GratisReportRegion = {
  code: string
  name: string | null
  figures: GratisFigures
  /** Od największej wartości gratisów. */
  suppliers: GratisReportSupplier[]
}

type GratisStoreFigures = Pick<GratisFigures, 'tradeValue' | 'lossValue' | 'liquidationValue' | 'lossCoverPercent'>

/** Przyjęte gratisy sklepów konta obok siebie. */
export type GratisStoresReport = {
  from: string
  to: string
  stores: {
    storeId: string
    storeNumber: string
    storeName: string
    documentCount: number
    figures: GratisStoreFigures
    documentsCoveredUntil: string | null
  }[]
  total: GratisStoreFigures
}

/** Kafelek raportu gratisów: miesiąc albo podsumowanie okresu (miesiące RRRR-MM), tylko rejony z gratisem. */
export type GratisReportTile = {
  from: string
  to: string
  label: string
  documentCount: number
  /** Pusty {@code code} = linie bez nomenklatury. */
  regions: GratisReportRegion[]
  /** {@code saleValueGross} to sprzedaż całego sklepu. */
  total: GratisFigures
}

/** Artykuł aktywny w cadencier ze stanem 0. */
export type ZeroStockItem = {
  itm8: string
  ean: string | null
  name: string | null
  brand: string | null
  stock: number | null
}

/**
 * Stan z kartoteki i rotacja tygodniowa liczona tylko z dni na stanie ({@code days}); puste {@code weekly}, gdy po
 * żadnej dostawie z ostatniego roku nic się nie sprzedało.
 */
export type InStockRotation = {
  itm8: string
  stock: number | null
  weekly: number | null
  days: number | null
}

/** Rodziny w kolejności kodów; pusty {@code cadencierGeneratedAt} = sklep nie ma listy cadencier. */
export type ZeroStockReport = {
  storeNumber: string
  storeName: string
  stockReportGeneratedAt: string | null
  cadencierGeneratedAt: string | null
  selection: NomenclatureOption[]
  itemCount: number
  groups: { code: string; name: string | null; items: ZeroStockReportItem[] }[]
}

/** {@code orderedQuantity}: ilość z wgranych zamówień, pusta = artykuł niezamówiony. */
export type ZeroStockReportItem = ZeroStockItem & { orderedQuantity: number | null }

export type ZeroStockOrderFilter = 'ALL' | 'NOT_ORDERED' | 'ORDERED'

/** Wgrany raport złożonych zamówień z Mercalys; obowiązuje ostatni plik sklepu. */
export type PlacedOrderImport = {
  id: string
  fileName: string
  reportGeneratedAt: string | null
  periodFrom: string
  periodTo: string
  lineCount: number
  importedBy: string | null
  importedAt: string
}

export type StockGapKind = 'MISSING' | 'ONE_OFF' | 'RUNNING_OUT' | 'WRONG_STOCK'

export type StockGapItem = {
  kind: StockGapKind
  itm8: string
  ean: string | null
  name: string | null
  brand: string | null
  subfamilyCode: string | null
  cadencier: boolean
  stock: number
  typicalWeek: number
  weeksSold: number
  lastSale: string
  silentDays: number
  missedQuantity: number
  coverDays: number | null
  weeklyMargin: number
  lastDeliveryDate: string | null
  recentDeliveries: number
  supplierCode: string | null
  supplierName: string | null
  /** Dostawca przedostatniego przyjęcia, o ile inny (ostatnia dostawa bywa jednorazowa, np. z bazy na gazetkę). */
  previousSupplierCode: string | null
  previousSupplierName: string | null
  previousDeliveryDate: string | null
}

export type StockGapReport = {
  storeNumber: string
  storeName: string
  stockReportGeneratedAt: string | null
  lastSaleDate: string | null
  minWeekly: number
  maxStock: number
  noDeliveryDays: number
  items: StockGapItem[]
}

export type MissingAssortmentCategory = {
  id: string
  name: string
  storeId: string
  storeNumber: string
  storeName: string
  /** Kategoria tego sklepu; kategorii sklepu zaprzyjaźnionego nie da się zmienić ani usunąć. */
  own: boolean
  /** Ile artykułów bieżącego sklepu jest w tej kategorii. */
  articleCount: number
}

export type MissingAssortmentItem = {
  itm8: string
  ean: string | null
  name: string | null
  brand: string | null
  subfamilyCode: string | null
  cadencier: boolean
  stock: number
  salePrice: number | null
  supplierCode: string | null
  supplierName: string | null
  purchases: number
  lastPurchaseDate: string
  lastPurchaseQuantity: number | null
  lastPurchasePrice: number | null
  lastSale: string | null
  /** Dni od ostatniej sprzedaży do ostatniego dnia sprzedaży; puste = nigdy się nie sprzedał. */
  silentDays: number | null
  soldInStock: number | null
  daysInStock: number | null
  /** Sprzedaż tygodniowa liczona tylko z dni, w których towar był na stanie. */
  weeklyInStock: number | null
  weeklyValue: number | null
  categoryId: string | null
  /** Bez kategorii, kupiony okazyjnie: nagle sprzedawał się dużo szybciej niż rodzina i on sam, albo przeniesiony ręcznie. */
  shortDate: boolean
  /** Średnia rotacja tygodniowa pozostałych artykułów rodziny; puste = za mało artykułów. */
  familyWeekly: number | null
}

/** Artykuł do koszyka zakupowego z dostawcami z ostatniego roku, od najświeższej dostawy. */
export type BasketArticleDetails = {
  itm8: string
  ean: string | null
  name: string | null
  brand: string | null
  subfamilyCode: string | null
  stock: number | null
  caseSize: number | null
  purchasePrice: number | null
  cadencier: boolean
  cadencierCurrent: CadencierPrice | null
  suppliers: {
    code: string
    name: string | null
    purchasePrice: number | null
    lastQuantity: number | null
    lastDate: string
    deliveries: number
    /** Która z ostatnich dostaw artykułu jest od tego dostawcy (1 = ostatnia). */
    rank: number
  }[]
}

export type MissingAssortmentReport = {
  storeNumber: string
  storeName: string
  stockReportGeneratedAt: string | null
  lastSaleDate: string | null
  since: string
  months: number
  /** Puste, gdy raport jest według stanu (`maxStock`). */
  silentDays: number | null
  maxStock: number | null
  baseSupplierCodes: string[]
  categories: MissingAssortmentCategory[]
  items: MissingAssortmentItem[]
}

export type NegativeStockDelivery = 'NO_DELIVERY_SINCE' | 'NEVER' | 'DELIVERED_IN' | 'ANY'

export type NegativeStockItem = {
  itm8: string
  ean: string | null
  name: string | null
  brand: string | null
  subfamilyCode: string | null
  cadencier: boolean
  active: boolean
  stock: number
  stockValue: number
  soldQuantity: number
  soldGross: number
  lastSale: string | null
  lastDeliveryDate: string | null
  daysSinceDelivery: number | null
  deliveryDays: number
  periodDeliveries: number
  supplierCode: string | null
  supplierName: string | null
  /** Podobne artykuły na plusie ze stanem zbliżonym do brakującej ilości, najlepiej pasujący pierwszy. */
  counterparts: NegativeStockCounterpart[]
}

export type NegativeStockCounterpart = {
  itm8: string
  ean: string | null
  name: string | null
  brand: string | null
  subfamilyCode: string | null
  stock: number
  stockValue: number
  /** Podobieństwo nazw 0-1. */
  similarity: number
  sameSubfamily: boolean
  sameBrand: boolean
  soldQuantity: number
}

export type NegativeStockReport = {
  storeNumber: string
  storeName: string
  stockReportGeneratedAt: string | null
  lastSaleDate: string | null
  salesFrom: string
  today: string
  delivery: NegativeStockDelivery
  days: number
  from: string | null
  to: string | null
  pairTolerance: number
  items: NegativeStockItem[]
}

export type SlowMovingItem = {
  itm8: string
  ean: string | null
  name: string | null
  brand: string | null
  subfamilyCode: string | null
  cadencier: boolean
  stock: number
  stockValue: number | null
  soldQuantity: number
  weeklyRotation: number
  lastDeliveryDate: string | null
  supplierCode: string | null
  supplierName: string | null
}

/** Artykuł z listy pomijanych w raporcie niesprzedających się. */
/** Raport stanów z własną listą zdjętych artykułów. */
export type ArticleExclusionReport = 'NEGATIVE_STOCK' | 'ZERO_STOCK' | 'SHELF_PRICE'

/** Powód zdjęcia: Ujemne stany zrobione / nie poprawiamy, Zerówki zablokowane. */
export type ArticleExclusionReason = 'DONE' | 'NOT_FIXED' | 'BLOCKED'

export type ReportExcludedArticle = {
  id: string
  itm8: string
  ean: string | null
  name: string | null
  brand: string | null
  reason: ArticleExclusionReason
  excludedBy: string | null
  excludedAt: string
}

export type SlowMovingExcludedItem = {
  id: string
  itm8: string
  ean: string | null
  name: string | null
  brand: string | null
  excludedBy: string | null
  excludedAt: string
}

export type SlowMovingDelivery = {
  documentId: string
  documentNumber: string
  documentDate: string
  supplierCode: string | null
  supplierName: string | null
  purchaseValue: number
  items: { itm8: string; quantity: number; purchaseValue: number }[]
}

/** Sumy i {@code items} po wyborze kategorii; liczby przy zakładkach i lista dostawców przed nim. */
export type SlowMovingReport = {
  storeNumber: string
  storeName: string
  stockReportGeneratedAt: string | null
  from: string
  to: string
  maxRotation: number
  itemCount: number
  unsoldCount: number
  stockValue: number
  allCount: number
  otherCount: number
  categoryCounts: { id: string; count: number }[]
  suppliers: { code: string; name: string | null; count: number }[]
  selection: NomenclatureOption[]
  items: SlowMovingItem[]
  deliveries: SlowMovingDelivery[]
}

export type GratisReport = {
  storeNumber: string
  storeName: string
  from: string
  to: string
  lastSaleDate: string | null
  documentsCoveredUntil: string | null
  months: GratisReportTile[]
  /** Przy kilku miesiącach: ten sam kafelek za cały okres. */
  summary: GratisReportTile | null
}

/** Roczny cel zysku sklepu (ustawienia podsumowania sprzedaży i strat); puste = bez celu. */
export type ProfitTarget = {
  year: number
  marginValue: number | null
  marginAfterLossesValue: number | null
  createdAt: string
  createdByName: string | null
}

/** Ile z celu roku osiągnięto od 1 stycznia do końca okresu; bez celu kwoty są puste. */
export type ProfitTargetProgress = {
  year: number
  from: string
  to: string
  target: ProfitTarget | null
  marginValue: number | null
  marginAfterLossesValue: number | null
}

/** Budżet rejonu w ustawieniach sklepu; puste wartości = bez budżetu. */
export type RegionBudget = {
  regionCode: string
  name: string | null
  marginPercent: number | null
  maxLossPercent: number | null
  updatedBy: string | null
  updatedAt: string | null
}

/**
 * Marża wymagana na pozycji nomenklatury (Ustawienia sklepu): {@code marginPercent} ustawiona na niej,
 * {@code effectivePercent} obowiązująca (własna albo z rodziny / rejonu).
 */
export type NomenclatureMargin = {
  code: string
  name: string
  level: 'REGION' | 'FAMILY' | 'SUBFAMILY'
  marginPercent: number | null
  effectivePercent: number | null
  updatedBy: string | null
  updatedAt: string | null
}

/** Przedział cen [od, do) z końcówką zaokrąglenia ceny sugerowanej; {@code priceTo} null = bez górnej granicy. */
export type PriceRoundingRule = {
  priceFrom: number
  priceTo: number | null
  ending: number
  createdBy: string | null
  createdAt: string | null
}

/** Stała cena sprzedaży brutto wszystkich artykułów dostawcy (Ustawienia sklepu, cena sugerowana we wprowadzaniu danych). */
export type SupplierSalePrice = {
  supplierId: string
  supplierName: string
  supplierCode: string | null
  salePrice: number
  createdBy: string | null
  createdAt: string | null
}

/** Stała marża dostawcy: domyślna i wyjątki na kodach nomenklatury (rejon, rodzina, podrodzina). */
export type SupplierMargin = {
  supplierId: string
  supplierName: string
  supplierCode: string | null
  defaultPercent: number | null
  rules: { code: string; name: string | null; marginPercent: number }[]
  updatedBy: string | null
  updatedAt: string | null
}

export type NomenclatureMarginImport = { changedCount: number; withMarginCount: number }

/** Status wyjaśniania przyjęcia z ceną wyższą niż baza; brak wpisu = do wyjaśnienia. */
export type PriceCheckStatus = 'REPORTED' | 'RESOLVED'

export type PriceCheckReview = {
  id: string
  status: PriceCheckStatus
  note: string | null
  createdBy: string | null
  createdAt: string
}

/**
 * Artykuł z cadencier kupiony u dostawcy innego niż baza. Ceny za sztukę, po korektach. {@code belowMinimum}: marża
 * na bonie poniżej minimum z ustawień; wtedy {@code excessValue} mówi, o ile za drogo.
 */
export type PriceCheckLine = {
  itm8: string
  /** ITM8 z cadencier, gdy dostawca ma artykuł pod własnym ITM8 (połączony po EAN-ie). */
  cadencierItm8: string | null
  ean: string | null
  name: string | null
  brand: string | null
  /** Rejon nomenklatury linii (dwie cyfry), do własnych kategorii raportu. */
  regionCode: string | null
  supplierCode: string | null
  quantity: number
  purchasePrice: number
  purchaseValue: number
  salePriceGross: number | null
  salePriceNet: number | null
  marginPercent: number | null
  belowMinimum: boolean
  targetPurchasePrice: number | null
  excessValue: number
  /** Dzisiejsza cena sprzedaży brutto z cadencier (spoza pliku TOP: CENA_CAD z kartoteki). */
  cadencierPrice: number | null
  /** Dzisiejsza cena zakupu netto z cadencier. */
  cadencierPurchasePrice: number | null
  /** Dzień incydentu zamówienia do bazy (do 10 dni przed przyjęciem), który usprawiedliwia zakup u innego dostawcy. */
  incidentDate: string | null
  incidentReason: string | null
  incidentComment: string | null
  corrected: boolean
}

/** Przyjęcie z artykułami z cadencier od innego dostawcy; puste {@code lines} = po korektach już ich nie ma. */
export type PriceCheckDelivery = {
  id: string
  number: string
  documentDate: string
  supplierCode: string | null
  supplierName: string | null
  supplierDocumentNumber: string | null
  correctionCount: number
  /** Każdy artykuł z cadencier w przyjęciu był wcześniej w incydencie (osobna kategoria raportu). */
  afterIncident: boolean
  purchaseValue: number
  linesPurchaseValue: number
  belowMinimumCount: number
  excessValue: number
  /** O ile drożej niż aktualna cena zakupu z cadencier (tylko linie z tą ceną). */
  cadencierDifferenceValue: number
  review: PriceCheckReview | null
  history: PriceCheckReview[]
  lines: PriceCheckLine[]
}

export type PriceCheckReport = {
  from: string
  to: string
  periodDays: number
  minMarginPercent: number | null
  baseSupplierCodes: string[]
  cadencierCount: number
  cadencierGeneratedAt: string | null
  cadencierImportedAt: string | null
  /** Obowiązujący numer cadencier, z którego są ceny, i dzień jego wejścia; puste bez pliku TOP. */
  cadencierNumber: string | null
  cadencierFrom: string | null
  documentsCoveredUntil: string | null
  documentsReportGeneratedAt: string | null
  incidentDays: number
  lastIncidentDate: string | null
  deliveries: PriceCheckDelivery[]
}

/** Poprzednia dostawa artykułu z ceną z bonu, sprzed korekt. */
export type OverpaymentReference = {
  documentId: string
  documentNumber: string
  documentDate: string
  supplierCode: string | null
  supplierName: string | null
  quantity: number
  purchasePrice: number
}

export type OverpaymentLine = {
  itm8: string
  ean: string | null
  name: string | null
  brand: string | null
  regionCode: string | null
  supplierCode: string | null
  quantity: number
  purchasePrice: number
  purchaseValue: number
  /** Najniższa z cen poprzednich dostaw. */
  referencePrice: number
  overpaidPercent: number
  excessValue: number
  corrected: boolean
  references: OverpaymentReference[]
}

export type OverpaymentDelivery = {
  id: string
  number: string
  documentDate: string
  supplierCode: string | null
  supplierName: string | null
  supplierDocumentNumber: string | null
  correctionCount: number
  linesPurchaseValue: number
  excessValue: number
  review: PriceCheckReview | null
  history: PriceCheckReview[]
  lines: OverpaymentLine[]
}

export type OverpaymentReport = {
  from: string
  to: string
  periodDays: number
  thresholdPercent: number
  referenceCount: number
  largeQuantityFactor: number
  documentsCoveredUntil: string | null
  documentsReportGeneratedAt: string | null
  /** Dostawcy pomijani w raporcie. */
  excludedSuppliers: ReportSupplier[]
  /** Lista dostawców sklepu do wyboru. */
  suppliers: ReportSupplier[]
  deliveries: OverpaymentDelivery[]
}

/** Skąd wiadomo o promocji w dniu przyjęcia: lista promocji, pliki kasy, gazetka, spadek ceny w sprzedaży. */
export type LowMarginPromotion = 'LIST' | 'TILL' | 'LEAFLET' | 'SALES'

export type ReportSupplier = { code: string; name: string }

/** Listy pomijanych w raporcie weryfikującym zakupy: kody nomenklatur, dostawcy i dostawcy sklepu do wyboru. */
export type ReportExclusions = {
  nomenclatures: string[]
  suppliers: ReportSupplier[]
  supplierOptions: ReportSupplier[]
}

export type LowMarginLine = {
  itm8: string
  ean: string | null
  name: string | null
  brand: string | null
  regionCode: string | null
  supplierCode: string | null
  quantity: number
  purchasePrice: number
  purchaseValue: number
  /** Aktualna cena zwykła brutto na kasie, od niej liczy się marża. */
  salePrice: number
  documentSalePrice: number
  promotion: LowMarginPromotion | null
  marginPercent: number
  requiredMargin: number
  /** Cena zakupu dająca marżę wymaganą. */
  targetPurchasePrice: number
  /** Brakująca marża (za niska) albo nadwyżka marży (za wysoka), zawsze na plus. */
  excessValue: number
  corrected: boolean
  deviation: LowMarginDeviation
  /** Artykuł jest dziś w promocji: cena promocyjna i koniec (RRRR-MM-DD); marża i tak z ceny zwykłej. */
  currentPromoPrice: number | null
  currentPromoTo: string | null
  /** Marża % od sprzedaży brutto na cenie promocyjnej (z tej samej ceny zakupu); pusta bez promocji. */
  currentPromoMargin: number | null
}

/** Marża za niska albo za wysoka wobec wymaganej. */
export type LowMarginDeviation = 'LOW' | 'HIGH'

/**
 * Anomalia artykułu w weryfikacji przyjęć: marża za niska albo za wysoka wobec wymaganej, zakup drożej niż
 * w poprzednich dostawach i artykuł z cadencier kupiony poza bazą.
 */
export type DeliveryAnomaly = 'LOW_MARGIN' | 'HIGH_MARGIN' | 'OVERPAID' | 'OUTSIDE_BASE'

/** Artykuł bonu w weryfikacji przyjęć; bez ceny sprzedaży albo stawki VAT pola marży są puste. */
export type DeliveryReviewLine = Omit<
  LowMarginLine,
  | 'salePrice'
  | 'documentSalePrice'
  | 'marginPercent'
  | 'requiredMargin'
  | 'targetPurchasePrice'
  | 'excessValue'
  | 'deviation'
> & {
  salePrice: number | null
  documentSalePrice: number | null
  marginPercent: number | null
  requiredMargin: number | null
  targetPurchasePrice: number | null
  excessValue: number | null
  deviation: LowMarginDeviation | null
  /** Anomalie artykułu; puste = w normie. */
  anomalies: DeliveryAnomaly[]
  /** Przepłacenie wobec poprzednich dostaw, jak w raporcie przepłaconych. */
  overpaid: OverpaymentLine | null
  /** Zakup poza bazą, jak w raporcie zakupu poza bazą (z incydentem bazy nie jest anomalią). */
  outsideBase: PriceCheckLine | null
  /** Możliwa strata: największa z brakującej marży, nadpłaty i różnicy wobec bazy. */
  lossValue: number
}

export type LowMarginDelivery = {
  id: string
  number: string
  documentDate: string
  supplierCode: string | null
  supplierName: string | null
  supplierDocumentNumber: string | null
  correctionCount: number
  /** Zakup całego bonu po korektach. */
  linesPurchaseValue: number
  /** Możliwa strata na artykułach z anomalią. */
  excessValue: number
  review: PriceCheckReview | null
  history: PriceCheckReview[]
  /** Artykuły z anomalią, od największej możliwej straty; reszta bonu: `useLowMarginBon`. */
  lines: DeliveryReviewLine[]
  /** Faktury KSeF przyjęcia i jego korekt od dostawcy. */
  ksefInvoices: LinkedKsefInvoice[]
  /** Ile artykułów ma cały bon (pobiera się go dopiero po rozwinięciu przyjęcia). */
  lineCount: number
  /** Ile artykułów ma anomalię i ile każdego rodzaju (artykuł może mieć kilka). */
  anomalyCount: number
  lowMarginCount: number
  highMarginCount: number
  overpaidCount: number
  outsideBaseCount: number
}

/** Ocena artykułu przyjęcia na bonie: jak w raporcie marż (odchylenie puste = w normie). */
export type DeliveryLineHint = {
  line: Omit<LowMarginLine, 'deviation' | 'requiredMargin' | 'targetPurchasePrice' | 'excessValue'> & {
    deviation: LowMarginDeviation | null
    requiredMargin: number | null
    targetPurchasePrice: number | null
    excessValue: number | null
  }
  /** Aktywny w cadencier: marża ustalona z góry. */
  cadencier: boolean
  /** Dostawca pomijany w raporcie marż. */
  excludedSupplier: boolean
}

export type DeliveryLineHints = {
  lowGap: number
  highGap: number
  marginsConfigured: boolean
  lines: DeliveryLineHint[]
}

export type LowMarginReport = {
  from: string
  to: string
  periodDays: number
  /** Marża niższa o tyle punktów procentowych od wymaganej jest za niska. */
  lowGap: number
  /** Marża wyższa o tyle punktów procentowych od wymaganej jest za wysoka. */
  highGap: number
  marginsConfigured: boolean
  documentsCoveredUntil: string | null
  documentsReportGeneratedAt: string | null
  /** Dostawcy, których nie dotyczy marża wymagana. */
  excludedSuppliers: ReportSupplier[]
  /** Lista dostawców sklepu do wyboru. */
  suppliers: ReportSupplier[]
  deliveries: LowMarginDelivery[]
}

/** Artykuł w raporcie marż kartoteki albo aktualnych promocji (marże % od sprzedaży brutto). */
export type ArticleMarginItem = {
  itm8: string
  ean: string | null
  name: string | null
  brand: string | null
  nomenclatureCode: string | null
  regionCode: string | null
  /** Dostawca ostatniego przyjęcia PZ. */
  supplierCode: string | null
  supplierName: string | null
  vatRate: number
  /** Cena zakupu netto sztuki: z ostatniego przyjęcia PZ (z ostatniego roku) albo z kartoteki. */
  purchasePrice: number
  purchaseSource: 'DELIVERY' | 'CATALOG'
  lastPurchaseDate: string | null
  /** Aktualna cena zwykła brutto na kasie. */
  salePrice: number
  marginPercent: number
  requiredMargin: number | null
  targetPurchasePrice: number | null
  /** Cena sprzedaży brutto dająca marżę wymaganą przy tej cenie zakupu. */
  targetSalePrice: number | null
  promoPrice: number | null
  promoFrom: string | null
  promoTo: string | null
  promoSource: 'LIST' | 'TILL' | null
  promoMargin: number | null
  /** Sprzedana ilość w ostatnich 3 miesiącach (z filtrem sprzedaży: w jego okresie); pusta bez sprzedaży. */
  soldQuantity: number | null
  /** Aktywny w cadencier z CENA_CAD: marża ustalona przez centralę. */
  cadencier: boolean
  cadencierPrice: number | null
  /** Ostatnie przyjęcie PZ w okresie filtra przyjęcia; puste bez filtra. */
  periodDeliveryDate: string | null
  /** Sprzedana ilość od dnia `periodDeliveryDate` do dziś; pusta bez filtra przyjęcia. */
  soldSinceDelivery: number | null
  /** Obowiązująca weryfikacja (ceny bez zmian od sprawdzenia); pusta = do kontroli. */
  verification: ArticleMarginVerification | null
}

/** Artykuł sprawdzony pod kątem za niskiej marży: kto, kiedy, notatka i ceny z chwili sprawdzenia. */
export type ArticleMarginVerification = {
  id: string
  verifiedAt: string
  verifiedBy: string | null
  note: string | null
  salePrice: number
  purchasePrice: number
  marginPercent: number
}

export type ArticleMarginReport = {
  today: string
  /** Raport artykułów: marża niższa od wymaganej o co najmniej tyle punktów procentowych; pusty w raporcie promocji. */
  minGap: number | null
  marginsConfigured: boolean
  /** Promocje z gazetki pominięte w raporcie aktualnych promocji. */
  leafletSkipped: number
  excludedSuppliers: ReportSupplier[]
  /** Kody nomenklatur pomijanych w raporcie artykułów (2, 4 albo 6 cyfr). */
  excludedNomenclatures: string[]
  /** Ile artykułów z za niską marżą pominięto przez nomenklatury. */
  nomenclatureSkipped: number
  /** Własna lista dostawców pomijanych w raporcie artykułów (dostawca ostatniego przyjęcia). */
  skippedSuppliers: ReportSupplier[]
  supplierSkipped: number
  /** Dostawcy sklepu do wyboru. */
  suppliers: ReportSupplier[]
  items: ArticleMarginItem[]
}

/** Złamana reguła ceny na półce: inna niż w gazetce, poniżej cadencier, marża poniżej wymaganej. */
export type ShelfPriceRule = 'LEAFLET' | 'CADENCIER' | 'MARGIN'

/** Artykuł z ceną na półce poza regułą sklepu. */
export type ShelfPriceItem = {
  itm8: string
  ean: string | null
  name: string | null
  brand: string | null
  nomenclatureCode: string | null
  regionCode: string | null
  supplierCode: string | null
  supplierName: string | null
  vatRate: number | null
  rule: ShelfPriceRule
  /** Cena na kasie dziś: promocja, gdy trwa, inaczej cena zwykła. */
  shelfPrice: number
  regularPrice: number
  promoPrice: number | null
  promoFrom: string | null
  promoTo: string | null
  promoSource: 'LIST' | 'TILL' | null
  purchasePrice: number | null
  purchaseSource: 'DELIVERY' | 'CATALOG' | null
  lastPurchaseDate: string | null
  /** Marża na cenie z półki (% od sprzedaży brutto). */
  shelfMargin: number | null
  requiredMargin: number | null
  /** Cena, którą artykuł powinien mieć: z gazetki, cadencier albo dająca marżę wymaganą. */
  minimumPrice: number
  /** Cena po zaokrągleniu sklepu (reguła marży), inaczej jak `minimumPrice`. */
  suggestedPrice: number
  /** `minimumPrice − shelfPrice` brutto na sztuce; w gazetce ujemna, gdy na półce jest drożej. */
  difference: number
  cadencierSource: 'TOP' | 'CATALOG' | null
  cadencierNumber: string | null
  leafletNumber: string | null
  leafletFrom: string | null
  leafletTo: string | null
  soldQuantity: number | null
  /** Różnica × sprzedaż 3 miesięcy, tylko gdy na półce jest za tanio. */
  lostValue: number | null
}

export type ShelfPriceReport = {
  today: string
  minGap: number
  marginsConfigured: boolean
  cadencierNumber: string | null
  cadencierFrom: string | null
  /** Artykuły z gazetki z ceną zgodną z gazetką (nie ma ich w raporcie). */
  leafletMatching: number
  leafletWithoutPrice: number
  /** Pominięte w regule marży: poniżej wymaganej tylko przez zaokrąglenie sklepu (25,99 zamiast 26,99). */
  roundingAccepted: number
  excludedSuppliers: ReportSupplier[]
  excludedNomenclatures: string[]
  nomenclatureSkipped: number
  skippedSuppliers: ReportSupplier[]
  supplierSkipped: number
  suppliers: ReportSupplier[]
  items: ShelfPriceItem[]
}

/** Własna kategoria raportu zakupu bazowego poza bazą: nazwa i rejony nomenklatury. */
export type PriceCheckCategory = {
  id: string
  name: string
  regionCodes: string[]
}

/** Wgranie pliku incydentów zamówień do bazy; dzień incydentu z nazwy pliku. */
export type IncidentImport = {
  id: string
  fileName: string
  incidentDate: string
  importedBy: string | null
  importedAt: string
  totalRows: number
  addedCount: number
}

export type IncidentOverview = {
  lastIncidentDate: string | null
  imports: IncidentImport[]
}

export type PriceCheckSettings = {
  minMarginPercent: number | null
  updatedBy: string | null
  updatedAt: string | null
}

/** Wgranie listy „OBECNE W CADENCIER”. */
export type CadencierImport = {
  id: string
  fileName: string
  reportGeneratedAt: string | null
  importedBy: string | null
  importedAt: string
  totalRows: number
  addedCount: number
  removedCount: number
}

export type CadencierOverview = {
  itemCount: number
  imports: CadencierImport[]
}

/** Jedno wgranie we wspólnej historii importów; {@code kind} mówi, jakiego raportu dotyczy {@code item}. */
export type ImportHistoryEntry =
  | { kind: 'products'; importedAt: string; item: ProductImport }
  | { kind: 'documents'; importedAt: string; item: DocumentImport }
  | { kind: 'suppliers'; importedAt: string; item: SupplierImport }
  | { kind: 'sales'; importedAt: string; item: SalesImport }
  | { kind: 'nomenclatures'; importedAt: string; item: NomenclatureImport }
  | { kind: 'promotions'; importedAt: string; item: PromotionImport }
  | { kind: 'productCodes'; importedAt: string; item: ProductCodeImport }
  | { kind: 'cadencier'; importedAt: string; item: CadencierImport }
  | { kind: 'depositKinds'; importedAt: string; item: DepositKindImport }

/** Porcja historii importów (po 30, od najnowszego); kolejna od {@code importedAt} ostatniej pozycji. */
export type ImportHistoryPage = {
  items: ImportHistoryEntry[]
  hasMore: boolean
}

/** Wprowadzanie danych: rodzaj sprzedaży artykułu (JED z kartoteki). */
export type SaleUnit = 'kg' | 'L' | 'szt.'

/** Artykuł z kartoteki sklepu dla EAN-u ({@code ean} bez zer wiodących); {@code salePrice} brutto sztuki. */
/** Artykuł z kartoteki w oknie „Lista towarów” we wprowadzaniu danych. */
export type DataEntryCatalogListItem = {
  /** {@code null} dla artykułu ze szkicu CADBEZP ({@code draft}), którego nie ma jeszcze w kartotece. */
  itm8: string | null
  ean: string
  name: string | null
  brand: string | null
  supplier: string | null
  /** Podrodzina nomenklatury (6 cyfr) i jej nazwa. */
  subfamilyCode: string | null
  subfamilyName: string | null
  /** Cena zakupu netto sztuki (przy wagowych 1 kg) z kartoteki. */
  purchasePrice: number | null
  salePrice: number | null
  /** Stan i rotacja z ostatniego raportu kartoteki. */
  stock: number | null
  rotation: number | null
  /** Ostatnie przyjęcie PZ (dostawca z linii dokumentu, nie z kartoteki); tylko w liście towarów. */
  lastDelivery: { supplierCode: string | null; supplierName: string | null; date: string } | null
  draft: boolean
}

/** Artykuł z kartoteki, nie szkic: tylko taki da się przypiąć, bo przypięcie idzie po ITM8. */
export type DataEntryCatalogArticle = DataEntryCatalogListItem & { itm8: string }

/**
 * Artykuł wprowadzony do programu sklepu (wczytanie pliku nowych artykułów potwierdził pracownik albo makro), którego
 * nie ma jeszcze w kartotece: czeka na raport. Bez ITM8, rozpoznawany po EAN-ie.
 */
export type PendingArticle = {
  ean: string
  name: string | null
  brand: string | null
  unit: string | null
  netContent: number | null
  purchasePrice: number | null
  vatPercent: number | null
  salePrice: number | null
  subfamilyCode: string | null
  supplierName: string | null
  invoiceNumber: string | null
  createdAt: string
}

export type DataEntryCatalogListPage = {
  items: DataEntryCatalogListItem[]
  hasMore: boolean
}

export type DataEntryCatalogProduct = {
  /** EAN, którego szukano (bez zer wiodących). */
  ean: string
  /** {@code null} dla artykułu ze szkicu CADBEZP ({@code draft}), którego nie ma jeszcze w kartotece. */
  itm8: string | null
  /** Bieżący EAN artykułu w kartotece (inny niż {@code ean} np. dla kodu z etykiety wagi). */
  catalogEan: string | null
  name: string | null
  brand: string | null
  /** Cena zakupu netto sztuki (przy wagowych 1 kg) z kartoteki. */
  purchasePrice: number | null
  /** Stawka VAT w % do pustego wiersza; może być tylko najczęstszą stawką podrodziny. */
  vatPercent: number | null
  /** Stawka tego artykułu (kod z kartoteki albo jego ostatni dokument); tylko z nią porównujemy stawkę z faktury. */
  catalogVat: number | null
  salePrice: number | null
  /** Artykuł ma CENA_CAD z ostatniego raportu kartoteki. */
  cadencier: boolean
  /** CENA_CAD (brutto sztuki narzucona przez centralę); {@code null}, gdy jej nie ma. */
  cadencierPrice: number | null
  /** Trwająca promocja z pliku TRACEART: cena brutto na kasie ({@code salePrice} jest wtedy regularna) i ostatni dzień. */
  promoPrice: number | null
  promoTo: string | null
  unit: SaleUnit
  netContent: number
  subfamilyCode: string | null
  /** Stan magazynowy (może być ujemny) i rotacja z ostatniego raportu kartoteki. */
  stock: number | null
  rotation: number | null
  /** Szukany kod to nie EAN, tylko ITM8 artykułu (albo ITM8 z multikodów). */
  byItm8: boolean
  /**
   * Artykuł utworzony plikiem CADBEZP, którego nie ma jeszcze w kartotece (czeka na kolejny raport): dane z pliku,
   * jest już w programie sklepu, więc nie jest nowym artykułem.
   */
  draft: boolean
  /** Artykuł był w najnowszym raporcie kartoteki; bez niego to zwykle ITM8 usunięty albo połączony z innym. */
  inLastReport: boolean
}

/** Artykuł w ustawianiu promocji. */
/** Ceny do okna przeceny na karcie artykułu (jak w ustawianiu promocji). */
export type MarkdownPrices = {
  /** Cena sprzedaży brutto bez trwającej promocji. */
  regularPrice: number | null
  /** Cena netto sztuki z ostatniego przyjęcia PZ; pusta bez przyjęcia. */
  lastPurchasePrice: number | null
  lastPurchaseDate: string | null
}

export type PromotionSetupArticle = {
  /** Kod, którego szukano (bez zer wiodących). */
  code: string
  /** {@code null} dla artykułu ze szkicu CADBEZP ({@code draft}): bez statystyk. */
  itm8: string | null
  /** Bieżący EAN z kartoteki, idzie do pliku .PRO. */
  ean: string | null
  name: string | null
  brand: string | null
  vatPercent: number | null
  /** Cena sprzedaży brutto bez trwającej promocji. */
  regularPrice: number | null
  /** Cena netto sztuki z ostatniego przyjęcia PZ ({@code lastPurchaseDate}), bez przyjęcia z kartoteki (data pusta). */
  lastPurchasePrice: number | null
  lastPurchaseDate: string | null
  draft: boolean
}

/** Faktura do wyboru w ustawianiu promocji; `matchedItems`: pozycje, przez które pasuje do wyszukiwania. */
export type PromotionInvoice = {
  id: string
  invoiceNumber: string
  issueDate: string
  supplier: string
  /** Refaktura bazy: dostawca towaru. */
  baseSupplier: string | null
  netAmount: number
  grossAmount: number
  matchedItems: string[]
}

/** Najnowsze pasujące faktury; `more`: pasuje więcej, niż widać, `connected`: sklep ma połączenie z KSeF. */
export type PromotionInvoices = {
  invoices: PromotionInvoice[]
  more: boolean
  connected: boolean
  listedSuppliersOnly: boolean
}

/** Artykuł z faktury; `code` (do dopisania do promocji) `null`, gdy pozycji nie ma w kartotece. */
export type PromotionInvoiceArticle = {
  code: string | null
  itm8: string | null
  ean: string | null
  name: string | null
  brand: string | null
  invoiceName: string | null
  unit: string | null
  quantity: number
  /** Cena netto sztuki z faktury; przy nieznanym `packSize` cena jednostki `unit`. */
  price: number | null
  /** Sztuk w jednostce z faktury (karton przeliczony po cenie z przyjęć); `null` = nie wiadomo. */
  packSize: number | null
  /** Średnia cena netto z innych przyjęć z 12 miesięcy (`deliveries`), bez nich `null`. */
  averagePrice: number | null
  deliveries: number
}

/** Pozycja faktury z KSeF; bez {@code product} to nowy artykuł, a miara jest z nazwy z faktury. */
export type DataEntryLine = {
  number: string | null
  ean: string | null
  /** Skąd EAN: GTIN, INDEX, EXTRA:<klucz>, NAME (przy automatycznym wyborze różne dla pozycji). */
  eanSource: string | null
  /** Bez EAN-u: inny kod z faktury (Indeks, dodatkowy opis) albo nazwa, i opis pola, z którego pochodzi. */
  fallbackCode: string | null
  fallbackSource: string | null
  quantity: number | null
  unitNet: number | null
  invoiceName: string | null
  invoiceUnit: string | null
  vatPercent: number | null
  product: DataEntryCatalogProduct | null
  unit: SaleUnit
  netContent: number
  /** Pozycja wczytana z przypięcia kodu dostawcy do artykułu ({@code eanSource} = LINK). */
  linkId: string | null
  linkedCode: string | null
  /** Indeks dostawcy i kod CN z pozycji faktury (do pliku CADBEZP). */
  supplierCode: string | null
  cn: string | null
  /** Przy korekcie stan z wiersza „przed korektą” tej pozycji; `null`: pozycja bez takiego wiersza. */
  beforeQuantity: number | null
  beforeUnitNet: number | null
}

/** Co koryguje faktura korygująca. `hasBeforeRows`: pozycje podają stan po korekcie, bez tego różnice do bonu. */
export type DataEntryCorrection = {
  reason: string | null
  hasBeforeRows: boolean
  corrected: { number: string | null; issueDate: string | null; ksefNumber: string | null }[]
}

/**
 * Przyjęcie PZ do faktury korygującej; `matched`: przyjęcie faktury, którą korekta koryguje (także po numerze WZ
 * z XML faktury), `commonArticles`: ile artykułów korekty jest w przyjęciu (przy kilku dopasowanych, inaczej 0).
 */
export type CorrectionDelivery = {
  id: string
  number: string
  documentDate: string
  supplierCode: string | null
  supplierName: string | null
  supplierDocumentNumber: string | null
  purchaseValue: number
  matched: boolean
  commonArticles: number
  /** Bez bonu faktury korygowanej: przyjęcie dostawcy z okolic jej daty z artykułami korekty. */
  suggested: boolean
  /** Przy ilu artykułach z wierszem „przed korektą” (`quantityArticles`) ilość na bonie jest taka jak na fakturze. */
  quantityMatches: number
  quantityArticles: number
}

/** Linia przyjęcia po wcześniejszych korektach, z artykułem z kartoteki (`null`: nie ma go w kartotece). */
export type CorrectionDeliveryLine = {
  itm8: string
  ean: string | null
  name: string | null
  brand: string | null
  quantity: number | null
  purchasePrice: number | null
  articleItm8: string | null
  articleEan: string | null
}

/**
 * Przyjęcie PZ otwierane z raportu we wprowadzaniu danych: faktury KSeF przyjęcia i jego korekt (te, które konto może
 * otworzyć) i linie bonu po korektach.
 */
export type DataEntryDelivery = {
  id: string
  number: string
  documentDate: string
  supplierCode: string | null
  supplierName: string | null
  supplierDocumentNumber: string | null
  invoices: LinkedKsefInvoice[]
  lines: CorrectionDeliveryLine[]
}

export type DataEntryInvoice = {
  invoiceId: string
  invoiceNumber: string
  sellerName: string | null
  sellerNip: string
  issueDate: string
  /** Użyte źródło EAN-u (AUTO albo jedno z {@code sources}). */
  source: string
  sources: DataEntryCodeSource[]
  lines: DataEntryLine[]
  /** Sumy netto i VAT z dokumentu (podsumowanie stawek albo pozycje); {@code null}, gdy faktura ich nie podaje. */
  netTotal: number | null
  vatTotal: number | null
  /** Tylko faktura korygująca z KSeF. */
  correction: DataEntryCorrection | null
}

/**
 * Dokument do tabeli: faktura z KSeF albo plik XML faktury (z dysku albo z historii). Plik bez faktury z KSeF nie ma
 * `invoiceId`, a numer, NIP i data są z pliku (mogą być puste).
 */
export type DataEntryDocument = Omit<DataEntryInvoice, 'invoiceId' | 'invoiceNumber' | 'sellerNip' | 'issueDate'> & {
  invoiceId: string | null
  invoiceNumber: string | null
  sellerNip: string | null
  issueDate: string | null
}

/** Plik XML faktury z historii „Zapisz XML” (100 ostatnich w sklepie). */
export type DataEntryXmlExport = {
  id: string
  fileName: string
  documentNumber: string | null
  documentDate: string
  supplierName: string | null
  supplierNip: string | null
  lineCount: number
  netValue: number
  createdAt: string
  createdBy: string | null
}

/** Faktura w kolejce do zamknięcia w programie sklepu; `generatedAt`: poszła już do skryptu. */
export type InvoiceClosing = {
  id: string
  supplierCode: string
  documentNumber: string
  supplierName: string | null
  documentDate: string
  netValue: number
  createdAt: string
  generatedAt: string | null
  /** Zapisano do niej nowe artykuły, a nikt nie potwierdził, że je wprowadził: zamknięcie o nie pyta. */
  newArticlesPending: boolean
}

/** Cena zwykła artykułu w promocji w kolejce do makra taryf; `generatedAt`: poszła już do makra. */
export type PromoPriceItem = {
  id: string
  ean: string
  itm8: string
  name: string
  salePrice: number
  vatCode: string
  promoPrice: number | null
  promoTo: string | null
  document: string | null
  createdAt: string
  generatedAt: string | null
}

/**
 * Plik XML faktury odczytany do wczytania; `otherStore`: odbiorca w pliku to inny sklep niż wybrany. Zapis tymczasowy
 * ma też `draft`: całą tabelę z przeglądarki (JSON) z chwili zapisu.
 */
export type DataEntryXmlDocument = {
  fileName: string | null
  recipientCode: string | null
  otherStore: boolean
  document: DataEntryDocument
  draft: string | null
}

/** Co sklep zrobił z fakturą w oknie wczytywania: wczytana do tabeli, pobrana / wydrukowana, nie moja. */
export type InvoiceMarkKind = 'LOADED' | 'DOWNLOADED' | 'NOT_MINE'

/**
 * Faktura w oknie wczytywania: status w sklepie ({@code null} = do wczytania, LOADED wczytana, NOT_MINE nie moja),
 * kiedy sklep ją pobrał albo wydrukował (tylko informacja, pobrana dalej czeka na wczytanie). Inne sklepy firmy
 * liczą się tylko dokumentem (`invoice.deliveries`), nie samym wczytaniem.
 */
export type DataEntryInvoiceItem = {
  invoice: KsefInvoice
  status: 'LOADED' | 'NOT_MINE' | null
  statusAt: string | null
  downloadedAt: string | null
  /** Reguła dostawcy w tym oknie: pomijany albo odkładany do wczytanych. */
  supplierRule: SupplierRuleMode | null
}

export type DataEntryInvoicePage = {
  invoices: DataEntryInvoiceItem[]
  page: number
  hasMore: boolean
  matchingCount: number
  /** Konto widzi tylko faktury dostawców z listy dostawców sklepu. */
  listedSuppliersOnly: boolean
  /** Wpisany NIP dostawcy spoza listy: najwyżej 3 jego faktury z ostatniego miesiąca. */
  nipLookup: boolean
}

/** Reguła dostawcy w oknie wczytywania: HIDDEN pomijany (faktur nie ma w oknie), DONE odkładany do „Wczytane”. */
export type SupplierRuleMode = 'HIDDEN' | 'DONE'

/** Dostawca z regułą okna wczytywania faktur (niezależnie od pomijanych w Fakturach KSeF). */
export type DataEntrySkippedSupplier = {
  id: string
  sellerNip: string
  sellerName: string | null
  mode: SupplierRuleMode
  createdAt: string
}

/** Przypisanie kodu dostawcy z bazy SCA PR do dostawcy (wspólne dla firmy). */
export type BaseSupplierCodeAssignment = {
  id: string
  name: string
  supplierNip: string | null
  supplierId: string | null
  createdBy: string | null
  createdAt: string
}

/** Kod dostawcy z refaktur bazy (`DDDKodDostawcy`) z liczbą faktur i przypisaniem. */
export type BaseSupplierCode = {
  code: string
  invoices: number
  lastIssueDate: string | null
  assignment: BaseSupplierCodeAssignment | null
}

/** Wynik działania zbiorczego na fakturach: znaczniki do „Cofnij”. */
export type InvoiceBulkResult = {
  count: number
  createdMarkIds: string[]
  deletedMarkIds: string[]
}

/** Źródło EAN-u na fakturze: w ilu pozycjach jest kod ({@code filled}) i ile z nich jest w kartotece. */
export type DataEntryCodeSource = { key: string; label: string; filled: number; matched: number }

/** Kod 2, 4 albo 6 cyfr: rejon, rodzina, podrodzina. */
/** Pozycja nomenklatury do wprowadzania danych; {@code requiredMargin} = marża wymagana, która na niej obowiązuje. */
export type NomenclatureItem = { code: string; name: string; requiredMargin: number | null }

/** Mediana ceny zakupu netto jednostki (kg, L, szt.) w podrodzinie kartoteki i liczba artykułów, z których jest. */
export type PriceBenchmark = { subfamilyCode: string; unit: SaleUnit; median: number; articles: number }

export type SuggestionStatus = 'CERTAIN' | 'AGREED' | 'TO_CHECK'
export type SuggestionSource = 'MODEL' | 'NAMES' | 'PRODUCER'

export type SuggestionProposal = { code: string; sources: SuggestionSource[] }

/** Propozycja AI; przy TO_CHECK {@code subfamilyCode} jest puste, wybiera się z {@code proposals}. */
export type Suggestion = {
  key: string
  id: string
  name: string | null
  brand: string | null
  unit: SaleUnit
  netContent: number
  unitMismatch: boolean
  subfamilyCode: string | null
  status: SuggestionStatus
  confidence: number | null
  proposals: SuggestionProposal[]
  /** Artykuł z kaucją: kaucji nie ma w nazwie, trzeba ją ustawić przy zakładaniu w Mercalys. */
  deposit: boolean
}

/** Tokeny i model zapytań do AI w jednym żądaniu (AiUsageSummary.java); kilka modeli rozdziela przecinek. */
export type AiUsageSummary = {
  model: string
  requests: number
  promptTokens: number
  outputTokens: number
  thoughtTokens: number
  totalTokens: number
}

/** Do czego posłużyło zapytanie do AI (AiFeature.java). */
export type AiFeature =
  | 'DATA_ENTRY_SUGGESTIONS'
  | 'DATA_ENTRY_BRANDS'
  | 'DATA_ENTRY_NAMES'
  | 'MEAT_SCAN'
  | 'BAKERY_SCAN'
  | 'PLU_LABEL_SCAN'
  | 'DELIVERY_DOCUMENT_SCAN'
  | 'DELIVERY_ENTRY'
  | 'DELIVERY_INVOICE_PICK'
  | 'LEAFLET_NAME_CHECK'
  | 'ASSISTANT'
  | 'WEB_SEARCH'
  | 'PRODUCE_CALENDAR'
  | 'ORDER_FORM_SCAN'
  | 'DOCUMENT_SCAN'
  | 'PRODUCE_LEAFLET'
  | 'PRICE_OPPORTUNITIES'
  | 'DEPARTMENT_GROWTH'
  | 'STOCKTAKE_ANOMALIES'
  | 'OFFER_NOMENCLATURE'

export type AiUsageFigures = {
  requests: number
  promptTokens: number
  outputTokens: number
  thoughtTokens: number
  cachedTokens: number
  totalTokens: number
  /** Szacunek z cennika w dolarach, null = modelu nie ma w cenniku. */
  costUsd: number | null
}

/** Zużycie tokenów AI sklepu w okresie według modelu i funkcji (AiUsageReport.java). */
export type AiUsageReport = {
  from: string
  to: string
  rows: (AiUsageFigures & { model: string; feature: AiFeature })[]
  total: AiUsageFigures
}

export type SuggestionResponse = {
  modelUsed: boolean
  message: string | null
  items: Suggestion[]
  usage: AiUsageSummary | null
}

/** Protokół z wprowadzania danych jako plik PROTO1-PROTO6 (nazwa stałej z backendu). */
export type ProtocolKind = 'LIQUIDATION' | 'STORE_NEEDS' | 'DONATION' | 'ADVERTISING' | 'REPRESENTATION' | 'TRANSFER'

/** Po czym raport protokołów grupuje artykuły (ProtocolReportGrouping.java). */
export type ProtocolReportGrouping = 'ARTICLE' | 'BRAND' | 'SUPPLIER' | 'NOMENCLATURE'

/** Protokoły do raportu (bez wyłączonych w Ustawieniach sklepu); {@code documentType} pusty = system sklepu jeszcze go nie miał. */
export type ProtocolReportsOverview = {
  protocols: { kind: ProtocolKind; number: number; label: string; documentType: string | null }[]
  documentsCoveredUntil: string | null
  documentsReportGeneratedAt: string | null
}

/** Wartość zakupu netto bez minusa wydania i wartość w cenach sprzedaży brutto. */
export type ProtocolFigures = { quantity: number; purchaseValue: number; saleValueGross: number }

export type ProtocolReportArticle = {
  itm8: string
  name: string | null
  ean: string | null
  brand: string | null
  current: ProtocolFigures
  previous: ProtocolFigures | null
}

export type ProtocolReportGroup = {
  key: string
  code: string | null
  name: string | null
  current: ProtocolFigures
  previous: ProtocolFigures | null
  articles: ProtocolReportArticle[]
}

/** Bez porównania {@code previousFrom}, {@code previousTo}, {@code previousTotal} i {@code previous} są puste. */
export type ProtocolReport = {
  protocol: ProtocolKind
  grouping: ProtocolReportGrouping
  level: 'REGION' | 'FAMILY' | 'SUBFAMILY' | null
  from: string
  to: string
  previousFrom: string | null
  previousTo: string | null
  documentsCoveredUntil: string | null
  total: ProtocolFigures
  previousTotal: ProtocolFigures | null
  groups: ProtocolReportGroup[]
  /** Marki do filtra (z linii po filtrze nomenklatury) z liczbą artykułów. */
  brands: { name: string; articleCount: number }[]
}

/** Folder plików PROTO sklepu (ustawiony albo domyślny) i protokoły ukryte w oknie generowania. */
export type ProtoSettings = {
  folderPath: string
  defaultFolder: boolean
  hiddenProtocols: ProtocolKind[]
  /** Folder pliku nowych i zmienionych artykułów (CADBEZP); {@code null} = bez podpowiedzi. */
  productFileFolderPath: string | null
  updatedBy: string | null
  updatedAt: string | null
}

/** Stan próby kopii zapasowej (BackupStatus z backendu). */
export type BackupStatus = 'RUNNING' | 'SUCCEEDED' | 'FAILED'

/** Próba kopii w historii. `startedBy` puste = automatyczna. */
export type BackupRun = {
  id: string
  manual: boolean
  status: BackupStatus
  startedAt: string
  startedBy: string | null
  finishedAt: string | null
  fileName: string | null
  sizeBytes: number | null
  googleEmail: string | null
  error: string | null
  trashedAt: string | null
}

/** Ustawienia kopii zapasowej na Dysk Google z historią (tylko właściciel). */
export type BackupSettings = {
  googleConfigured: boolean
  connected: boolean
  googleEmail: string | null
  googleConnectedAt: string | null
  googleConnectedBy: string | null
  enabled: boolean
  runHour: number
  keepCount: number
  passwordSet: boolean
  passwordSetAt: string | null
  passwordSetBy: string | null
  running: boolean
  nextRunAt: string | null
  runs: BackupRun[]
}

/** `password` puste = hasło bez zmian. */
export type BackupSettingsRequest = {
  enabled: boolean
  runHour: number
  keepCount: number
  password: string | null
}

/** Mięso z kartoteki sklepu do wyboru przy pozycji WZ (rejony 24 i 46). */
export type MeatArticle = {
  id: string
  itm8: string
  ean: string
  name: string | null
  brand: string | null
  subfamilyCode: string | null
  salePrice: number | null
}

export type MeatSupplier = { id: string; code: string | null; name: string; nip: string | null }

/** Skąd przypisanie pozycji: zapamiętane u dostawcy, propozycja AI albo brak. */
export type MeatLineMatch = 'LINK' | 'MODEL' | 'NONE'

export type MeatScanLine = {
  documentName: string
  documentCode: string | null
  unitPrice: number
  handwrittenCorrection: boolean
  note: string | null
  article: MeatArticle | null
  match: MeatLineMatch
  /** Zapamiętane jako pozycja bez artykułu (sam zakup). */
  noArticle: boolean
}

/** Ustawienia zakupu mięsa sklepu: rozmowa czatu na informacje o przesłanych WZ. */
export type MeatPurchaseSettings = {
  notifyConversationId: string | null
  notifyConversationName: string | null
  /** Czat tego sklepu i grupy, w których jestem. */
  conversations: { id: string; name: string; hint: string }[]
}

/** Odczyt skanu WZ do sprawdzenia przed zapisem. */
export type MeatScanResult = {
  /** Pusty przy szkicu z faktury KSeF (bez skanu WZ). */
  scanId: string | null
  contentType: string | null
  /** Typy plików kolejnych stron dokumentu; bez skanu puste. */
  pageTypes: string[]
  supplier: MeatSupplier | null
  /** MARK: zapamiętany numer weterynaryjny / BDO / NIP, NIP: NIP z dokumentu, MODEL: wybór AI. */
  supplierMatch: 'MARK' | 'NIP' | 'MODEL' | null
  readSupplierName: string | null
  readNip: string | null
  readBdo: string | null
  readVetNumber: string | null
  documentNumber: string | null
  deliveryDate: string
  duplicateId: string | null
  lines: MeatScanLine[]
  usage: AiUsageSummary | null
  /** Faktura KSeF, z której powstał szkic. */
  ksefInvoiceId: string | null
}

export type MeatDeliveryLine = {
  id: string
  documentName: string
  documentCode: string | null
  unitPrice: number
  article: MeatArticle | null
  handwrittenCorrection: boolean
  note: string | null
}

export type MeatDelivery = {
  id: string
  deliveryDate: string
  supplier: MeatSupplier
  documentNumber: string
  /** Numer partii surowca: data/numer dostawcy, przy kolejnej dostawie tego dnia data/numer dostawcy/numer dostawy. */
  batchNumber: string | null
  ksefInvoiceId: string | null
  scanId: string | null
  scanContentType: string | null
  scanPageTypes: string[]
  lines: MeatDeliveryLine[]
  createdBy: string | null
  createdAt: string
  updatedBy: string | null
  updatedAt: string
  deletedAt: string | null
}

export type MeatDeliverySummary = {
  id: string
  deliveryDate: string
  supplier: MeatSupplier
  documentNumber: string
  batchNumber: string | null
  fromKsef: boolean
  lineCount: number
  hasScan: boolean
  createdBy: string | null
  createdAt: string
}

export type MeatReportMode = 'SPLIT' | 'AVERAGE'

export type MeatReportCell = {
  storeId: string
  /** Średnia cena zakupu netto za kg; null = sklep nie kupił. */
  purchasePrice: number | null
  purchaseCount: number
  /** Cena sprzedaży brutto za kg z dnia dostawy, a przy saleFallback ostatnia znana (z dnia saleDate). */
  salePrice: number | null
  saleDate: string | null
  saleFallback: boolean
  /** Artykuł sklepu w wierszu (inny niż wiersza, gdy dołączony połączeniem); null = brak. */
  itm8: string | null
  name: string | null
  /** Połączenie między sklepami, które dołączyło artykuł do wiersza. */
  linkId: string | null
}

export type MeatReportRow = {
  key: string
  /** null = pozycja bez artykułu (sam zakup). */
  itm8: string | null
  name: string | null
  brand: string | null
  date: string | null
  vatPercent: number
  cells: MeatReportCell[]
}

export type MeatReport = {
  from: string
  to: string
  mode: MeatReportMode
  stores: { id: string; number: string; name: string }[]
  rows: MeatReportRow[]
}

/** Wczytany plik TRACEART (zmiany cen na kasie). {@code fileTime}: czas z nazwy pliku, lokalny. */
export type PriceFileImport = {
  id: string
  fileName: string
  fileTime: string
  importedBy: string | null
  importedAt: string
  totalLines: number
  articleCount: number
  /** Artykuły ze zmienioną ceną albo promocją. */
  updatedCount: number
  /** Artykuły z nowszą ceną (z raportu albo późniejszego pliku), których plik nie ruszył. */
  olderCount: number
  /** ITM8 spoza kartoteki sklepu. */
  unknownCount: number
}

/** Plik CTRLPRIX z wprowadzania danych (zmienione ceny sprzedaży) w historii. */
export type PriceControlFileItem = {
  id: string
  fileName: string
  supplierCode: string | null
  supplierName: string | null
  invoiceNumber: string | null
  lineCount: number
  createdAt: string
  createdBy: string | null
  /** Puste = program sklepu jeszcze nie wczytał pliku. */
  loadedAt: string | null
  loadedManually: boolean
  /** N z końcówki .TraiteN: ile razy program sklepu przetworzył plik (puste przy ręcznym oznaczeniu). */
  processedCount: number | null
  loadedBy: string | null
  /** Zmianę wprowadzi sam komputer sklepu (agent), gdy będzie wolny. */
  macroWaiting: boolean
}

/** Zmiany cen sklepu: wszystkie niewgrane (od najstarszego) i ostatnie wgrane. */
export type PriceControlFiles = {
  pending: PriceControlFileItem[]
  loaded: PriceControlFileItem[]
}

export type PriceFileOverview = {
  /** Ostatnie pliki, od najnowszego. */
  latest: PriceFileImport[]
  activePromotions: number
}

export type PriceFileUploadResult = {
  imported: PriceFileImport[]
  skipped: string[]
}

/** Schemat parametrów procesu na karcie produkcji; null = na karcie "-". */
export type ProductionSchema = {
  id: string
  name: string
  bakingTemperature: number | null
  internalTemperature: number | null
  coolingTime: number | null
  coolingTemperature: number | null
  shelfLifeDays: number | null
  articleCount: number
}

export type ProductionArticle = {
  id: string
  code: string | null
  name: string
  nomenclature: string | null
  schemaId: string
}

export type ProductionBase = {
  schemas: ProductionSchema[]
  articles: ProductionArticle[]
  stamp: string
  customStamp: boolean
}

export type ProductionImportResult = { added: number; updated: number; unchanged: number; schemasCreated: number }

export type ProductionCardSummary = {
  id: string
  storeId: string
  storeNumber: string
  storeName: string
  productionDate: string
  lineCount: number
  totalQuantity: number
  createdBy: string | null
  createdAt: string
}

export type ProductionCardLine = {
  id: string
  articleId: string
  code: string | null
  name: string
  quantity: number
  startHour: number
  endHour: number
  bakingTemperature: number | null
  internalTemperature: number | null
  coolingTime: number | null
  coolingTemperature: number | null
  shelfLifeDays: number | null
  expiryDate: string | null
}

export type ProductionCard = {
  id: string
  storeId: string
  storeNumber: string
  storeName: string
  productionDate: string
  lines: ProductionCardLine[]
  createdBy: string | null
  createdAt: string
  updatedBy: string | null
  updatedAt: string
  deletedAt: string | null
  /** Karta bieżącego sklepu; karty sklepów zaprzyjaźnionych są tylko do podglądu i wydruku. */
  editable: boolean
}

/** Przecena na liście cenówek; {@code labelsGeneratedAt}: artykuł był już w pliku ETIQUETTE. */
/** Rodzaj wpisu na liście cenówek: przecena z okresem albo zmiana ceny z pliku CTRLPRIX (bez końca, biała cenówka). */
export type PriceLabelKind = 'MARKDOWN' | 'PRICE_CHANGE'

export type PriceMarkdown = {
  id: string
  kind: PriceLabelKind
  itm8: string
  ean: string
  name: string | null
  regularPrice: number | null
  newPrice: number
  validFrom: string
  /** Pusty przy zmianie ceny. */
  validTo: string | null
  createdAt: string
  labelsGeneratedAt: string | null
}

/** Artykuł na liście Magazynu i produktów; {@code promoPrice}: cena trwającej promocji z kasy. */
export type ProductListItem = {
  itm8: string
  ean: string
  name: string | null
  brand: string | null
  subfamilyCode: string | null
  stock: number | null
  rotation: number | null
  salePrice: number | null
  promoPrice: number | null
  /** Cena zakupu netto; pusta bez dostępu do karty artykułu. */
  purchasePrice: number | null
  active: boolean | null
  /** Był w najnowszym raporcie kartoteki; bez tego ITM8 zniknął z systemu sklepu (np. połączony z innym). */
  inLastReport: boolean
}

export type ProductListPage = {
  items: ProductListItem[]
  total: number
  hasMore: boolean
}

/** Promocja z listy promocji; {@code cancelled}: zabrakło jej w nowszym raporcie. */
export type ProductPromotion = {
  startDate: string
  endDate: string
  regularSalePrice: number | null
  promoPrice: number | null
  catalogPurchasePrice: number | null
  marginPercent: number | null
  cancelled: boolean
}

/**
 * Zmiana ceny sprzedaży: TILL plik z kasy, REPORT import kartoteki, DATA_ENTRY plik zmiany cen z wprowadzania danych
 * (bez ceny poprzedniej, z dostawcą i fakturą w {@code description}).
 */
export type ProductPriceChange = {
  /** Tylko zmiany z kasy; import kartoteki i pliki zmiany cen dotyczą całego artykułu. */
  ean: string | null
  changedAt: string | null
  source: 'TILL' | 'REPORT' | 'DATA_ENTRY'
  previousSalePrice: number | null
  salePrice: number | null
  previousPromoPrice: number | null
  promoPrice: number | null
  promoFrom: string | null
  promoTo: string | null
  description: string | null
  user: string | null
}

export type ProductPriceHistory = {
  mainEan: string | null
  promotions: ProductPromotion[]
  changes: ProductPriceChange[]
}

/** Ocena promocji w raporcie skuteczności promocji (PromotionVerdict). */
export type PromotionVerdict = 'PROFITABLE' | 'NO_REACTION' | 'TOO_DEEP' | 'BELOW_COST' | 'NO_BASELINE'

/**
 * Promocja w raporcie skuteczności: z listy promocji ({@code listed}) albo rozpoznana ze spadku ceny w sprzedaży.
 * Baza to sprzedaż dzienna z dni bez promocji w 28 dniach przed nią; {@code breakEvenUplift} to próg opłacalności.
 */
export type PromotionReportItem = {
  itm8: string
  ean: string | null
  name: string | null
  brand: string | null
  regionCode: string | null
  regionName: string | null
  listed: boolean
  startDate: string
  endDate: string
  days: number
  regularPrice: number | null
  promoPrice: number | null
  discountPercent: number | null
  listMarginPercent: number | null
  quantity: number
  saleValueGross: number
  marginValue: number
  marginPercent: number | null
  baseDays: number
  baseQuantityPerDay: number | null
  baseMarginPerDay: number | null
  baseMarginPercent: number | null
  quantityPerDay: number
  uplift: number | null
  breakEvenUplift: number | null
  extraMargin: number | null
  afterDays: number
  afterRatio: number | null
  lossValue: number
  usualLossValue: number | null
  verdict: PromotionVerdict
}

export type PromotionReport = {
  from: string
  to: string
  lastSaleDate: string | null
  listSince: string | null
  /** Pierwszy dzień promocji z wgranych gazetek; artykuły w gazetce wypadają z raportu. */
  leafletsSince: string | null
  noReactionUplift: number
  baseDays: number
  afterDays: number
  promotions: PromotionReportItem[]
}

/** Wgrany dokument dostawy z bazy (bon z pliku .xls) na liście do otwarcia. */
export type BaseDeliverySummary = {
  id: string
  number: string
  deliveryDate: string
  fileName: string
  lineCount: number
  uploadedAt: string
  uploadedBy: string | null
  /** Pobrany w tle z portalu (bez osoby). */
  autoFetched: boolean
  /** Pierwsze wczytanie do tabeli; pobrany w tle bez niego czeka na pracownika. */
  openedAt: string | null
  completedAt: string | null
  /** Kto oznaczył jako zakończony; null przy `completedAt` = makro zamknęło zamówienia w Mercalys. */
  completedBy: string | null
}

/** Bon dostawy z bazy na liście z portalu Grupy Muszkieterów; `loaded` = sklep ma go już wgranego. */
export type BasePortalDocument = {
  number: string
  date: string | null
  loaded: boolean
}

/**
 * „Tymczasowy bon dostawy” z Mercalys: dostawa z bazy wprowadzona do programu sklepu (osobno 538 i 88110), do
 * „Znajdź różnice” z tabelą dostawy z bazy. Nie jest zapisywany.
 */
export type TemporaryNote = {
  fileName: string
  /** Kod dostawcy z „Dostawca 539”. */
  supplierCode: string | null
  supplierName: string | null
  number: string | null
  createdAt: string | null
  lines: TemporaryNoteLine[]
}

export type TemporaryNoteLine = {
  /** Kod ITM8 z kartoteki sklepu (13 cyfr). */
  itm8: string
  ean: string | null
  /** Referencja dostawcy: ITM8 z pliku bazy. */
  reference: string | null
  name: string
  vatPercent: number | null
  quantity: number
  purchasePrice: number | null
  salePrice: number | null
  netValue: number | null
  /** Wszystkie EAN-y artykułu z kartoteki sklepu (bieżący, multikody, dawne pary). */
  catalogEans: string[]
}

/** Dostawca pliku bonu z bazy: zamówienie w Mercalys i tymczasowy bon dostawy przysłany po makrze. */
export type BaseReceivingSupplier = {
  code: string
  name: string
  /** `null`: plik dostawcy jeszcze nie wszedł (albo bon go nie ma). */
  order: {
    orderNumber: string
    createdAt: string
    /** Kto wpisał numer ręcznie; `null` = odczytało makro. */
    enteredBy: string | null
    closedAt: string | null
  } | null
  note: { fileName: string; uploadedAt: string; content: TemporaryNote | null; error: string | null } | null
}

export type BaseReceiving = { bonNumber: string; suppliers: BaseReceivingSupplier[] }

/** Różnica z serwera (to samo porównanie co „Znajdź różnice”, liczone na pozycjach dokumentu). */
export type BaseRunDifference = {
  kind: 'missing' | 'extra' | 'quantity' | 'price'
  itm8: string | null
  ean: string | null
  name: string
  carriers: string[]
  sheetQuantity: number
  programQuantity: number | null
  sheetPrice: number | null
  programPrice: number | null
}

/**
 * „Wprowadź całą dostawę”: etap (zbieranie ITM8, uzupełnianie ITM8, integracja bonów, zakończenie), stan i co zrobił
 * start z mięsem (ceny z BL) i warzywami (pozycje w Kontroli cen zakupów świeżych).
 */
export type BaseDeliveryRun = {
  id: string
  stage: 'ARTICLES' | 'CARDS' | 'COLLECT' | 'NOTE_FILE' | 'APPLY' | 'RECEIVE' | 'CLOSE' | 'DONE'
  status: 'RUNNING' | 'STOPPED' | 'FAILED' | 'DONE'
  jobId: string | null
  message: string | null
  differences: BaseRunDifference[]
  meatPrices: number
  meatPromo: number
  vegetables: number
  startedBy: string | null
  startedAt: string
  updatedAt: string
  finishedAt: string | null
}

/** Rodzaj opakowania z kaucją w pliku z bazy: NIE, PLA (PET), PUS (puszka), SZK (szkło). */
export type BaseDeposit = 'NIE' | 'PLA' | 'PUS' | 'SZK'

/**
 * Linia dostawy z bazy z artykułem z kartoteki (szukanym po ITM8 z pliku, a bez trafienia po EAN-ie; `null` = nowy).
 * `quantity` = przygotowane kartony × `pack`; `shortDated`: termin przed `requiredBestBefore` (dzień dostawy + dni dla
 * sklepu). `catalogDeposit`: kod kaucji z kartoteki (60 szkło, 70 puszka, 80 PET, 1 butelka zwrotna, 0 bez).
 */
export type BaseDeliveryLine = {
  id: string
  lineNo: number
  carrier: string
  orderNumber: string | null
  itm8: string
  ean: string | null
  name: string
  brand: string | null
  pack: number
  deposit: string | null
  bestBefore: string | null
  daysForStore: number | null
  requiredBestBefore: string | null
  shortDated: boolean
  supplierCode: string
  meaCode: string | null
  coliOrdered: number
  coliPrepared: number
  quantity: number
  purchasePrice: number
  retailPrice: number | null
  vatRate: number
  /** Wartość linii z dokumentu bazy: netto (Kwota_HT) i brutto (Kwota_TTC). */
  netValue: number
  grossValue: number
  regionCode: string | null
  familyCode: string | null
  subfamilyCode: string | null
  saleContent: number | null
  saleUnit: string | null
  cn: string | null
  product: DataEntryCatalogProduct | null
  catalogDeposit: number | null
  /** Artykuł z kartoteki zablokowany na kasie (KASA = 1, „Brak przejścia do kasy”). */
  tillBlocked: boolean
  /** Nowy towar na wagę (kod od 2, którego sklep nie ma): EAN jego karty, z zerami w miejscu wagi. */
  newScaleEan: string | null
}

export type BaseDelivery = {
  id: string
  number: string
  deliveryDate: string
  fileName: string
  uploadedAt: string
  uploadedBy: string | null
  completedAt: string | null
  /** Kto oznaczył jako zakończony; null przy `completedAt` = makro zamknęło zamówienia w Mercalys. */
  completedBy: string | null
  carriers: { number: string; lineCount: number; netValue: number }[]
  lines: BaseDeliveryLine[]
}

/**
 * Kody MEA: do wpisania w Mercalys (z najnowszym dokumentem: bonem dostawy z bazy albo gazetką, {@code leaflet},
 * wtedy {@code deliveryNumber} to numer gazetki „44/2026”, a data to początek promocji) i ostatnie potwierdzenia.
 */
export type MeaOverview = {
  pending: { code: string; deliveryNumber: string; deliveryDate: string; deliveryCount: number; leaflet: boolean }[]
  confirmations: {
    id: string
    confirmedAt: string
    confirmedBy: string | null
    deletedAt: string | null
    deletedBy: string | null
    codes: string[]
  }[]
}

/** Zakładki modułu MEA (jak w eMEA), liczone z dat promocji i tego, czy zamówienie złożono. */
export type MeaTab = 'TO_SEND' | 'SENT_NOT_STARTED' | 'ONGOING' | 'ARCHIVE' | 'OTHER'

/** Pozycja listy MEA z portalu Grupy Muszkieterów. */
export type MeaListItem = {
  number: string
  name: string
  promoFrom: string | null
  promoTo: string | null
  reservationFrom: string | null
  reservationTo: string | null
  ordered: boolean
  tab: MeaTab
  /** Liczba pozycji formularza z portalu; `null` w starszym archiwum. */
  positions: number | null
  /** Najnowsza wysyłka zamówienia z ATHOS (dziennik Histo.Log); `null` bez wysyłki albo bez odczytanego dziennika. */
  athosSentAt: string | null
  athosPositions: number | null
  athosColis: number | null
  /** Najnowsze zamówienie zapisane do ATHOS z aplikacji (plik R… w folderze comrnis). */
  orderSavedAt: string | null
  orderColis: number | null
}

/** Zamówienie MEA zapisane do ATHOS z aplikacji. */
export type MeaOrder = {
  savedAt: string
  fileName: string
  positions: number
  colis: number
  createdBy: string | null
}

/** Wysyłka zamówienia MEA z ATHOS: kiedy, ile pozycji i kartonów (COLI). */
export type MeaAthosSend = { sentAt: string; positions: number; colis: number }

/** Wczytanie historii zamówień z eMEA (mea.db): dopisane, pominięte (już były), nieprawidłowe, kartony, daty wysyłki. */
export type MeaEmeaImport = {
  id: string
  fileName: string
  orders: number
  skipped: number
  invalid: number
  colis: number
  firstSentAt: string | null
  lastSentAt: string | null
  importedBy: string | null
  importedAt: string
}

/** Stan odczytów dziennika ATHOS w sklepie; `read`: odczytany choć raz (zakładki liczą się wtedy z wysyłek). */
export type MeaAthosStatus = {
  read: boolean
  importedAt: string | null
  importedBy: string | null
  fileName: string | null
  fileModified: string | null
  foundCount: number
  addedCount: number
  sendCount: number
  lastSentAt: string | null
}

/** Lista MEA sklepu z portalu. {@code configured}: sklep ma zapisany klucz API. */
export type MeaList = {
  configured: boolean
  dateFrom: string | null
  items: MeaListItem[]
}

/** MEA z artykułem pasującym do wyszukiwania (formularze w bazie); `truncated`: wynik ucięty, trzeba zawęzić. */
export type MeaArticleSearch = {
  hits: {
    number: string
    articles: { itm8: string; ean: string | null; name: string | null; brand: string | null }[]
    count: number
  }[]
  truncated: boolean
}

/**
 * Pozycja dokumentu MEA z formularza portalu. Ceny bez przedrostka to warunki MEA, `parallel*` to ITM8 równoległy
 * (CAD w eMEA). `product` to artykuł z kartoteki sklepu (po ITM8, potem EAN-ie i multikodach), `null`, gdy go nie ma.
 */
export type MeaDocumentLine = {
  lp: number
  meaItm8: string
  parallelItm8: string | null
  ean: string | null
  name: string | null
  brand: string | null
  packsPerPallet: number | null
  unitsPerPack: number | null
  vatPercent: number | null
  purchasePrice: number | null
  parallelPurchasePrice: number | null
  shelfPrice: number | null
  parallelShelfPrice: number | null
  margin: number | null
  parallelMargin: number | null
  /** Gwarantowana ilość dni terminu (DLV w eMEA). */
  guaranteedDays: number | null
  note: string | null
  /** Pozycja jest standem (formularz z nowego API portalu); starsze formularze mają `false`. */
  stand: boolean
  /** ITM8 standu, do którego należy towar; `null` poza standem albo w starszym formularzu. */
  standItm8: string | null
  product: DataEntryCatalogProduct | null
  /** Pozycja z opisu gazetki z centrali (po ITM 8 PROMO), `null`, gdy opisu tej gazetki nie wgrano. */
  leaflet: MeaLeafletInfo | null
}

/**
 * Pozycja opisu gazetki z centrali: forma promocji (oznaczenia z komórki, każde osobno), megapromocja („X szt. za Y
 * zł”, „X + Y (szt.)” z wariantem „2 + 1”, „X + Y (%)” z „1 + 50,00%”, „Rabat naliczany przy kasie”), cena dla
 * klienta brutto (przy megapromocji jednej sztuki), cena cesji netto z bazy i limit sztuk na klienta.
 */
export type MeaLeafletInfo = {
  year: number
  week: number
  section: string | null
  dateFrom: string
  dateTo: string
  meaNumber: string | null
  promoForm: string[]
  megaKind: string | null
  megaVariant: string | null
  megaQuantity: number | null
  megaPrice: number | null
  purchasePrice: number | null
  clientPrice: number | null
  clientLimit: number | null
  deliveryForm: string | null
}

/** Plan cadencier i pliki TOP rejonu sklepu (Import danych). */
export type CadTopOverview = {
  /** Sklep ma klucz API portalu (Moduł MEA). */
  configured: boolean
  /** Rejon logistyczny z portalu, np. swadzim; pusty = portal nie pokazał jeszcze plików. */
  region: string | null
  rows: CadTopRow[]
  plans: CadPlan[]
  warnings: string[]
}

export type CadTopRow = {
  nrCad: string
  startsOn: string | null
  /** Pusty = ostatni numer w planie. */
  endsOn: string | null
  status: 'PAST' | 'CURRENT' | 'UPCOMING' | 'NOT_PLANNED'
  /** Pusty = portal nie ma jeszcze pliku. */
  file: {
    fileName: string
    publishedAt: string
    downloadedAt: string
    articleCount: number
    btopCount: number
    bCount: number
    aCount: number
    newCount: number
  } | null
}

export type CadPlan = {
  year: number
  fileName: string
  entryCount: number
  modifiedAt: string | null
  uploadedAt: string
  uploadedBy: string | null
  fromPortal: boolean
}

/** Opis gazetki (wspólny dla sklepów): pobrany w tle z portalu (`fromPortal`) albo wgrany ręcznie. */
export type MeaLeafletSummary = {
  id: string
  year: number
  week: number
  fileName: string
  lineCount: number
  uploadedAt: string
  uploadedBy: string | null
  fromPortal: boolean
}

/** Dokument MEA: nagłówek z okresami i datami rozrzutów (R1-R4) oraz pozycje. */
export type MeaDocument = {
  number: string
  title: string | null
  promoFrom: string | null
  promoTo: string | null
  reservationFrom: string | null
  reservationTo: string | null
  dispatches: string[]
  /** Formularz nie ma dat rozrzutów: R1 to data początku promocji (gazetki). */
  dispatchFromPromo: boolean
  lines: MeaDocumentLine[]
  /** Gazetki z wgranym opisem, z których są pozycje („50/2026”); pusta, gdy opisu nie wgrano. */
  leaflets: string[]
  /** Wysyłki tego MEA z ATHOS, od najnowszej. */
  athosSends: MeaAthosSend[]
  /** Zamówienia zapisane do ATHOS z aplikacji, od najnowszego. */
  orders: MeaOrder[]
  /** Plik tego MEA czekający w kolejce sklepu na „Wyślij wszystkie” (null, gdy żaden nie czeka). */
  queued: { id: string; queuedAt: string; positions: number; colis: number; createdBy: string | null } | null
}

/** Skąd wiemy o promocji artykułu: lista promocji, kasa, gazetka sklepu, formularz MEA. */
export type MeaPromoSource = 'LIST' | 'TILL' | 'LEAFLET' | 'MEA'

/**
 * Sprzedaż dzienna artykułów dokumentu MEA w ostatnich tygodniach czwartek-środa (`to` = środa ostatniego tygodnia)
 * z promocjami. Dni bez sprzedaży nie ma w `days`; po `lastSaleDate` sprzedaży jeszcze nie wgrano.
 */
export type MeaArticleSales = {
  from: string
  to: string
  lastSaleDate: string | null
  articles: {
    itm8: string
    days: { date: string; quantity: number; gross: number; priceDrop: boolean }[]
    promos: { source: MeaPromoSource; label: string | null; from: string; to: string }[]
  }[]
}

/**
 * Plik zamówienia MEA w kolejce sklepu: zrobiony na dowolnym komputerze, zapisze go w folderze ATHOS dopiero
 * „Wyślij wszystkie” na komputerze z dostępem do ATHOS. Po końcu rezerwacji (`reservationTo`) ATHOS go nie przyjmie.
 */
export type MeaQueueItem = {
  id: string
  number: string
  title: string | null
  fileName: string
  positions: number
  colis: number
  createdBy: string | null
  queuedAt: string
  reservationTo: string | null
}

/** Stan kluczy API sklepu (bez samych kluczy). */
export type MeaSettings = {
  configured: boolean
  hasSecret: boolean
  shopId: number | null
  updatedAt: string | null
  updatedBy: string | null
}

/** Wgrana gazetka na liście do otwarcia. */
export type LeafletSummary = {
  id: string
  year: number
  /** Tydzień = numer gazetki. */
  week: number
  fileName: string
  lineCount: number
  uploadedAt: string
  uploadedBy: string | null
  /** Plik „UTRZYMYWANIE CEN” pobrany z portalu przez agenta sklepu. */
  fromPortal: boolean
  /** Z portalu i jeszcze nieotwarta przez kogoś z edycją wprowadzania danych. */
  fresh: boolean
}

/**
 * Pozycja gazetki: kolumny z pliku centrali i artykuł z kartoteki dla EAN-u z gazetki ({@code null} = nie znaleziono).
 * {@code linkId}: artykuł wybrany ręcznie (zapamiętany w sklepie). {@code price}: cena gazetkowa brutto, od -1 do 0
 * rabat od ceny z kartoteki (-0,2 = -20%). {@code regularPrice}: cena sprzedaży z kartoteki bez promocji z kasy.
 */
export type LeafletLine = {
  id: string
  lineNo: number
  section: string | null
  dateFrom: string
  dateTo: string
  /** Puste albo DDD = pozycja do opracowania w sklepie. */
  meaCode: string | null
  itm8: string | null
  promoItm8: string | null
  ean: string
  name: string
  brand: string | null
  promoForm: string | null
  megaKind: string | null
  clientPrice: string | null
  price: number | null
  /** OZNACZENIE PRZY PÓŁCE: rodzaj cenówki. */
  shelfLabel: string | null
  product: DataEntryCatalogProduct | null
  regularPrice: number | null
  linkId: string | null
} & LeafletNameCheck

/**
 * Porównanie nazwy z gazetki z nazwą artykułu z kartoteki przez AI: {@code false} = inny towar niż w gazetce
 * (do poprawy), {@code null} = nie sprawdzono (bez artykułu, wybrany ręcznie, promocja zakończona albo nikt
 * jeszcze nie uruchomił sprawdzania). {@code nameCheckReason}: czym się różnią.
 */
export type LeafletNameCheck = {
  nameMatches: boolean | null
  nameCheckReason: string | null
}

export type Leaflet = Omit<LeafletSummary, 'lineCount'> & {
  lines: LeafletLine[]
  /** Kody MEA z gazetki, których jeszcze nie potwierdzono jako wpisane w Mercalys. */
  pendingMeaCodes: string[]
  /** Tylko w odpowiedzi na sprawdzanie nazw przez AI: dlaczego nie sprawdzono wszystkich pozycji. */
  nameCheckError: string | null
}

/** CURRENT: promocja trwa dziś, UPCOMING: dopiero się zacznie, NONE: artykułu nie było w gazetkach. */
export type LeafletLabelStatus = 'CURRENT' | 'UPCOMING' | 'PAST' | 'NONE'

/** Promocja artykułu z gazetki {@code week}/{@code year}; {@code shelfLabel} to OZNACZENIE PRZY PÓŁCE z pliku. */
export type LeafletLabelLine = {
  year: number
  week: number
  status: LeafletLabelStatus
  dateFrom: string
  dateTo: string
  shelfLabel: string | null
}

/** Trwające i przyszłe promocje artykułu, a gdy żadna nie trwa, także ostatnia zakończona. */
export type LeafletLabelArticle = {
  /** Pusty przy pozycji gazetki, której EAN-u kartoteka nie zna. */
  itm8: string | null
  ean: string | null
  name: string
  brand: string | null
  status: LeafletLabelStatus
  lines: LeafletLabelLine[]
}

export type LeafletLabelCheck = {
  /** Wszystkie trafienia; {@code articles} to najwyżej pierwsze 30. */
  total: number
  articles: LeafletLabelArticle[]
}

/** Artykuł dla EAN-u z gazetki (bez zer wiodących) po zmianie przypięcia. */
export type LeafletMatch = {
  ean: string
  linkId: string | null
  product: DataEntryCatalogProduct | null
  regularPrice: number | null
} & LeafletNameCheck

/** Artykuł z kartoteki w tabeli WZ (weryfikacja piekarni). */
export type BakeryArticle = {
  productId: string
  itm8: string
  ean: string
  name: string | null
  brand: string | null
}

/** Artykuły dostawcy; {@code hiddenProductIds}: odznaczone, domyślnie poza listą WZ. */
export type BakerySupplierArticles = {
  articles: BakeryArticle[]
  hiddenProductIds: string[]
}

/** Przyjęcie PZ dostawcy; {@code checkId}: weryfikacja, w której już jest. */
export type BakeryBon = {
  id: string
  number: string
  bonNumber: string
  documentDate: string
  supplierDocumentNumber: string | null
  purchaseValue: number
  correctedValue: number | null
  correctionCount: number
  invoices: string[]
  checkId: string | null
}

export type BakeryInvoice = {
  id: string
  invoiceNumber: string
  issueDate: string
  netAmount: number
  correction: boolean
  pinned: boolean
  /** Po wysłaniu błędów do piekarni: czeka na korektę, korekta przyszła albo sprawa zamknięta. */
  correctionStatus: BakeryCorrectionStatus
  correctionRequestedAt: string | null
}

export type BakeryCorrectionStatus = 'NONE' | 'AWAITING' | 'RECEIVED' | 'CLOSED'

/** Mail z błędami faktury do sprawdzenia przed wysłaniem; `to` = e-mail piekarni do reklamacji. */
export type BakeryMailDraft = { to: string | null; subject: string; body: string; errors: number }

/** Mail w korespondencji z piekarnią: wysłany z aplikacji albo odebrany na skrzynce ofert. */
export type BakeryMailItem = {
  id: string
  outgoing: boolean
  fromAddress: string
  fromName: string | null
  toAddress: string | null
  subject: string | null
  date: string | null
  invoiceNumber: string | null
  sentBy: string | null
  attachments: string | null
}

export type BakeryMailMessage = { mail: BakeryMailItem; text: string }

/** `mailbox` = skrzynka, z której idą maile (`null`: wysyłka nie jest ustawiona). */
export type BakeryCorrespondence = {
  email: string | null
  mailbox: string | null
  inbox: boolean
  days: number
  mails: BakeryMailItem[]
}

export type BakeryInvoiceCandidate = {
  id: string
  invoiceNumber: string
  issueDate: string
  netAmount: number
  correction: boolean
  correctedInvoices: string[] | null
}

export type BakeryWzLine = {
  article: BakeryArticle
  quantity: number | null
  scannedQuantity: number | null
  /** Zwrot dopisany długopisem na WZ. */
  returnQuantity: number | null
  scannedReturnQuantity: number | null
  manual: boolean
}

export type BakeryWz = {
  id: string
  number: string | null
  deliveryDate: string | null
  dateEstimated: boolean
  sourceInvoice: string | null
  scanId: string | null
  scanFileName: string | null
  scanContentType: string | null
  lines: BakeryWzLine[]
  /** Pozycje ostatniego odczytu przypiętego skanu. */
  scanLines: BakeryScanLine[]
  /** Wyjątek rozliczenia zwrotu z tego WZ; `null` = według dnia tygodnia z ustawień dostawcy. */
  returnSettlement: BakeryReturnSettlement | null
}

/** Jak rozliczono zwrot z WZ: korektą faktury, na tej fakturze (albo na WZ) bez korekty, na następnej fakturze. */
export type BakeryReturnSettlement = 'CORRECTION' | 'CURRENT' | 'NEXT'

/** `days`: rozliczenie zwrotu dla każdego dnia tygodnia daty WZ, od poniedziałku do niedzieli. */
export type BakeryReturnRule = { days: BakeryReturnSettlement[] }

/** Skąd pozycja skanu ma artykuł: model, zapamiętana nazwa dostawcy, wybór pracownika. */
export type BakeryScanMatch = 'AI' | 'REMEMBERED' | 'MANUAL'

export type BakeryScanLine = {
  id: string
  name: string
  quantity: number | null
  returnQuantity: number | null
  note: string | null
  article: BakeryArticle | null
  source: BakeryScanMatch
}

/** Skan kilku WZ rozdzielony na kafelki (`created`: nowy kafelek, numeru nie było). */
export type BakeryMultiScanResult = {
  check: BakeryCheck
  parts: {
    wzId: string
    number: string | null
    pages: number[]
    created: boolean
    lines: number
    unmatched: number
  }[]
  skippedPages: number[]
}

export type BakeryCheck = {
  id: string
  supplierId: string
  supplierName: string
  supplierNip: string | null
  /** E-mail piekarni do reklamacji (kontakt „reklamacje” w karcie dostawcy). */
  supplierEmail: string | null
  mailbox: string | null
  bons: BakeryBon[]
  invoices: BakeryInvoice[]
  wz: BakeryWz[]
  articles: BakeryArticle[]
  scanReading: boolean
  notices: string[]
  returnRule: BakeryReturnRule
}

export type BakeryCheckSummary = {
  id: string
  createdAt: string
  createdBy: string | null
  bons: string[]
  invoices: string[]
  wzCount: number
  filledWz: number
  from: string | null
  to: string | null
  awaitingCorrections: number
}

/** Dostawca z ostatnich weryfikacji sklepu (start bez pustej strony). */
export type BakeryRecentSupplier = {
  id: string
  name: string
  lastCheckAt: string
  checkCount: number
}

export type BakeryRowStatus = 'OK' | 'WZ' | 'RETURN' | 'BON' | 'NO_ARTICLE'

/** Wiersz podsumowania: zakup z WZ, bon i faktura bez korekt, zwrot z WZ i korekta od dostawcy osobno. */
export type BakeryComparisonRow = {
  key: string
  itm8: string | null
  ean: string | null
  name: string | null
  wzQuantity: number
  returnQuantity: number
  /** Zwrot z WZ rozliczanych korektą; `null`, gdy żaden WZ nie czeka na korektę. */
  correctionReturn: number | null
  /** Zwrot odliczony na tej fakturze (razem z przeniesionym z poprzedniej); `null`, gdy nic nie jest odliczane. */
  settledReturn: number | null
  previousReturn: number | null
  /** Zwrot z tych WZ, który odliczy następna faktura. */
  nextReturn: number | null
  /** Zakup z WZ porównywany z bonem: WZ − odliczony zwrot (przy korekcie samo WZ). */
  wzPurchase: number
  bonQuantity: number | null
  bonValue: number | null
  invoiceQuantity: number | null
  invoiceValue: number | null
  correctionQuantity: number | null
  price: number | null
  /** WZ − bon (bez bonu: faktura). */
  difference: number | null
  differenceValue: number | null
  /** Zwrot z WZ + korekta: ile zwrotu korekta nie objęła. */
  returnDifference: number | null
  returnDifferenceValue: number | null
  status: BakeryRowStatus
  linkCode: string | null
  invoiceUnit: string | null
}

export type BakeryComparison = {
  rows: BakeryComparisonRow[]
  totals: {
    wzValue: number
    /** Zwrot z WZ rozliczanych korektą. */
    returnValue: number
    settledReturnValue: number
    previousReturnValue: number
    nextReturnValue: number
    bonValue: number
    invoiceValue: number
    correctionValue: number
    differenceValue: number
    returnDifferenceValue: number
    differences: number
  }
  unavailable: { invoiceNumber: string; reason: string }[]
  pendingCorrections: number
  hasBon: boolean
  sellerNip: string | null
  sellerName: string | null
  /** Któryś zwrot odlicza faktura (też z poprzedniej). */
  settledReturns: boolean
  /** Któryś WZ czeka na korektę. */
  correctionReturns: boolean
}

/** Odczyt skanu WZ przez AI: propozycja ilości do tabeli. */
export type BakeryScanReading = {
  number: string | null
  deliveryDate: string | null
  lines: BakeryScanLine[]
}

export type StocktakeBucket = 'RECOUNT' | 'SYSTEM_STOCK' | 'PRODUCTION' | 'REST'

export type StocktakeReason =
  | 'SOLD_WHEN_ZERO'
  | 'SOLD_MORE_THAN_COUNTED'
  | 'SWAP_STRONG'
  | 'SWAP_POSSIBLE'
  | 'DIGITS_SWAPPED'
  | 'WRONG_SCALE'
  | 'NOT_COUNTED'
  | 'LARGE_DIFFERENCE'

export type StocktakeSummary = {
  id: string
  number: string
  name: string
  stocktakeDate: string
  lineCount: number
  netValue: number
  lastImportAt: string | null
}

export type StocktakeLine = {
  itm8: string
  ean: string | null
  name: string
  brand: string | null
  regionCode: string | null
  regionName: string | null
  realQuantity: number
  theoreticalQuantity: number
  differenceQuantity: number
  value: number
  firstValue: number
  articleKind: string | null
  blockType: string | null
  soldAfter: number
  deliveredAfter: number
  bucket: StocktakeBucket
  reasons: StocktakeReason[]
}

export type StocktakePair = {
  plusItm8: string
  minusItm8: string
  strength: 'SWAP_STRONG' | 'SWAP_POSSIBLE'
}

export type StocktakeImport = {
  id: string
  stocktakeId: string
  fileName: string
  selection: string | null
  wholeStore: boolean
  /** Rejony wydruku działu, np. "20" i "21"; w raporcie całego sklepu puste. */
  regions: string[]
  reportGeneratedAt: string
  lineCount: number
  differenceValue: number
  createdCount: number
  updatedCount: number
  resolvedCount: number
  importedBy: string | null
  importedAt: string
}

/** Co stało się z marką albo artykułem w raporcie anomalii. */
export type AnomalyType =
  | 'SENT_WITHOUT_RECEIPT'
  | 'SET_SOLD_AS_PIECES'
  | 'CODE_SWAP'
  | 'DELIVERY_TWICE'
  | 'DELIVERY_MISSING'
  | 'NOT_COUNTED'
  | 'WRONG_CODE_IN_PROTOCOL'
  | 'GRATIS_WITHOUT_GOODS'
  | 'NO_RECEIPT'
  | 'LOSS'
  | 'UNEXPLAINED'

export type AnomalyReportStatus = 'RUNNING' | 'DONE' | 'FAILED'

export type AnomalyScope = {
  /** Rejony po przecinku, np. "20,21". */
  regions: string
  name: string
  articleCount: number
  value: number
  /** Tylko w trwającej inwentaryzacji: artykuły ze stanem innym niż 0. */
  counted: number | null
  total: number | null
  blocked: 'PRODUCTION' | 'NOT_COUNTED' | 'NOT_FROZEN' | null
  report: {
    id: string
    status: AnomalyReportStatus
    error: string | null
    createdAt: string
    createdBy: string | null
    finishedAt: string | null
    previousDate: string
    /** Różnice albo data zmieniły się od powstania raportu. */
    outdated: boolean
  } | null
}

export type AnomalyOverview = {
  /** Czy na serwerze działa analiza AI. */
  available: boolean
  day: string
  previousDate: string | null
  suggestedDate: string | null
  scopes: AnomalyScope[]
}

export type AnomalyLine = {
  itm8: string
  ean: string | null
  name: string
  quantity: number
  value: number
  scanned: boolean
}

export type AnomalyEntry = { key: string; type: AnomalyType; what: string; check: string; lines: AnomalyLine[] }

/** Marka z różnicami w jedną stronę: `count` z `total` jej artykułów. */
export type AnomalyBrand = AnomalyEntry & { name: string; value: number; count: number; total: number }

export type AnomalyReport = {
  summary: string
  articleCount: number
  value: number
  shortBrands: AnomalyBrand[]
  overBrands: AnomalyBrand[]
  articles: AnomalyEntry[]
  undescribed: AnomalyEntry[]
  lookAlikes: AnomalyEntry[]
  neverReceived: { key: string; line: AnomalyLine; sold: number }[]
}

export type AnomalyCheck = { key: string; checkedBy: string | null; checkedAt: string }

export type AnomalyDetails = {
  id: string
  regions: string
  status: AnomalyReportStatus
  error: string | null
  content: AnomalyReport | null
  checks: AnomalyCheck[]
}

export type Stocktake = {
  id: string
  number: string
  name: string
  stocktakeDate: string
  salesThrough: string | null
  lineCount: number
  resolvedCount: number
  netValue: number
  absoluteValue: number
  firstAbsoluteValue: number
  buckets: { bucket: StocktakeBucket; lineCount: number; absoluteValue: number }[]
  lines: StocktakeLine[]
  pairs: StocktakePair[]
  imports: StocktakeImport[]
}

export type ScheduleDayOffKind = 'WN' | 'W5' | 'W'

export type ScheduleDepartment = { id: string; name: string; canEdit: boolean }

/** Godziny jako GG:MM. {@code store}: numer innego sklepu, gdy ten dzień jest poza tym grafikiem. */
export type ScheduleCell = {
  date: string
  start: string | null
  end: string | null
  storeId: string | null
  store: string | null
  absent: boolean
  /** Rodzaj nieobecności; bez dostępu do Kadr urlop wypoczynkowy i na żądanie, a resztę jako {@code OTHER}. */
  absence: LeaveKind | 'OTHER' | null
  /** Oznaczony dzień wolny; przy WN {@code forDate} to niedziela albo święto, za które przysługuje. */
  dayOff: ScheduleDayOffKind | null
  forDate: string | null
  /** Wpis nieobecności z Kadr; tylko z dostępem do Kadr, żeby dało się go poprawić albo usunąć z grafiku. */
  leave: StaffLeave | null
  /** Czas wolny za nadgodziny tego dnia w minutach (art. 151² KP); tylko dla układającego. */
  timeOffMinutes: number | null
  timeOffInitiative: TimeOffInitiative | null
  /** Stanowisko tego dnia, gdy inne niż stałe pracownika; puste = stałe. */
  positionId: string | null
}

/** Na wniosek pracownika godzina za godzinę, z inicjatywy pracodawcy półtorej godziny za godzinę (art. 151² KP). */
export type TimeOffInitiative = 'EMPLOYEE' | 'EMPLOYER'

/** Saldo okresu pracownika do okna decyzji o nadgodzinach, liczone jak w grafiku. */
export type TimeBalance = {
  periodStart: string
  periodEnd: string
  workedMinutes: number
  normMinutes: number | null
  dailyOvertimeMinutes: number
  toCompensateMinutes: number
  actualUntil: string | null
  dailyLimitMinutes: number
}

export type ScheduleWarning = { date: string | null; message: string; basis: string }

/** {@code guest}: spoza działu albo sklepu, ma tu dni. Liczby w minutach; bez prawa układania albo umowy o pracę puste. */
export type ScheduleRow = {
  employeeId: string
  name: string
  positionId: string
  positionName: string
  groupId: string | null
  homeStore: string
  guest: boolean
  contract: string | null
  monthMinutes: number | null
  monthNormMinutes: number | null
  periodMinutes: number | null
  periodNormMinutes: number | null
  fixedShifts: StaffShift[]
  cells: ScheduleCell[]
  warnings: ScheduleWarning[]
  /** Przepracowane niedziele i święta bez WN. */
  owedDays: string[]
  /** Dni miesiąca bez żadnej umowy; pusta, gdy Kadry nie mają umów tej osoby. */
  outOfContractDays: string[]
  /**
   * Ile zaplanować w tym miesiącu, żeby okres zamknął się w wymiarze: wymiar okresu minus to, co przepracowano
   * i zaplanowano poza tym miesiącem. Godziny miesiąca i okresu liczą się za dni, które minęły, z kart czasu pracy.
   */
  monthTargetMinutes: number | null
  /** Saldo wcześniejszych miesięcy okresu (na plusie: ponad wymiar); pusty w pierwszym miesiącu okresu. */
  carriedMinutes: number | null
  /** Nadgodziny dobowe z kart w okresie (ponad 8 h albo 7 h), poza saldem: do odebrania czasem wolnym albo zapłaty. */
  dailyOvertimeMinutes: number | null
  /** Ostatni dzień, za który godziny są z kart czasu pracy; pusty bez odbić. */
  actualUntil: string | null
  /** Czas wolny za nadgodziny ułożony w okresie; liczy się do wymiaru jak praca. */
  timeOffMinutes: number | null
  /** Nadgodziny dobowe bez czasu wolnego (na minusie: czasu wolnego za dużo); pusty bez umowy o pracę. */
  toCompensateMinutes: number | null
  /** Wiersz godzin na umowie zlecenia, pod wierszem umowy o pracę tej samej osoby. */
  civil: boolean
  /** Stawka za godzinę od tego miesiąca; pusta bez stawki albo gdy dział nie liczy wynagrodzeń. */
  hourlyRate: number | null
  /**
   * Szacowane wynagrodzenie miesiąca: godziny (z kart za dni, które minęły) razy stawka, z dodatkiem 50% za
   * nieodebrane nadgodziny dobowe. Tylko dla układającego grafik działu, który liczy wynagrodzenia.
   */
  pay: number | null
  overtimeSupplement: number | null
  /** Rozbicie {@code pay} i szacunek netto z ustawień w Kadrach; razem z {@code pay}. */
  payDetails: SchedulePay | null
}

export type SchedulePay = {
  work: number
  overtimeSupplement: number
  /** Urlopy płatne z grafiku: godziny zmian pod urlopem razy stawka (siła wyższa połowa). */
  leave: number
  leaveMinutes: number
  /** Wynagrodzenie chorobowe 80% za godziny zmian pod L4. */
  sick: number
  sickMinutes: number
  social: number
  health: number
  tax: number
  net: number
  notes: string[]
}

export type ScheduleDay = { date: string; holiday: string | null; closed: boolean }

/** {@code counts}: obsada kolejnych dni miesiąca. {@code minCount} i {@code targetCount}: najmniejsza i docelowa. */
export type SchedulePosition = {
  id: string
  name: string
  minCount: number | null
  targetCount: number | null
  shifts: StaffShift[]
  counts: number[]
}

/** {@code late}: pierwsza wersja przekazana później niż tydzień przed miesiącem (art. 129 § 3 KP). */
export type ScheduleVersion = { number: number; publishedAt: string; publishedBy: string | null; late: boolean }

export type Schedule = {
  departmentId: string
  month: string
  status: 'DRAFT' | 'PUBLISHED' | 'CHANGED'
  canEdit: boolean
  canConfigure: boolean
  viewedVersion: number | null
  periodStart: string
  periodEnd: string
  versions: ScheduleVersion[]
  days: ScheduleDay[]
  positions: SchedulePosition[]
  /** Własne grupy; bez nich tabela dzieli ludzi według stanowisk. */
  groups: { id: string; name: string }[]
  rows: ScheduleRow[]
  stores: StoreSummary[]
  /** Dział liczy wynagrodzenia, a oglądający układa jego grafik. */
  showsPay: boolean
  /** Pracownik → stanowiska działu poza stałym, które można mu wpisać na dzień (umie je obsłużyć). */
  dayPositions: Record<string, string[]>
}

export type ScheduleSettings = {
  managerIds: string[]
  people: { userId: string; name: string; positionName: string }[]
  minimums: { positionId: string; positionName: string; minCount: number | null; targetCount: number | null }[]
  /** Przerwy działu w tym sklepie (GG:MM). Grafik ich nie pokazuje, posłużą rejestracji czasu pracy. */
  breaks: ScheduleBreak[]
  /** Tolerancja kart czasu pracy: odcinki do tylu minut nie czekają na decyzję. */
  toleranceMinutes: number
  /** Grafik liczy wynagrodzenia (widzą je tylko układający grafik działu). */
  payEnabled: boolean
  /** Ruchomy czas pracy w całym sklepie (art. 140¹ KP): bez ostrzeżenia o wcześniejszym starcie w tej samej dobie. */
  flexibleTime: boolean
}

export type ScheduleBreak = { start: string; end: string; paid: boolean }

/** Odcinek karty czasu pracy: praca w grafiku, przerwa niepłatna, czas poza grafikiem, brak czasu z grafiku. */
export type TimeSegmentPart = 'WORK' | 'BREAK' | 'OVERTIME' | 'SHORTFALL'

export type TimeSegmentStatus =
  | 'OK'
  | 'BREAK'
  | 'PAID_BREAK'
  | 'TOLERATED_OVERTIME'
  | 'TOLERATED_SHORTFALL'
  | 'PENDING'
  | 'EMPLOYER_ORDER'
  | 'EMPLOYEE_REQUEST'
  | 'REJECTED'
  | 'UNEXCUSED'
  | 'JUSTIFIED'
  | 'OFFSET_SHORTFALL'
  | 'OFFSET_OVERTIME'
  | 'WORKED_OFF'
  | 'PRIVATE_EXIT'
  | 'JUSTIFIED_HALF'
  | 'JUSTIFIED_UNPAID'

export type TimeDecisionKind =
  | 'EMPLOYER_ORDER'
  | 'EMPLOYEE_REQUEST'
  | 'REJECTED'
  | 'JUSTIFIED'
  | 'OFFSET'
  | 'WORKED_OFF'
  | 'PRIVATE_EXIT'
  | 'JUSTIFIED_HALF'
  | 'JUSTIFIED_UNPAID'

/** Rodzaj wniosku pracownika: o odcinek karty albo zgłoszenie L4. */
export type TimeRequestKind =
  | 'OVERTIME'
  | 'WORK_OFF'
  | 'PRIVATE_EXIT'
  | 'LATE_OR_EARLY'
  | 'FORCE_MAJEURE'
  | 'CHILD_CARE'
  | 'OTHER_PAID'
  | 'SICK_LEAVE'

export type TimeRequestStatus = 'PENDING' | 'MANAGER_APPROVED' | 'APPROVED' | 'REJECTED' | 'CANCELLED'

export type TimeRequestStep = { by: string | null; at: string; note: string | null }

/** Wniosek pracownika; `start`/`end` przy odcinku karty, `workDate`..`dateTo` przy L4. */
export type TimeRequest = {
  id: string
  employeeId: string
  employeeName: string
  rcpNumber: number | null
  departmentId: string
  departmentName: string
  positionName: string
  kind: TimeRequestKind
  workDate: string
  dateTo: string | null
  start: string | null
  end: string | null
  minutes: number | null
  reason: string | null
  status: TimeRequestStatus
  /** Po kierowniku zatwierdzają kadry. */
  needsHr: boolean
  createdAt: string
  createdBy: string | null
  /** Złożony przez pracownika w aplikacji. */
  byEmployee: boolean
  manager: TimeRequestStep | null
  hr: TimeRequestStep | null
  canApprove: boolean
  canReject: boolean
  canUndo: boolean
  canCancel: boolean
  history: {
    action:
      'SUBMITTED' | 'MANAGER_APPROVED' | 'MANAGER_REJECTED' | 'HR_APPROVED' | 'HR_REJECTED' | 'CANCELLED' | 'UNDONE'
    at: string
    by: string | null
    note: string | null
  }[]
}

/** Dni do reakcji kierownika (czeka na decyzję, brak, brak wyjścia) z ostatnich 31 dni, po działach. */
export type TimeAttention = { total: number; departments: { departmentId: string; count: number }[] }

/** Osoba na kafelku obecności: ze zmianą teraz (start, end) albo w pracy bez zmiany (since = wejście). */
export type PresencePerson = {
  employeeId: string
  name: string
  position: string
  start: string | null
  end: string | null
  since: string | null
}

/** Pulpit: kto jest teraz w pracy (odbite wejście w sklepie) wobec grafiku sklepu w tej chwili. */
export type TimePresence = {
  at: string
  present: number
  scheduledNow: number
  scheduledToday: number
  missing: PresencePerson[]
  unscheduled: PresencePerson[]
  nextStart: string | null
  nextCount: number
}

/** Czas lokalny sklepu jako RRRR-MM-DDTGG:MM(:SS). */
export type TimeSegment = {
  part: TimeSegmentPart
  start: string
  end: string
  minutes: number
  status: TimeSegmentStatus
  decisionId: string | null
  decidedBy: string | null
  note: string | null
  /** Podpisane polecenie albo wniosek o nadgodziny dołączony do decyzji. */
  signedFile: { id: string; fileName: string } | null
}

export type TimeDayCard = {
  date: string
  plannedStart: string | null
  plannedEnd: string | null
  absence: LeaveKind | 'OTHER' | null
  /** {@code breakStart}: wyjście na przerwę (wybór „Przerwa” na kiosku). */
  punches: { id: string; at: string; source: 'READER' | 'SIMULATED'; breakStart: boolean }[]
  /** Wejście bez wyjścia; {@code missingExit}: ponad 16 h temu, czyli zapomniane wyjście. */
  openSince: string | null
  missingExit: boolean
  segments: TimeSegment[]
  planned: number
  worked: number
  overtime: number
  pending: number
  shortfall: number
  /** Godziny zlecenia z grafiku: odbicia w nich nie wchodzą do karty umowy o pracę. */
  civilStart: string | null
  civilEnd: string | null
  /** Trwająca przerwa odbita na kiosku: od wyjścia na przerwę, jeszcze bez powrotu. */
  breakSince: string | null
}

export type TimeTotals = { planned: number; worked: number; overtime: number; pending: number; shortfall: number }

export type TimeCardRow = {
  employeeId: string
  name: string
  positionName: string
  cardUid: string | null
  /** Numer karty RCP do Symfonii (nadany w aplikacji), inny niż karta NFC. */
  rcpNumber: number | null
  /** Ewidencja godzin zlecenia: same odbicia, bez decyzji; osoba z obiema umowami ma dwa wiersze. */
  civil: boolean
  days: TimeDayCard[]
  totals: TimeTotals
}

export type TimeCards = {
  departmentId: string
  from: string
  to: string
  canDecide: boolean
  canConfigure: boolean
  canSimulate: boolean
  toleranceMinutes: number
  days: { date: string; holiday: string | null }[]
  rows: TimeCardRow[]
  /** Osoby z działu bez karty i bez ewidencji zlecenia w okresie (B2B, bez umowy) z powodem. */
  withoutCard: { name: string; positionName: string; reason: string }[]
}

/** Kto ostatecznie zatwierdza wnioski pracowników: kierownik działu albo kadry. */
export type TimeRequestApprover = 'MANAGER' | 'HR'

export type TimeRuleOffer = {
  id: string
  /** Druga strona: nadawca przy przychodzących, odbiorca przy wysłanych. */
  storeId: string
  storeNumber: string
  storeName: string
  roundingMinutes: number
  punchCooldownSeconds: number
  finalApprover: TimeRequestApprover
  createdAt: string
  createdBy: string | null
}

/** Zasady odbić sklepu; `saved: false` = domyślne (bez zaokrąglania, 10 s, kierownik). */
export type TimeRules = {
  roundingMinutes: number
  punchCooldownSeconds: number
  finalApprover: TimeRequestApprover
  saved: boolean
  savedAt: string | null
  savedBy: string | null
  partners: { storeId: string; number: string; name: string }[]
  incoming: TimeRuleOffer[]
  outgoing: TimeRuleOffer[]
}

export type TimeSettings = {
  employer: {
    name: string | null
    address: string | null
    nip: string | null
    regon: string | null
    representative: string | null
    saved: boolean
    /** Bez zapisanych danych podpowiedź z GUS po NIP-ie sklepu. */
    fromGus: boolean
  }
  /** {@code token}: klucz czytnika, tylko zaraz po dodaniu. */
  readers: { id: string; name: string; createdAt: string; token: string | null }[]
  cards: {
    employeeId: string
    name: string
    departmentName: string
    cardUid: string | null
    rcpNumber: number | null
  }[]
}

/** Dostawca z przyjęć PZ sklepu do wyboru w obrotach z dostawcami. */
export type TurnoverSupplier = { code: string; name: string; nip: string | null; lastDelivery: string }

/** Zakup z bonów, korekty przypięte do przyjęć i zakup po korektach (netto). */
export type SupplierTurnoverAmount = { delivered: number; corrections: number; net: number }

export type SupplierTurnoverRow = {
  /** Pusty: „Bez nomenklatury”. */
  code: string
  level: 'REGION' | 'FAMILY' | 'SUBFAMILY' | null
  name: string
  /** Po miesiącach, w kolejności `months` raportu. */
  values: SupplierTurnoverAmount[]
  total: SupplierTurnoverAmount
}

export type SupplierTurnoverReport = {
  supplierCode: string
  supplierName: string
  from: string
  to: string
  documentsCoveredUntil: string | null
  /** Pierwsze dni miesięcy okresu. */
  months: string[]
  deliveries: number[]
  totals: SupplierTurnoverAmount[]
  total: SupplierTurnoverAmount
  rows: SupplierTurnoverRow[]
  unattachedCorrections: { count: number; purchaseValue: number }
}

/** Kategoria pliku obrotów z dostawcami (Ustawienia): nazwa kolumny z szablonu i kody nomenklatury (2, 4, 6 cyfr). */
export type TurnoverCategory = {
  id: string
  name: string
  nomenclatureCodes: string[]
}

/**
 * Zapamiętana odpowiedź pliku obrotów (TurnoverRuleResponse.java): zakup dostawcy w nomenklaturze `code` (kod kategorii
 * z Ustawień albo rejon linii bez kategorii, '' = bez nomenklatury) idzie do kolumny `categoryId`, a `null` = nie liczyć.
 */
export type TurnoverRule = {
  id: string
  nip: string
  supplierName: string
  code: string
  categoryId: string | null
  source: 'ANSWER' | 'PORTAL_FILE'
  /** RRRR-MM-DD, pierwszy dzień miesiąca pliku. */
  sourceMonth: string | null
}

/** Odpowiedzi z poprawnego pliku z portalu; `unmatched`: dostawcy, których kwot nie złożył zakup sklepu. */
export type TurnoverRuleImport = {
  suppliers: number
  rules: number
  unmatched: string[]
  unknownColumns: string[]
}

/** Odpowiedź z okna: id kategorii albo `skip` (nie liczyć). */
export type TurnoverAnswer = string

/** Zakup dostawcy w nomenklaturze do rozstrzygnięcia (TurnoverFileResult.Question). */
export type TurnoverQuestion = {
  /** NIP|kod, odsyłany z odpowiedzią. */
  key: string
  nip: string
  supplier: string
  code: string
  codeName: string | null
  amount: number
  /** Kolumny, w których dostawca zwykle kupuje. */
  usual: string[]
  /** Podpowiedź: id kategorii, `skip` albo `null` (kod w kilku kolumnach). */
  suggestion: TurnoverAnswer | null
  answer: TurnoverAnswer | null
}

export type TurnoverFileResult = {
  fileName: string
  content: string
  /** RRRR-MM. */
  month: string
  suppliers: number
  filledSuppliers: number
  /** Dostawcy z pliku, których NIP-u nie ma na liście dostawców sklepu. */
  missingSuppliers: string[]
  /** Kolumny pliku bez kategorii albo bez nomenklatury: zostają puste. */
  unmappedColumns: string[]
  /** Kolejne wiersze z tym samym NIP-em: puste, kwoty są w pierwszym. */
  duplicateSuppliers: string[]
  total: number
  /** Zakup dostawców z pliku w nomenklaturze spoza kolumn pliku. */
  uncategorized: number
  /** Kolumny pliku z kategoriami, do wyboru w pytaniach. */
  columns: { id: string; name: string }[]
  /** Nomenklatura dostawców spoza ich zwykłej kolumny albo w kilku kolumnach: gdzie liczyć. */
  questions: TurnoverQuestion[]
  /** Któreś pytanie czeka na odpowiedź: pliku jeszcze nie pobieramy. */
  needsChoice: boolean
}

/** Lista zadań dostawców od właściciela (SupplierTaskListResponse.java), wspólna dla sklepów. */
export type SupplierTaskList = {
  id: string
  fileName: string
  createdAt: string
  rows: { regionCode: string; taskName: string; supplierNumber: string; supplierName: string; nip: string }[]
  /** Wiersze pominięte przy wgrywaniu, z powodem (tylko zaraz po wgraniu). */
  skipped: string[]
}

export type SupplierTaskTarget = { supplierNumber: string; taskName: string }

/** Do którego zadania doliczyć nomenklaturę dostawcy spoza listy; bez numeru i zadania = nie liczyć. */
export type SupplierTaskAnswer = {
  nip: string
  supplierName: string
  code: string
  supplierNumber: string | null
  taskName: string | null
}

export type SupplierTaskQuestion = {
  nip: string
  supplierName: string
  /** Rejon, rodzina (rejon w kilku zadaniach dostawcy) albo '' = bez nomenklatury. */
  code: string
  codeName: string | null
  amount: number
  targets: SupplierTaskTarget[]
  /** Jedyne zadanie dostawcy albo `null`, gdy ma ich kilka. */
  suggestion: SupplierTaskTarget | null
}

export type SupplierTaskFile = {
  supplierNumber: string
  supplierName: string
  fileName: string
  /** Base64. */
  content: string
  rows: { taskName: string; months: (number | null)[]; total: number }[]
  total: number
}

/** Pliki dostawców (SupplierTaskFilesResult.java); przy pytaniach `files` jest puste. */
export type SupplierTaskFilesResult = {
  year: number
  month: number | null
  files: SupplierTaskFile[]
  total: number
  archiveName: string | null
  archive: string | null
  questions: SupplierTaskQuestion[]
  /** Zakup z odpowiedzią „nie liczyć”. */
  excluded: { supplierName: string; code: string; codeName: string | null; amount: number }[]
}

/** Dostawca do kontroli strat w raporcie protokołów: własna grupa artykułów z kolorem z palety. */
export type LossControlGroup = {
  id: string
  name: string
  color: string
  itm8s: string[]
  /** Dostawca z listy dostawców sklepu, którego gratisy za pokrycie strat rozliczają grupę; puste = bez. */
  supplierId: string | null
  supplierCode: string | null
  supplierName: string | null
}

/** Gratisy za pokrycie strat podpiętych dostawców po miesiącu rozliczenia (RRRR-MM) w miesiącach okresu raportu. */
export type LossControlSettlements = {
  fromMonth: string
  toMonth: string
  groups: {
    groupId: string
    saleValueGross: number
    gratis: {
      documentId: string
      documentType: string
      documentNumber: string
      documentDate: string
      month: string
      /** Miesiąc rozliczenia wybrany ręcznie przy gratisie, inny niż miesiąc daty dokumentu. */
      manualMonth: boolean
      saleValueGross: number
    }[]
  }[]
}

/** Rodzaj dokumentu kasowego: KP = kasa przyjmie (wpływ), KW = kasa wypłaci (wypłata). */
export type CashDocumentKind = 'KP' | 'KW'

export type CashDocument = {
  id: string
  kind: CashDocumentKind
  /** Np. „KP 22/11/2026”: kolejny numer w miesiącu, osobno KP i KW. */
  number: string
  issueDate: string
  amount: number
  /** „Za co” z listy, np. „Utarg z dnia”. */
  operation: string
  /** Opis do operacji, np. „ZDRAPKOMAT”. */
  title: string | null
  /** Operacja z opisem: treść w raporcie. */
  content: string
  counterparty: string | null
  counterpartyAddress: string | null
  createdBy: string | null
  createdAt: string
  cancelledBy: string | null
  cancelledAt: string | null
  cancelReason: string | null
}

export type CashSettings = {
  /** Obowiązująca pieczątka; bez niej nie da się wystawić dokumentu. */
  stamp: { id: string; fileName: string; createdBy: string | null; createdAt: string } | null
  /** Stan kasy na początek dnia, od którego prowadzony jest raport; bez niego raport liczy od zera. */
  openingBalance: { date: string; amount: number; createdBy: string | null; createdAt: string } | null
  /** Ostatni zakończony raport dzienny (23:00); dokumenty mogą mieć datę dopiero po nim. */
  lastClosedDate: string | null
}

/** Zakończony raport dzienny (RK 5/11/2026); `closedBy: null` = zamknięty automatycznie o 23:00. */
export type CashClosingSummary = {
  id: string
  number: string
  reportDate: string
  openingBalance: number
  receipts: number
  payments: number
  closingBalance: number
  receiptCount: number
  paymentCount: number
  closedBy: string | null
  closedAt: string
}

export type CashClosing = {
  summary: CashClosingSummary
  /** Dokumenty z chwili zamknięcia. */
  rows: {
    documentId: string
    position: number
    kind: CashDocumentKind
    number: string
    amount: number
    content: string
    counterparty: string | null
    cancelled: boolean
    balance: number | null
  }[]
}

export type CashReport = {
  from: string
  to: string
  openingBalance: number
  receipts: number
  payments: number
  closingBalance: number
  /** Dokumenty z okresu w kolejności raportu; anulowane z `balance: null`. */
  rows: { document: CashDocument; balance: number | null }[]
  settings: CashSettings
}

/** Plik w kolejce sklepu do zapisu w folderze (praca dla innego sklepu bez połączenia z jego komputerem). */
export type FileQueueItem = {
  id: string
  /** Klucz folderu w przeglądarce, np. `deli-order-proto`. */
  folderKey: string
  folderLabel: string
  /** Dokument (faktura, bon), do którego należy plik; `null` = plik stoi w kolejce sam. */
  groupKey: string | null
  groupLabel: string | null
  fileName: string
  sizeBytes: number
  createdAt: string
  createdBy: string | null
  /** Kto właśnie zapisuje plik (agent sklepu albo osoba); `null`, gdy nikt. */
  claimedBy: string | null
  claimExpiresAt: string | null
  /** Ostatni nieudany zapis (np. agent: plik o tej nazwie już jest w folderze). */
  failedAt: string | null
  lastError: string | null
}

/**
 * Folder sklepu na stronie „Ścieżki folderów” (FolderPathResponse): `custom` = własna ścieżka sklepu, inaczej domyślna
 * aplikacji; `folder` = skrót ścieżki (ten sam folder = ten sam skrót); `path` i `defaultPath` tylko dla właściciela.
 */
export type FolderPath = {
  key: string
  custom: boolean
  folder: string
  path: string | null
  defaultPath: string | null
}

/** Stan agenta sklepu (AgentStatusResponse); `active` = sklep wybrał pracę przez agenta i agent jest online. */
export type AgentStatus = {
  enabled: boolean
  present: boolean
  online: boolean
  active: boolean
  name: string | null
  version: string | null
  machineName: string | null
  lastSeenAt: string | null
  /** Klucze folderów zapisu, które agent obsługuje. */
  folders: string[]
  /** Pilnowane foldery: `TRACEART`, `CTRLPRIX`, `ATHOS` i raporty importu `IMPORT_<raport>`. */
  watches: string[]
}

/**
 * Próba wgrania raportu przez agenta sklepu (AgentReportFileResponse). `INTERRUPTED`: przerwana restartem serwera
 * albo zerwaną wysyłką, plik pójdzie ponownie.
 */
export type AgentReportFile = {
  id: string
  kind: ImportReportKind
  fileName: string
  fileModified: string
  fileSize: number
  status: 'UPLOADING' | 'IMPORTING' | 'IMPORTED' | 'FAILED' | 'INTERRUPTED'
  error: string | null
  startedAt: string
  finishedAt: string | null
  removedFromDiskAt: string | null
}

/** Agent sklepu w Ustawieniach sklepu (StoreAgentResponse); `key` tylko zaraz po dodaniu. */
export type StoreAgent = {
  id: string
  name: string
  createdAt: string
  createdBy: string | null
  lastSeenAt: string | null
  lastVersion: string | null
  machineName: string | null
  machineUser: string | null
  online: boolean
  /** Preferowany na głównego agenta: odbiera tę rolę agentom niepreferowanym. */
  preferred: boolean
  /** Główny agent sklepu: pilnuje folderów i aktualizuje dane z Mercalys (pozostali tylko zapisują pliki). */
  leader: boolean
  deletedAt: string | null
  key: string | null
  /** ID AnyDeska komputera (RetiloDesk), gdy agent od 1.16.0 je zna. */
  anydeskId: string | null
  /** Komputer uruchomi AnyDeska na prośbę („Połącz zdalnie”): online, agent od 1.16.0 i AutoJob od 0.91. */
  remoteHelp: boolean
  /** Wyłączony na jakiś czas: utrzymuje kontakt, ale nie dostaje plików, makr ani roli głównego agenta. */
  pausedAt: string | null
  pausedBy: string | null
  /** Powolny komputer: makra czekają na nim dłużej. */
  slow: boolean
}

/** Kolektor sklepu (StoreCollectorResponse); `pairCode` tylko w odpowiedzi, która go utworzyła. */
export type StoreCollector = {
  id: string
  name: string
  createdAt: string
  createdBy: string | null
  pairedAt: string | null
  pairExpiresAt: string | null
  pairCode: string | null
  lastSeenAt: string | null
  lastVersion: string | null
  deviceName: string | null
  catalogSyncedAt: string | null
  /** Ma dane z ostatnich importów sklepu. */
  catalogCurrent: boolean
  /** Nowsza wersja programu, którą kolektor pobierze na podstawce (brak = ma najnowszą). */
  newVersion: string | null
  deletedAt: string | null
}

/**
 * Noce, w które kolektory sklepu łączą się z serwerem także od 22:00 do 5:00 (CollectorNightSyncResponse): daty
 * wieczorów RRRR-MM-DD, noc z datą D trwa od D 22:00 do 5:00 następnego dnia. Obie puste = zwykła przerwa nocna.
 */
export type CollectorNightSync = {
  firstNight: string | null
  lastNight: string | null
}

/** Dziennik wysłany z kolektora (CollectorLogResponse), bez treści. */
export type CollectorLog = {
  id: string
  programVersion: string | null
  sizeBytes: number
  uploadedAt: string
}

/** Drukarka Bluetooth sklepu dla kolektorów (StorePrinterResponse); `mac` 12 znaków bez dwukropków. */
export type StorePrinter = {
  id: string
  name: string
  mac: string
  model: string | null
  pin: string | null
  createdAt: string
  createdBy: string | null
  deletedAt: string | null
}

/** Lista zeskanowana na kolektorze (CollectorListResponse); bez protokołów = czeka na wybór. */
export type CollectorList = {
  id: string
  collectorName: string
  /** Nazwa listy z kolektora (własna albo z rejonów i ilości); null u list sprzed programu 1.11.0. */
  name: string | null
  startedAt: string | null
  receivedAt: string
  lineCount: number
  protocols: {
    id: string
    /** ORDER: zamówienie z artykułów listy (oznaczenie jak po protokole). */
    kind: CollectorListOutput
    fileName: string
    createdAt: string
    createdBy: string | null
  }[]
}

export type CollectorListOutput = ProtocolKind | 'ORDER' | 'INVENTORY' | 'SUPPLIER_RETURN'

/** Inwentaryzacja albo zamówienie z kolektora w historii: wgrane do Mercalys albo czekające na wgranie. */
export type CollectorFile = {
  id: string
  kind: 'INVENTORY' | 'ORDER'
  status: 'WAITING' | 'LOADED'
  /** Z list kolektora, z tabeli (wprowadzanie danych, Protokoły) albo z przeliczeń warzyw. */
  source: 'COLLECTOR' | 'TABLE' | 'PRODUCE_RECOUNT'
  note: string | null
  fileName: string | null
  createdAt: string
  createdBy: string | null
  loadedAt: string | null
  loadedBy: string | null
  lineCount: number
  /** Nazwy list z kolektora, z których powstał plik. */
  lists: string[]
  /** Wczytanie inwentaryzacji makrem; puste dla czekającej i dla zamówienia. */
  load: CollectorFileLoad | null
}

export type CollectorFileLoad = {
  jobId: string | null
  /** Stan makra; pusty, gdy plik wgrano bez makra (sam plik do folderu). */
  status: AgentMacroJob['status'] | null
  message: string | null
  /** Drugie wczytanie policzyłoby towar podwójnie: wolno, po sprawdzeniu w Mercalys albo wcale. */
  again: 'ALLOWED' | 'CONFIRM' | 'BLOCKED'
}

/** Inwentura prowadzona w Mercalys pod numerem {@code number}; trwa, dopóki nie ma {@code closedAt}. */
export type StoreInventory = {
  id: string
  number: number
  name: string | null
  startedAt: string
  /** Dzień zatrzymania stanów, RRRR-MM-DD. */
  stockDate: string
  /** Czas raportu, z którego są zatrzymane stany; puste, dopóki stany się zmieniają. */
  stockFrozenAt: string | null
  closedAt: string | null
  closedBy: string | null
  createdAt: string
  createdBy: string | null
}

export type InventoryDetails = {
  inventory: StoreInventory
  /** Raport, z którego są pokazywane stany; puste bez kartoteki. */
  stockReportAt: string | null
  files: CollectorFile[]
}

/** Ręczna zmiana policzonej ilości; {@code before} puste: artykuł nie był policzony. */
export type InventoryCorrection = {
  id: string
  before: number | null
  after: number
  change: number
  createdAt: string
  createdBy: string
}

export type InventoryArticles = {
  items: {
    /** ITM8, a bez niego EAN; wskazuje artykuł przy zmianie ilości. */
    code: string
    ean: string
    itm8: string | null
    name: string
    nomenclature: string | null
    /** Suma ze wszystkich wgranych list; puste = niepoliczony. */
    counted: number | null
    stock: number
    /** Policzone minus stan, w jednostce Mercalys (sztuka z czteropaka to 0,25). */
    difference: number
    /** W cenie zakupu netto; puste bez ceny w kartotece. */
    differenceValue: number | null
    parts: { fileId: string; quantity: number }[]
    corrections: InventoryCorrection[]
  }[]
  total: number
  /** Wszystkie pasujące do filtrów, nie tylko wczytana część. */
  summary: { shortCount: number; shortValue: number; overCount: number; overValue: number; netValue: number }
}

/** Ile artykułów ze stanem na plusie albo na minusie jest policzonych. */
export type InventoryProgressPart = { counted: number; total: number }

export type InventoryProgressGroup = {
  /** Puste: artykuły bez nomenklatury. */
  code: string | null
  name: string
  part: InventoryProgressPart
  /** Mięso, drób i garmaż: nie wchodzą do wyniku całego sklepu. */
  production: boolean
  groups: InventoryProgressGroup[]
}

export type InventoryProgress = {
  all: InventoryProgressPart
  /** Suma ilości: policzone i stan (na plusie minus na minusie). */
  quantity: { counted: number; stock: number }
  groups: InventoryProgressGroup[]
}

type InventoryFilterOption = { value: string; label: string; count: number }

export type InventoryFilterOptions = { brands: InventoryFilterOption[]; suppliers: InventoryFilterOption[] }

/** Wynik rejonu albo rodziny; brak i nadwyżka tylko z policzonych. */
export type InventoryNomenclature = {
  code: string | null
  name: string
  counted: number
  uncounted: number
  uncountedValue: number
  shortValue: number
  overValue: number
  netValue: number
  families: InventoryNomenclature[]
}

export type SupplierReturnStatus =
  'NEW' | 'REPORTED' | 'IN_PROGRESS' | 'ACCEPTED' | 'PARTIAL' | 'CORRECTED' | 'REJECTED'

export type SupplierReturnDocument = {
  id: string
  /** PZ = przyjęcie, WZ = korekta od dostawcy, PK = korekta błędu sklepu. */
  type: string
  number: string
  bonNumber: string
  documentDate: string | null
  supplierDocumentNumber: string | null
  purchaseValue: number | null
}

export type SupplierReturnInvoice = {
  id: string
  invoiceNumber: string
  issueDate: string | null
  netAmount: number | null
}

export type SupplierReturnSummary = {
  id: string
  status: SupplierReturnStatus
  source: 'COLLECTOR' | 'PROTOCOLS'
  supplier: { id: string; code: string | null; name: string; nip: string | null } | null
  note: string | null
  createdAt: string
  createdBy: string | null
  updatedAt: string
  lineCount: number
  totalQuantity: number
  /** Bony dostawy (PZ): towar ze zwrotu mógł przyjechać kilkoma dostawami. */
  deliveries: SupplierReturnDocument[]
  /** Bony korekt (WZ, PK). */
  corrections: SupplierReturnDocument[]
  /** Korekty z KSeF (kilka, gdy dostawca rozlicza zwrot kilkoma fakturami). */
  invoices: SupplierReturnInvoice[]
}

export type SupplierReturnDetails = {
  summary: SupplierReturnSummary
  items: CollectorListDetails
  /** Rozliczenie każdego wiersza `items.rows`. */
  lines: SupplierReturnLineState[]
  /** Zwrot rozliczają korekty z KSeF; fałsz = nie da się ich tu znaleźć, więc liczą się bony korekt. */
  ksefRequired: boolean
  /**
   * Które wiersze `items.rows` (od zera) są na każdym podpiętym bonie i na korekcie z KSeF (`id` dokumentu).
   * `readable`: fałsz = XML korekty nie jest jeszcze pobrany; `unlinkedPositions`: pozycje korekty spoza zwrotu.
   */
  matches: SupplierReturnMatch[]
  events: { kind: string; detail: string | null; createdAt: string; createdBy: string | null; automatic: boolean }[]
}

export type SupplierReturnMatch = {
  id: string
  rows: number[]
  amounts: SupplierReturnRowAmount[]
  readable: boolean
  unlinkedPositions: number
}

/**
 * Artykuł zwrotu: `quantity` do oddania (0 = nie oddajemy), `originalQuantity` z chwili utworzenia, `credited` na
 * korektach z KSeF, `onNotes` na bonach korekt, `missing` ile jeszcze bez korekty.
 */
export type SupplierReturnLineState = {
  id: string
  quantity: number
  originalQuantity: number
  credited: number
  onNotes: number
  missing: number
  settled: boolean
}

/** Pozycja korekty z KSeF: `quantity` oddana (puste: faktura jej nie podaje), `lineId` artykuł zwrotu, do którego trafia. */
export type SupplierReturnPosition = {
  key: string
  name: string
  code: string | null
  quantity: number | null
  price: number | null
  lineId: string | null
  manual: boolean
  linkedQuantity: number | null
}

/** `rows`: wiersze zwrotu (od zera, jak `lines[].row`) na tym dokumencie; `attached`: już podpięty do zwrotu. */
export type SupplierReturnDocumentCandidate = {
  document: SupplierReturnDocument
  common: number
  rows: number[]
  amounts: SupplierReturnRowAmount[]
  attached: boolean
}

/**
 * Artykuł zwrotu (wiersz `row`) na dokumencie: suma ilości ze znakiem (korekta zwykle na minus, w KSeF „po” minus
 * „przed korektą”) i cena zakupu netto; puste, gdy dokument ich nie podaje.
 */
export type SupplierReturnRowAmount = { row: number; quantity: number | null; price: number | null }

export type SupplierReturnCandidates = {
  lineCount: number
  lines: { row: number; itm8: string | null; ean: string | null; name: string; quantity: number }[]
  deliveries: SupplierReturnDocumentCandidate[]
  corrections: SupplierReturnDocumentCandidate[]
  /** `common` puste: XML korekty nie jest jeszcze pobrany. */
  invoices: {
    invoice: SupplierReturnInvoice
    common: number | null
    rows: number[]
    amounts: SupplierReturnRowAmount[]
    attached: boolean
  }[]
}

/** Zawartość wybranych list razem (CollectorListDetails). */
export type CollectorListDetails = {
  lists: CollectorList[]
  rows: {
    itm8: string
    ean: string
    name: string
    brand: string | null
    purchasePrice: number | null
    /** Zakup netto razy ilość. */
    purchaseValue: number | null
    salePrice: number | null
    saleValue: number | null
    marginPercent: number | null
    quantity: number
    /** Z czego powstała ilość, gdy skanowano inny kod niż główny (np. 8 puszek = 2 czteropaki). */
    scans: { code: string; entered: number; quantity: number }[]
    known: boolean
  }[]
  totalQuantity: number
  totalPurchaseValue: number
  totalSaleValue: number
}

/**
 * Promocje ustawione na kolektorze (CollectorPromotionResponse). `startDate` puste = od dziś, `macro`: zlecenie makra na
 * komputerze sklepu, `macroError`: dlaczego nie ruszyło, `labelsQueued`: cenówki po makrze czekają w kolejce plików.
 */
export type CollectorPromotion = {
  id: string
  collectorName: string
  startedAt: string | null
  receivedAt: string
  startDate: string | null
  endDate: string
  lineCount: number
  macroRequested: boolean
  /** Kroki makra to artykuły: `stepsDone` wpisane przed błędem, `resumable` = da się dokończyć w tej samej operacji. */
  macro: {
    id: string
    status: AgentMacroJob['status']
    message: string | null
    finishedAt: string | null
    stepsTotal: number
    stepsDone: number | null
    resumable: boolean
  } | null
  macroError: string | null
  labelsQueued: boolean
  insertedAt: string | null
  insertedBy: string | null
}

/** Promocje z kolektora z artykułami; ceny zwykłe, zakupu i marża z kartoteki z chwili odczytu. */
export type CollectorPromotionDetails = {
  promotion: CollectorPromotion
  rows: {
    itm8: string
    ean: string
    name: string
    brand: string | null
    regularPrice: number | null
    price: number
    discountPercent: number | null
    lastPurchasePrice: number | null
    marginPercent: number | null
    dateTo: string
    known: boolean
  }[]
}

export type AgentFeatureKey =
  | 'FILE_SAVING'
  | 'PRICE_FILES'
  | 'PRICE_CONTROL_FILES'
  | 'ATHOS'
  | 'PRODUCT_FILE_CLEANUP'
  | 'REPORTS'
  | 'REPORT_CLEANUP'
  | 'DATA_UPDATE'
  | 'PRODUCT_FILE_MACRO'
  | 'PRICE_CONTROL_MACRO'
  | 'CAD_PRIORITY_MACRO'
  | 'PLU_PRIORITY_MACRO'
  | 'PENDING_LABELS_MACRO'
  | 'MARKET_REPORTS_MACRO'
  | 'SALES_TODAY_MACRO'
  | 'CORRECTION_MACRO'
  | 'CORRECTION_MACRO_PRINT'
  | 'MEA_CODES_MACRO'
  | 'BASE_DELIVERY_MACRO'
  | 'REMOTE_MACROS'

/** Funkcja agenta włączona albo wyłączona w sklepie (AgentFeatureResponse). */
export type AgentFeature = { feature: AgentFeatureKey; enabled: boolean }

export type StoreAgents = {
  enabled: boolean
  agents: StoreAgent[]
  /** Wersja z paczki agenta w „Do pobrania”: agenty pobierają ją same, plik podmienia człowiek (brak = żadnej). */
  latestVersion: string | null
}

/** Dziennik sklepu (StoreEventResponse): zmiany przez API, odrzucone próby i problemy z logów backendu. */
export type StoreEventKind = 'ACTION' | 'FAILED' | 'SYSTEM'
export type StoreEventLevel = 'INFO' | 'WARN' | 'ERROR'

export type StoreEvent = {
  id: string
  occurredAt: string
  userId: string | null
  /** Pusty: zdarzenie bez zalogowanej osoby (zadanie w tle). */
  userName: string | null
  kind: StoreEventKind
  level: StoreEventLevel
  module: string | null
  moduleLabel: string
  method: string | null
  path: string | null
  status: number | null
  durationMs: number | null
  summary: string
  detail: string | null
}

export type StoreEventPage = { items: StoreEvent[]; hasMore: boolean }

export type StoreEventFilters = {
  modules: { key: string; label: string }[]
  users: { id: string; name: string }[]
}

export type TaskPriority = 'NORMAL' | 'URGENT'
export type TaskStatus = 'OPEN' | 'DONE' | 'ACCEPTED'

export type TaskPerson = { id: string; displayName: string }

/** Pozycja zadania: artykuł z danymi z chwili zlecenia, do odhaczenia. */
export type TaskItem = {
  id: string
  itm8: string | null
  ean: string | null
  name: string
  details: string | null
  checked: boolean
  checkedAt: string | null
  checkedByName: string | null
  note: string | null
}

/** Zadanie sklepu: {@code canManage} = zlecający (zmienia, przyjmuje), {@code canComplete} = wykonawca. */
export type StoreTask = {
  id: string
  title: string
  description: string | null
  dueDate: string | null
  priority: TaskPriority
  status: TaskStatus
  /** Wykonawca; `null` przy zadaniu dla całego sklepu (`forStore`). */
  assignee: TaskPerson | null
  /** Zadanie dla całego sklepu: wykonuje ktokolwiek z dostępem do sklepu. */
  forStore: boolean
  /** Zlecenie kilku osobom naraz: każda ma swoją kopię, tu postęp wszystkich. */
  group: TaskGroup | null
  createdBy: TaskPerson | null
  createdAt: string
  sourceKind: string | null
  sourceLabel: string | null
  /** Ścieżka widoku w aplikacji (z filtrami), z którego zadanie powstało. */
  sourceUrl: string | null
  doneBy: TaskPerson | null
  doneAt: string | null
  doneComment: string | null
  acceptedAt: string | null
  returnComment: string | null
  items: TaskItem[]
  /** Zrzuty ekranu i zdjęcia (z dorysowanymi oznaczeniami). */
  attachments: TaskAttachment[]
  itemCount: number
  checkedCount: number
  canManage: boolean
  canComplete: boolean
}

/** Zrzut albo zdjęcie przy zadaniu; {@code canRemove}: zalogowany je dodał albo zarządza zadaniem. */
export type TaskAttachment = {
  id: string
  fileName: string
  contentType: string
  sizeBytes: number
  createdAt: string
  createdByName: string | null
  canRemove: boolean
}

export type TaskEventKind =
  | 'CREATED'
  | 'EDITED'
  | 'ITEM_CHECKED'
  | 'ITEM_UNCHECKED'
  | 'DONE'
  | 'UNDONE'
  | 'ACCEPTED'
  | 'RETURNED'
  | 'DELETED'
  | 'RESTORED'
  | 'ATTACHMENT_ADDED'
  | 'ATTACHMENT_REMOVED'
  | 'ATTACHMENT_RESTORED'

export type TaskEvent = { id: string; kind: TaskEventKind; userName: string | null; at: string; comment: string | null }

export type TaskAssignee = { id: string; displayName: string; roleName: string }

/** `storeOpen`: otwarte zadania całego sklepu. */
export type TaskCounts = { open: number; waiting: number; storeOpen: number }

export type TaskGroup = {
  id: string
  total: number
  done: number
  members: { taskId: string; person: TaskPerson | null; status: TaskStatus }[]
}

/** Zgłoszenie poprawki albo błędu (przycisk w nagłówku, lista u właściciela). */
export type FeedbackKind = 'BUG' | 'IMPROVEMENT'
export type FeedbackStatus = 'NEW' | 'IN_PROGRESS' | 'DONE' | 'REJECTED'

export type FeedbackReport = {
  id: string
  kind: FeedbackKind
  status: FeedbackStatus
  description: string
  pageUrl: string | null
  pageLabel: string | null
  userAgent: string | null
  storeId: string | null
  storeNumber: string | null
  storeName: string | null
  createdByName: string | null
  createdAt: string
  ownerNote: string | null
  statusChangedByName: string | null
  statusChangedAt: string | null
  attachments: { id: string; fileName: string; contentType: string; sizeBytes: number }[]
}

export type FeedbackCounts = { fresh: number; inProgress: number; done: number; rejected: number }

// ---------------------------------------------------------------- czat

/** `SYSTEM`: rozmowa „Retilo”, w której aplikacja pisze o sprawach do załatwienia. */
export type ChatKind = 'STORE' | 'GROUP' | 'DIRECT' | 'SYSTEM'

export type ChatPerson = { id: string; name: string; avatarUrl: string | null }

export type ChatLastMessage = {
  authorId: string | null
  authorName: string | null
  /** Treść skrócona; `null` przy cofniętej albo samych plikach. */
  preview: string | null
  attachmentCount: number
  /** Zdjęcia wśród załączników i GIF-y wśród zdjęć (podpis „zdjęcie” / „GIF” zamiast „plik”). */
  imageCount?: number
  gifCount?: number
  videoCount?: number
  /** Długość wiadomości głosowej (milisekundy). */
  voiceMs?: number | null
  poll?: boolean
  /** Ptaszki, tylko przy mojej wiadomości. */
  status?: ChatMessageStatus | null
  retracted: boolean
  createdAt: string
}

/** Wysłana, doszła do wszystkich, wyświetlona przez wszystkich. */
export type ChatMessageStatus = 'SENT' | 'DELIVERED' | 'READ'

/** Po wymianie albo usunięciu logo czatu: `previousLogoId` do „Przywróć”. */
export type ChatLogoChange = { conversation: ChatConversation; previousLogoId: string | null }

export type ChatConversation = {
  id: string
  kind: ChatKind
  storeId: string | null
  storeNumber: string | null
  storeName: string | null
  name: string | null
  /** Druga osoba rozmowy dwóch osób. */
  peer: ChatPerson | null
  memberCount: number
  lastMessage: ChatLastMessage | null
  lastMessageAt: string | null
  unread: number
  /** Nieprzeczytane wiadomości, które mnie oznaczają (@osoba, @dział, @wszyscy). */
  unreadMentions: number
  /** Czat bieżącego sklepu (albo rozmowa z osobą z tego sklepu): na górze listy. */
  local: boolean
  canManage: boolean
  /** Nazwę i logo czatu sklepu albo grupy zmienia zarządzający czatem. */
  canEdit: boolean
  /** Logo czatu sklepu albo grupy; `null` = ikona. */
  logoUrl: string | null
  /** Układ listy mojego konta: przypięta u góry, w archiwum, ręcznie oznaczona jako nieprzeczytana. */
  pinned: boolean
  archived: boolean
  markedUnread: boolean
  /** W grupie piszą tylko osoby, które nią zarządzają; `canPost` = czy ja mogę. */
  adminsOnly: boolean
  canPost: boolean
  /** Rozmowa z samym sobą (notatki). */
  self: boolean
}

export type ChatAttachment = {
  id: string
  kind: 'FILE' | 'IMAGE' | 'VIDEO' | 'AUDIO'
  fileName: string
  contentType: string
  sizeBytes: number
  /** Wymiary zdjęcia z jego nagłówka (miejsce na nie przed wczytaniem); bez nich `null`. */
  width: number | null
  height: number | null
  /** Zdjęcie i film wygasają po tygodniu; potem zostaje tylko „Zdjęcie wygasło”. */
  expiresAt: string | null
  /** Wiadomość głosowa: długość i kształt fali (liczby 0-100 po przecinku). */
  durationMs?: number | null
  waveform?: string | null
}

export type ChatMessage = {
  id: string
  authorId: string | null
  authorName: string | null
  authorAvatarUrl: string | null
  /** Przy cofniętej `null` (poza moderatorem, który widzi treść na szaro). */
  body: string | null
  createdAt: string
  retracted: boolean
  retractedAt: string | null
  retractedByName: string | null
  attachments: ChatAttachment[]
  /** Oznaczenia w treści, każde jako `@label`. */
  mentions: ChatMention[]
  /** Wiadomość oznacza mnie (osobiście, moim działem albo @wszyscy). */
  mentionsMe: boolean
  canRetract: boolean
  canRestore: boolean
  /** Wiadomość, na którą ta odpowiada (podgląd nad treścią). */
  replyTo: ChatReply | null
  /** Identyfikator nadany przez nadawcę przed wysłaniem (kolejka bez sieci łączy po nim swoją wiadomość). */
  clientId?: string | null
  /** Reakcje emotkami, w kolejności pierwszej reakcji. */
  reactions: ChatReaction[]
  /** Wysłany kontakt: karta osoby z „Napisz” (odbiorca może napisać także do osoby z innego sklepu). */
  contact?: ChatPerson | null
  editedAt?: string | null
  forwarded?: boolean
  /** Informacja o zmianie w grupie (kto kogo dodał, nowa nazwa), a nie wiadomość osoby. */
  system?: boolean
  /** Moja gwiazdka. */
  starred?: boolean
  poll?: ChatPoll | null
  /** Do kiedy mogę zmienić treść; `null` = nie mogę. */
  editableUntil?: string | null
  /** Sprawy do załatwienia (rozmowa „Retilo”); treść wiadomości mówi to samo zwykłym tekstem. */
  notice?: ChatNotice | null
}

/** `canFinish`: sprawę można oznaczyć ręcznie jako zrobioną, `canReopen`: cofnąć to oznaczenie. */
export type ChatNotice = {
  kind: string
  storeId: string
  storeNumber: string
  title: string
  /** Strona z listą takich spraw. */
  url: string
  /** Załatwia się ją na komputerze. */
  computerOnly: boolean
  items: ChatNoticeItem[]
  /** Kiedy załatwiono ostatnią ze spraw; `null` = jakaś czeka. */
  doneAt: string | null
  doneBy: string | null
  canFinish: boolean
  canReopen: boolean
}

export type ChatNoticeItem = {
  id: string
  label: string
  detail: string | null
  url: string
  doneAt: string | null
  doneBy: string | null
  /** Ponowienie już czeka albo działa na komputerze sklepu. */
  progress?: string | null
  /** Ponowienie tego, co stanęło; `null` = nie da się z wiadomości. */
  retry?: ChatNoticeRetry | null
}

/** `path` po `/stores/{storeId}/`, `confirm`: o co zapytać przed wysłaniem. */
export type ChatNoticeRetry = { path: string; label: string; confirm: string | null }

/** Ankieta: pytanie jest treścią wiadomości, `voters` = ile osób zagłosowało. */
export type ChatPoll = { multiple: boolean; voters: number; options: ChatPollOption[] }

export type ChatPollOption = { id: string; label: string; mine: boolean; votes: ChatPerson[] }

/** Wiadomość z gwiazdką razem z rozmową, w której stoi. */
export type ChatStarred = { conversationId: string; message: ChatMessage }

/** Wiadomość przypięta u góry rozmowy. */
export type ChatPin = {
  messageId: string
  authorName: string | null
  preview: string
  pinnedByName: string | null
  pinnedAt: string
  expiresAt: string
}

/** Reakcja emotką: ile osób, czy jestem wśród nich i kto (podpowiedź). */
export type ChatReaction = { emoji: string; count: number; mine: boolean; names: string[] }

export type ChatReply = {
  id: string
  authorId: string | null
  authorName: string | null
  /** Przy cofniętej `null`. */
  preview: string | null
  attachmentCount: number
  retracted: boolean
  /** Pierwszy załącznik: rodzaj, długość głosówki i zdjęcie do miniatury (gdy nie wygasło). */
  attachmentKind?: ChatAttachment['kind'] | null
  durationMs?: number | null
  imageId?: string | null
}

/** Profil osoby w czacie: nick, opis i telefon wpisała sama, ranga i stanowisko są ze sklepu. */
export type ChatProfile = {
  id: string
  name: string
  avatarUrl: string | null
  nickname: string | null
  about: string | null
  phone: string | null
  rankName: string | null
  position: string | null
  lastSeenAt: string | null
  online: boolean
  /** Mój profil (do edycji). */
  me: boolean
}

/** Motyw czatu (tło rozmowy) konta, ten sam w przeglądarce i w telefonie. */
export type ChatTheme = 'DEFAULT' | 'SAND' | 'MINT' | 'SKY' | 'LAVENDER' | 'ROSE' | 'PEACH' | 'SLATE' | 'DOODLE'

/** Panel informacji o rozmowie (jak w WhatsAppie): grupa z opisem i członkami albo osoba ze wspólnymi grupami. */
export type ChatInfo = {
  conversation: ChatConversation
  description: string | null
  /** Członkowie grupy i czatu sklepu (ja na górze); w rozmowie dwóch osób pusto. */
  members: ChatMember[]
  media: { images: number; files: number; recent: ChatMediaItem[] }
  /** Profil drugiej osoby w rozmowie dwóch osób. */
  peer: ChatProfile | null
  commonGroups: ChatCommonGroup[]
  /** Wyciszona rozmowa, a w rozmowie dwóch osób wyciszona osoba. */
  muted: boolean
  /** Do kiedy wyciszona; `null` = na zawsze. */
  mutedUntil?: string | null
  theme: ChatTheme
}

export type ChatMember = {
  id: string
  name: string
  avatarUrl: string | null
  rankName: string | null
  online: boolean
  me: boolean
}

export type ChatMediaItem = {
  attachment: ChatAttachment
  messageId: string
  authorId: string | null
  authorName: string | null
  createdAt: string
}

export type ChatCommonGroup = { conversation: ChatConversation; memberNames: string[]; memberCount: number }

export type ChatSearchHit = {
  messageId: string
  authorId: string | null
  authorName: string | null
  preview: string
  createdAt: string
  conversationId: string
}

/** Kiedy przeglądarka gra dźwięk nowej wiadomości. */
export type ChatSound = 'NONE' | 'MENTIONS' | 'ALL'

/** Dźwięk nowej wiadomości (syntezowany w przeglądarce, `features/chat/sounds.ts`). */
export type ChatTone =
  | 'CHIME'
  | 'DROP'
  | 'PING'
  | 'MARIMBA'
  | 'BELL'
  | 'KNOCK'
  | 'POP'
  | 'BLIP'
  | 'HARP'
  | 'XYLOPHONE'
  | 'GLASS'
  | 'RISE'
  | 'DING_DONG'
  | 'CHIRP'
  | 'CUSTOM'

/** Własny dźwięk konta; `url` zmienia się z każdym plikiem. */
export type ChatCustomSound = { id: string; name: string; url: string }

export type ChatSoundChange = { settings: ChatSettings; previousSoundId: string | null }

export type ChatSettings = {
  /** Wyłączone: inni nie widzą moich odczytów, a ja nie widzę ich (w obie strony). */
  readReceipts: boolean
  sound: ChatSound
  tone: ChatTone
  customSound: ChatCustomSound | null
  mutedUsers: ChatPerson[]
  mutedConversations: string[]
  /** Rozmowy z archiwum nie powiadamiają (poza oznaczeniem i odpowiedzią). */
  archivedConversations: string[]
  /** Kiedy skończy się najbliższe wyciszenie na czas. */
  nextUnmuteAt: string | null
}

export type ChatThread = {
  conversation: ChatConversation
  members: ChatPerson[]
  moderator: boolean
  messages: ChatMessage[]
  hasMore: boolean
  reads: { userId: string; lastReadAt: string }[]
  typing: ChatPerson[]
  /** Działy członków rozmowy do oznaczenia (@dział). */
  departments: ChatMentionDepartment[]
  /** `@wszyscy`: w czacie całego sklepu tylko zarządzający czatem. */
  canMentionAll: boolean
  /** Motyw czatu (tło rozmowy) wybrany przez konto. */
  theme: ChatTheme
  /** Do kiedy wiadomości doszły do osoby (szare podwójne ptaszki). */
  deliveries: { userId: string; at: string }[]
  pins: ChatPin[]
  canPin: boolean
}

export type ChatMention = { kind: 'USER' | 'ALL' | 'DEPARTMENT'; id: string | null; label: string }

export type ChatMentionDepartment = { id: string; name: string; memberCount: number }

export type ChatWorking = {
  userId: string
  name: string
  avatarUrl: string | null
  position: string | null
  start: string | null
  end: string | null
  /** Odbite wejście; `null` = jeszcze się nie odbiła albo brak dostępu do Czasu pracy (`ChatPeople.hours`). */
  since: string | null
  /** Odbita karta (także bez dostępu do godzin). */
  punched: boolean
  lastSeenAt: string | null
  online: boolean
}

export type ChatOther = {
  userId: string
  name: string
  avatarUrl: string | null
  rankName: string | null
  lastSeenAt: string | null
  online: boolean
}

/** `hours`: godziny zmian i odbić tylko z dostępem do Czasu pracy. */
export type ChatPeople = { hours: boolean; working: ChatWorking[]; others: ChatOther[] }

/** Komputer sklepu z agentem: czy może teraz wykonać makro (`reason` = dlaczego nie), `free` = nikt na nim nie pracuje. */
export type AgentComputer = {
  id: string
  name: string
  machineName: string | null
  online: boolean
  available: boolean
  free: boolean
  idleSeconds: number | null
  reason: string | null
}

/** Komputer wybrany w sklepie dla rodzaju makra (`agentId` pusty: wybiera serwer, najpierw preferowany). */
export type AgentMacroComputerChoice = { kind: AgentMacroJob['kind']; agentId: string | null }

/** Makro zlecone na wolnym komputerze sklepu. */
export type AgentMacroJob = {
  id: string
  kind:
    | 'ITM8_COLLECT'
    | 'ITM8_APPLY'
    | 'MEA_CODES'
    | 'BASE_RECEIVE'
    | 'BASE_CLOSE'
    | 'PRODUCT_FILES'
    | 'PRICE_CONTROL'
    | 'CAD_PRIORITY'
    | 'PROMO_ENTRY'
    | 'INVOICE_CLOSE'
    | 'DATA_UPDATE'
    | 'PENDING_LABELS'
    | 'PLU_CARD'
    | 'CORRECTION'
    | 'DEPOSIT'
    | 'PLU_PRIORITY'
    | 'PRO_IMPORT'
    | 'PLU_CODES'
    | 'REGULAR_PRICE'
    | 'PROTOCOL'
    | 'INVENTORY_LOAD'
    | 'MARKDOWN'
    | 'CODE_LINK'
    | 'SALE_FIX'
    | 'STOCK_TRANSFER'
    | 'ARTICLE_DELETE'
    | 'SUPPLIER_ORIGIN'
    | 'BASE_CARDS'
    | 'MARKET_REPORTS'
    | 'SALES_TODAY'
  title: string
  /** `QUEUED`: czeka w kolejce sklepu (trwa inne makro albo żaden komputer nie jest wolny), rusza samo. */
  status: 'QUEUED' | 'OFFERED' | 'RUNNING' | 'DONE' | 'FAILED' | 'NO_COMPUTER' | 'CANCELLED'
  computer: string | null
  requestedBy: string
  createdAt: string
  offeredAt: string | null
  startedAt: string | null
  finishedAt: string | null
  countdownSeconds: number
  /** Komputery, na których ktoś anulował odliczanie albo które nie odpowiedziały. */
  declined: string[]
  message: string | null
  /** Kody ITM8 zebrane przez „Zbierz brakujące ITM8”, a przy dostawie z bazy `dostawca=nr zamówienia`. */
  codes: string[]
  itemCount: number
  /** Numer bonu z bazy przy makrach dostawy. */
  reference: string | null
  /** Miejsce w kolejce sklepu (1 = następne), tylko przy `QUEUED`. */
  queuePosition: number | null
  /** Dlaczego zlecenie jeszcze czeka. */
  waitReason: string | null
  /** Kroki makra (pliki, kody, karty); 0 = makro bez kroków. */
  stepsTotal: number
  /** Kroki skończone przed błędem (AutoJob od 0.89); `null` = nie wiadomo. */
  stepsDone: number | null
  /** Nieudane makro da się wznowić od kroku `stepsDone + 1` (`resumeMacro`). */
  resumable: boolean
}

/** Trwające i ostatnie makra sklepu (od najnowszego) i trwająca aktualizacja danych z Mercalys. */
/** Oczekujące etykiety i ceny na kasy co godzinę: następny start automatu (`null`, gdy wyłączone w Funkcjach agenta). */
export type PendingLabelsStatus = {
  enabled: boolean
  running: boolean
  nextAt: string | null
  /** Po 2 błędach w dniu automat czeka do jutra. */
  pausedToday: boolean
  lastStatus: AgentMacroJob['status'] | null
  lastFinishedAt: string | null
}

/** Raport z programu kasowego Market: 521 sprzedaż godzinowa, 517 zmiany cen na kasie. */
export type MarketReportKind = 'HOURLY_SALES' | 'PRICE_CHANGES'

/** Stan raportów z Marketu w sklepie (MarketStatus); hasło nie wraca do przeglądarki. */
export type MarketStatus = {
  configured: boolean
  login: string | null
  updatedAt: string | null
  updatedBy: string | null
  enabled: boolean
  /** Po 3 makrach bez żadnego raportu automat czeka do jutra. */
  pausedToday: boolean
  /** Minuta godziny (1-15), w której sklep pobiera sprzedaż godzinową i wysyła ceny na kasy. */
  minute: number
  minPlayerVersion: string
  minAgentVersion: string
  reports: {
    report: MarketReportKind
    firstDay: string | null
    lastDay: string | null
    lastImportedAt: string | null
    waiting: number
    failed: { day: string; error: string | null }[]
  }[]
}

export type HourlyTotals = { customers: number; gross: number; basket: number | null }

/** Sprzedaż godzinowa dnia i dnia porównania (HourlySalesReport). */
export type HourlySales = {
  day: string
  previousDay: string
  /** Pusty: raportu za ten dzień jeszcze nie ma. */
  importedAt: string | null
  complete: boolean
  previousAvailable: boolean
  /** Pierwsza godzina, której jeszcze nie ma w całości; 24 = cały dzień. */
  comparableUntil: number
  hours: {
    hour: number
    customers: number | null
    gross: number | null
    basket: number | null
    previousCustomers: number | null
    previousGross: number | null
    previousBasket: number | null
  }[]
  total: HourlyTotals
  comparable: HourlyTotals
  previousComparable: HourlyTotals
}

/** Panel „Dzisiaj” na pulpicie (TodayPanel). */
export type TodayPanel = {
  day: string
  previousDay: string
  /** Sklep pobiera sprzedaż w trakcie dnia; inaczej panelu nie ma. */
  expected: boolean
  tills: {
    importedAt: string
    total: HourlyTotals
    /** Godzina, do której porównanie obejmuje oba dni. */
    until: number
    comparable: HourlyTotals | null
    previousComparable: HourlyTotals | null
  } | null
  departmentsAt: string | null
  departments: {
    code: string
    name: string | null
    gross: number
    share: number | null
    previousShare: number | null
  }[]
}

type TodaySalesFigures = {
  name: string | null
  quantity: number
  gross: number
  marginValue: number
  marginPercent: number | null
  share: number | null
  previousGross: number
  previousShare: number | null
}

/** Rejon, rodzina albo podrodzina; pusty kod = bez nomenklatury. */
export type TodaySalesLine = TodaySalesFigures & { code: string; children: TodaySalesLine[] }

export type TodaySalesArticle = TodaySalesFigures & { itm8: string; ean: string | null }

/** Sprzedaż trwającego dnia po nomenklaturze (TodaySalesReport); {@code day} pusty = jeszcze nic nie pobrano. */
export type TodaySales = {
  day: string | null
  /** Czas sklepu, bez strefy. */
  generatedAt: string | null
  previousDay: string | null
  previousAvailable: boolean
  total: TodaySalesLine | null
  regions: TodaySalesLine[]
}

/** Zmiany cen na kasie (TillPriceChangesReport). */
export type TillPriceChanges = {
  from: string
  to: string
  cashiersVisible: boolean
  missingDays: string[]
  manualChanges: number
  manualValue: number
  hiddenTobacco: number
  fixes: {
    ean: string
    itm8: string | null
    name: string
    priceBefore: number
    priceAfter: number
    receipts: number
    cashiers: number
    quantity: number
    value: number
    lastDay: string
    currentPrice: number | null
    corrected: boolean
  }[]
  lines: {
    soldAt: string
    till: string
    receipt: string
    cashier: string | null
    ean: string
    itm8: string | null
    name: string
    quantity: number
    priceBefore: number
    priceAfter: number
    value: number
    method: string
  }[]
  promoChanges: number
  promoValue: number
  promos: {
    ean: string
    itm8: string | null
    name: string
    changes: number
    quantity: number
    value: number
  }[]
}

export type AgentActivity = {
  jobs: AgentMacroJob[]
  update: { computer: string; startedAt: string } | null
  /** Pliki nowych artykułów czekające na makro (jeszcze bez zlecenia, np. trwa inne makro); `null` = nic nie czeka. */
  waitingFiles: { count: number; since: string; requestedBy: string; fileNames: string[] } | null
  /**
   * Makro nowych artykułów stanęło i dostawcy z bazy mogą mieć jeszcze Pochodz. 2: inne makra sklepu czekają.
   * `restoring`: makro przywracające czeka albo działa; `null` = nic nie jest wstrzymane.
   */
  supplierOrigin: { suppliers: string[]; since: string; restoring: boolean } | null
}

/** Grupa listy artykułów: {@code level} 1 rejon, 2 rodzina, 3 podrodzina; pusty kod = bez nomenklatury. */
export type ArticleListGroup = {
  code: string
  level: 1 | 2 | 3
  name: string | null
  count: number
  stockValue: number
  stockSaleValue: number
}

export type ArticleListItem = {
  itm8: string
  ean: string | null
  name: string | null
  brand: string | null
  catalogSupplier: string | null
  regionCode: string | null
  regionName: string | null
  familyCode: string | null
  familyName: string | null
  subfamilyCode: string | null
  subfamilyName: string | null
  stock: number | null
  rotation: number | null
  purchasePrice: number | null
  salePrice: number | null
  vatRate: number | null
  marginPercent: number | null
  stockValue: number | null
  stockSaleValue: number | null
  unit: string | null
  netContent: number | null
  caseSize: number | null
  active: boolean
  depositCode: number | null
  kind: string | null
  dlv: number | null
  cnCode: string | null
  cadencier: boolean
  cadencierPrice: number | null
  promoPrice: number | null
  promoFrom: string | null
  promoTo: string | null
  lastDeliveryDate: string | null
  lastSupplierCode: string | null
  lastSupplierName: string | null
  inLastReport: boolean
}

export type ArticleListOption = { value: string; label: string; count: number }

/** Lista artykułów po filtrach: {@code items} to podgląd (najwyżej {@code shownLimit}), liczby i grupy z całości. */
export type ArticleListReport = {
  storeNumber: string
  storeName: string
  stockReportGeneratedAt: string | null
  itemCount: number
  stockValue: number
  stockSaleValue: number
  shownLimit: number
  groups: ArticleListGroup[]
  items: ArticleListItem[]
  options: {
    brands: ArticleListOption[]
    suppliers: ArticleListOption[]
    units: ArticleListOption[]
    kinds: ArticleListOption[]
    vatRates: ArticleListOption[]
    /** Kody kaucji z nazwą z listy opakowań zwrotnych. */
    deposits: ArticleListOption[]
  }
}

/** Receptury garmażu: artykuł kartoteki, do którego przypięto nazwę wyrobu albo składnika. */
export type RecipeArticle = {
  linkId: string
  productId: string
  itm8: string
  ean: string | null
  name: string
  brand: string | null
  /** Cena na półce (z kartoteki). */
  salePrice: number | null
}

export type RecipeUnit = 'kg' | 'g' | 'szt' | 'l' | 'ml'

export type RecipeSummary = {
  id: string
  name: string
  sourceNumber: number | null
  /** Numer kodu na formularzu karty HACCP (kod W + 4 cyfry). */
  cardCode: number
  onForm: boolean
  batchYield: number | null
  chamberTemperature: number | null
  coreTemperature: number | null
  trialDays: number | null
  itemCount: number
  unlinkedItemCount: number
  /** Składniki z nietypową ilością do sprawdzenia (np. więcej niż cała partia). */
  anomalyCount: number
  article: RecipeArticle | null
}

export type RecipeItem = {
  id: string
  name: string
  quantity: number
  unit: RecipeUnit
  article: RecipeArticle | null
  anomaly: string | null
  /** Cena przypiętego artykułu: zapamiętana w kalkulacji albo aktualna; pusta bez artykułu. */
  price: PriceProduct | null
}

export type Recipe = {
  id: string
  name: string
  sourceNumber: number | null
  cardCode: number
  onForm: boolean
  batchYield: number | null
  chamberTemperature: number | null
  coreTemperature: number | null
  mercalysFactor: number | null
  trialDays: number | null
  updatedAt: string
  article: RecipeArticle | null
  items: RecipeItem[]
  vatRate: number
  targetMarkup: number | null
  manualPrice: number | null
  laborMinutes: number | null
  laborRate: number | null
  /** Kalkulacja w Kalkulatorze cen, gdy wyrób ma artykuł. */
  calculation: PriceCalculationSummary | null
  /** Czemu receptura nie prowadzi kalkulacji (np. artykuł ma kalkulację innej receptury). */
  calculationNote: string | null
}

export type RecipeIngredient = {
  nameKey: string
  name: string
  recipeCount: number
  article: RecipeArticle | null
}

export type RecipeImportResult = {
  created: number
  skipped: number
  itemCount: number
  anomalyRecipes: number
  skippedNames: string[]
  warnings: string[]
  recipeIds: string[]
}

export type RecipeLinkResult = {
  article: RecipeArticle
  previousLinkId: string | null
}

export type RecipeProduct = {
  itm8: string
  ean: string | null
  name: string
  brand: string | null
}

/** Własny numer dostawcy surowca w numerze partii (PAPAJ 1, GOBARTO 2…). */
export type MeatSupplierNumber = {
  supplierId: string
  supplierCode: string | null
  supplierName: string
  number: number
}

/** Rozchód surowca albo przyprawy w wyrobie na karcie HACCP; `batchNumber` pusty = brak partii. */
export type ButcherCardItem = {
  id: string
  name: string
  meat: boolean
  quantity: number
  unit: RecipeUnit
  itm8: string | null
  productName: string | null
  batchNumber: string | null
}

export type ButcherCardLine = {
  id: string
  recipeId: string
  name: string
  sourceNumber: number | null
  productQuantity: number
  meatQuantity: number
  chamberTemperature: number | null
  coreTemperature: number | null
  trialDays: number | null
  productionBatch: string
  expiryDate: string | null
  missingBatches: number
  items: ButcherCardItem[]
}

export type ButcherCard = {
  id: string
  productionDate: string
  missingBatches: number
  lines: ButcherCardLine[]
  createdBy: string | null
  createdAt: string
  updatedBy: string | null
  updatedAt: string
  deletedAt: string | null
}

export type ButcherCardSummary = {
  id: string
  productionDate: string
  lineCount: number
  productQuantity: number
  missingBatches: number
  createdBy: string | null
  createdAt: string
}

/** Składnik receptur rzeźni z bieżącą partią (najnowsze przyjęcie do dziś). */
export type RawBatch = {
  nameKey: string
  name: string
  recipeCount: number
  meat: boolean
  itm8: string | null
  productName: string | null
  batchNumber: string | null
  deliveryDate: string | null
  deliveryId: string | null
  documentNumber: string | null
  supplierName: string | null
}

/** Przyjęcie dostaw (DeliveryResponse). `status`: NEW, CONFIRMED albo CANCELLED (anulowana, da się przywrócić). */
/** `INVOICE`: bez zgłoszenia, dostawę utworzyła faktura z KSeF dostawcy „z faktur” (piekarnia). */
export type DeliveryKind = 'DOCUMENT' | 'COURIER' | 'INVOICE'
/** Tylko zwykła dostawa (`STANDARD`) idzie do wprowadzenia; reszta ma własne zakładki. */
export type DeliveryCategory = 'STANDARD' | 'COST' | 'FREE' | 'BASE'
export type DeliveryStatus = 'NEW' | 'CONFIRMED' | 'CANCELLED'
export type DeliveryPhotoKind = 'DOCUMENT' | 'PALLET' | 'PARCEL'
export type DiscrepancyResolution = 'CORRECTION' | 'REDUCED_INVOICE'

export type IntakeDelivery = {
  id: string
  kind: DeliveryKind
  category: DeliveryCategory
  status: DeliveryStatus
  supplier: { id: string; code: string | null; name: string; nip: string | null } | null
  supplierName: string | null
  supplierNip: string | null
  supplierRecognized: boolean
  documentNumber: string | null
  documentDate: string | null
  description: string | null
  quantitiesMatch: boolean
  discrepancyNote: string | null
  discrepancyResolution: DiscrepancyResolution | null
  chilledTemperature: number | null
  frozenTemperature: number | null
  /** Temperatura poza normą przyjęcia (chłodzone do 8 °C, mrożone do -15 °C). */
  temperatureAlert: boolean
  /**
   * `path` = adres zdjęcia (`/api/...`); `null` po 60 dniach (zdjęcie usunięte). `rotation`: o ile stopni w prawo
   * obrócić je przy pokazywaniu (0, 90, 180, 270).
   */
  photos: { id: string; kind: DeliveryPhotoKind; path: string | null; expiresAt: string; rotation: number }[]
  createdBy: string
  createdAt: string
  confirmedBy: string | null
  confirmedAt: string | null
  cancelledBy: string | null
  cancelledAt: string | null
  /** Ta osoba może potwierdzić (inna niż zgłaszający); EDIT sprawdza front. */
  canConfirm: boolean
  progress: DeliveryProgress
}

/** Etap drogi dostawy do wprowadzenia (stan wprowadzania przez serwer albo czekanie na fakturę). */
export type DeliveryStage =
  | 'NEW'
  | 'CANCELLED'
  | 'WAITING_INVOICE'
  /** Ten sam dokument zgłoszony drugi raz (patrz `DeliveryProgress.duplicate`). */
  | 'DUPLICATE'
  /** WZ jest na fakturze, którą ma inna dostawa (patrz `DeliveryProgress.sharedInvoice`). */
  | 'SHARED_INVOICE'
  | 'WAITING_CORRECTION'
  | 'ALREADY_ENTERED'
  | 'READY'
  | 'PREVIEW'
  | 'SAVING'
  | 'WAITING_ARTICLES'
  | 'WAITING_PRICES'
  | 'CLOSE_QUEUED'
  | 'CLOSING'
  | 'ENTERED'
  | 'FAILED'
  | 'MANUAL'

export type DeliveryInvoiceRef = {
  id: string
  invoiceNumber: string
  issueDate: string
  netAmount: number
  grossAmount: number
}

export type DeliveryProgress = {
  stage: DeliveryStage
  invoice: DeliveryInvoiceRef | null
  correction: DeliveryInvoiceRef | null
  invoiceLinkedManually: boolean
  /** Faktura wybrana przez AI ze zdjęcia dokumentu (kilka faktur dostawcy z tych samych dni). */
  invoicePickedByAi: boolean
  /** Uzasadnienie AI: przy wybranej fakturze albo powód, dla którego żadnej nie wybrało. */
  invoiceAiReason: string | null
  entryError: string | null
  entryAuto: boolean
  entryEdits: number | null
  enteredAt: string | null
  autoEntry: boolean
  /** Błąd po zapisie pliku XML: „Wygeneruj XML ponownie”. */
  xmlRegenerable: boolean
  /** Inna dostawa sklepu z tym samym numerem dokumentu (zgłoszona wcześniej albo już z fakturą). */
  duplicate: DeliveryDuplicate | null
  /** Dostawa z fakturą, na której jest też WZ tej dostawy (jedna faktura za kilka WZ). */
  sharedInvoice: DeliveryDuplicate | null
}

export type DeliveryDuplicate = {
  id: string
  createdBy: string
  createdAt: string
  invoiceNumber: string | null
  entered: boolean
}

/** Zakładka listy „Nowe dostawy”. */
export type DeliveryView = 'NEW' | 'OPEN' | 'ENTERED' | 'COST' | 'FREE' | 'BASE' | 'CANCELLED'

/** Strona listy „Nowe dostawy” z liczbami dostaw w zakładkach przy tych samych filtrach. */
export type DeliveryPage = {
  deliveries: IntakeDelivery[]
  page: number
  hasMore: boolean
  counts: {
    newCount: number
    open: number
    entered: number
    cost: number
    free: number
    base: number
    cancelled: number
  }
}

export type DeliveryInvoiceCandidate = {
  id: string
  invoiceNumber: string
  issueDate: string
  sellerName: string | null
  sellerNip: string
  netAmount: number
  grossAmount: number
  correction: boolean
  numberMatches: boolean
  /** Data innej dostawy, która ma tę fakturę. */
  takenBy: string | null
  entered: boolean
  /** Refaktura bazy: numer faktury dostawcy (ucięty do 10 znaków), za którego towar baza fakturuje. */
  baseSupplierInvoice: string | null
  /** Data dostawy z faktury; baza wystawia refaktury kilka dni po niej. */
  supplyDate: string | null
  /** Sklep firmy z adresu dostawy faktury („10023 · nazwa”), gdy pasuje dokładnie jeden. */
  buyerStore: string | null
  otherStore: boolean
  /** Ta faktura jak w wierszu Faktur KSeF. */
  summary: KsefInvoice
}

/** Cena pozycji podglądu po zmianie podrodziny albo opakowania: sugerowana i do ustawienia (wyższa obecna zostaje). */
export type EntryLinePrice = { suggestedPrice: number | null; salePrice: number | null; source: string | null }

export type EntryProposalLine = {
  no: number
  invoiceName: string | null
  invoiceUnit: string | null
  ean: string | null
  itm8: string | null
  name: string | null
  brand: string | null
  known: boolean
  linkCode: string | null
  invoiceQuantity: number | null
  invoiceUnitNet: number | null
  packSize: number | null
  packSource: string | null
  quantity: number | null
  unitNet: number | null
  lineNet: number | null
  vatPercent: number | null
  catalogVat: number | null
  previousPurchase: number | null
  currentSalePrice: number | null
  cadencierPrice: number | null
  suggestedPrice: number | null
  salePrice: number | null
  priceSource: string | null
  margin: number | null
  subfamilyCode: string | null
  subfamilyProposals: string[]
  unit: string | null
  netContent: number | null
  suggestionStatus: string | null
  suggestionId: string | null
  supplierCode: string | null
  cn: string | null
  flags: string[]
  manual: boolean
  /** Kod kaucji z kartoteki. */
  catalogDepositCode: number | null
  /** Kod kaucji, który makro ustawi na karcie artykułu (pusty = bez zmiany). */
  depositCode: number | null
  /** EAN z faktury, który AI uznało za nowy kod artykułu z kartoteki (do dopisania w Mercalys). */
  extraEan: string | null
  /** Co automat poprawił sam (nie zatrzymują automatu); w podglądach sprzed tej zmiany puste. */
  notes: string[] | null
  /**
   * Artykuł pozycji bez EAN-u wybrał człowiek w podglądzie (bez tego `linkCode` znaczy: połączył AI). Pozycja bez
   * artykułu (`manual`) ma w `linkCode` kod, pod którym zapisze się przypięcie.
   */
  picked?: boolean
  /**
   * Do 3 ostatnich przyjęć PZ artykułu z ceną zakupu za sztukę, od najnowszego. Z nich jest `previousPurchase` (z dwóch
   * wyższa, z trzech środkowa); pusta lista = `previousPurchase` z kartoteki; w podglądach sprzed 11.12.2026 `null`.
   */
  recentPurchases?: EntryRecentPurchase[] | null
  /** „Na kuchnię”: produkt zużywa kuchnia, klient go nie kupuje; puste = zwykły towar (i starsze podglądy). */
  kitchen?: { marked: boolean; reason: string | null } | null
}

export type EntryRecentPurchase = { date: string | null; supplierName: string | null; price: number }

export type EntryProposal = {
  invoiceId: string
  invoiceNumber: string
  issueDate: string
  sellerName: string | null
  sellerNip: string | null
  supplierId: string | null
  supplierCode: string | null
  fresh: boolean
  invoiceNet: number | null
  linesNet: number | null
  flags: string[]
  lines: EntryProposalLine[]
  skippedDeposits: number
  exportId: string | null
  createdAt: string
  /** Kaucja z faktury (pozycje kaucji i Rozliczenie). */
  invoiceDeposit: number | null
  /** Kaucja z kart artykułów po ustawieniu kodów z pozycji. */
  expectedDeposit: number | null
}

export type EntryLineEdit = {
  no: number
  salePrice?: number | null
  subfamilyCode?: string | null
  packSize?: number | null
  /** Nazwa i marka tylko nowego artykułu. */
  name?: string | null
  brand?: string | null
  /** 0 = bez kaucji. */
  depositCode?: number | null
  /** Potwierdzenie, że nowy EAN to artykuł z kartoteki wskazany przez AI. */
  sameArticle?: boolean
  /** Przełącznik „Na kuchnię”, zapamiętany dla kodu EAN u dostawcy. */
  kitchen?: boolean
}

export type IntakeSupplierSetting = {
  supplierId: string
  supplierCode: string | null
  supplierName: string
  supplierNip: string | null
  autoEntry: boolean
  /** Dostawca „z faktur” (piekarnia): faktura z KSeF sama tworzy dostawę, ceny w Kontroli cen zakupów świeżych. */
  invoiceDeliveries: boolean
  entered: number
  withoutEdits: number
}

export type IntakeSettings = {
  slaHours: number
  priceDropPercent: number
  suppliers: IntakeSupplierSetting[]
}

/** Przyjęte dostawy na grupę WhatsApp; `lastSentAt` i `lastError` dotyczą ostatniej zgłoszonej dostawy. */
export type WhatsAppStatus = {
  /** Serwer ma połączenie z serwisem WhatsApp (beta nie ma). */
  configured: boolean
  state: 'DISCONNECTED' | 'CONNECTING' | 'QR' | 'CONNECTED' | 'ERROR' | 'UNAVAILABLE' | null
  /** Kod do zeskanowania jako obraz `data:`. */
  qr: string | null
  phone: string | null
  name: string | null
  error: string | null
  groupId: string | null
  groupName: string | null
  enabled: boolean
  waiting: number
  lastSentAt: string | null
  lastError: string | null
}

export type WhatsAppGroup = { id: string; name: string }

/** Kontrola cen zakupów świeżych: sklep do porównania cen (zaprzyjaźniony albo inny sklep konta). */
export type ProduceStore = { id: string; number: string; name: string }

/** Cena artykułu w innym sklepie: ten sam ITM8 albo artykuł połączony (`linkId`). */
export type ProduceStorePrice = {
  storeId: string
  itm8: string
  name: string | null
  salePrice: number | null
  linkId: string | null
}

export type ProducePriceCategory = 'VEGETABLES' | 'MEAT' | 'OTHER'

export type ProduceLine = {
  id: string
  lineNo: number
  /** Nowy artykuł (szkic z faktury) nie ma ITM8 do importu kartoteki. */
  itm8: string | null
  newArticle: boolean
  /** Zakładka: warzywa (14), mięso z lady (24, 46) albo inne artykuły dostawcy „z faktur”. */
  category: ProducePriceCategory
  ean: string | null
  name: string
  brand: string | null
  quantity: number | null
  purchaseNet: number | null
  vatPercent: number | null
  /** Cena dla klienta z dokumentu bazy (C_Publi); przy fakturze pusta. */
  basePrice: number | null
  /** Dostawa z bazy: Cena BL; faktura: cena z marży. */
  suggestedPrice: number | null
  /** Cena sprzedaży z chwili wczytania. */
  loadedPrice: number | null
  /** Cena sprzedaży z kartoteki teraz (przy promocji: cena katalogowa). */
  salePrice: number | null
  promoPrice: number | null
  promoTo: string | null
  stores: ProduceStorePrice[]
  /** Ten sam artykuł w innych dostawach z 14 dni (w tabeli jest raz, w najnowszej), od najnowszej. */
  otherDeliveries: ProduceOtherDelivery[]
}

/** Inna dostawa artykułu: ilość, zakup i dostawca z tamtego dokumentu; `newPrice`, gdy wtedy zmieniono cenę. */
export type ProduceOtherDelivery = {
  batchId: string
  source: 'BASE' | 'INVOICE'
  supplierName: string | null
  documentNumber: string | null
  documentDate: string | null
  quantity: number | null
  purchaseNet: number | null
  newPrice: number | null
}

export type ProduceBatch = {
  id: string
  source: 'BASE' | 'INVOICE'
  supplierName: string | null
  documentNumber: string | null
  documentDate: string | null
  createdAt: string
  createdBy: string | null
  firstChangeAt: string | null
  /** Po tej chwili niezmienione pozycje znikają (2 h po pierwszej zmianie ceny w dostawie). */
  hidesUnchangedAt: string | null
  lineCount: number
  changedCount: number
  lines: ProduceLine[]
}

export type ProduceOverview = { stores: ProduceStore[]; batches: ProduceBatch[] }

export type ProducePriceResult = {
  changed: number
  byFile: number
  fileName: string | null
  byMacro: number
  macroJobId: string | null
  macroError: string | null
}

/** Raport ze stron WWW portalu Grupy Muszkieterów pobierany przez agenta sklepu. */
export type PortalTaskKind = 'INCIDENTS' | 'LOYALTY' | 'PRICE_MAINTENANCE' | 'PRODUCE_LEAFLETS'

export type PortalTaskStatus = 'WAITING' | 'RUNNING' | 'DONE' | 'FAILED'

export type PortalTask = {
  id: string
  kind: PortalTaskKind
  status: PortalTaskStatus
  reason: string | null
  dueAt: string
  createdAt: string
  startedAt: string | null
  finishedAt: string | null
  pages: number
  filesNew: number
  message: string | null
}

/** Logowanie sklepu do portalu WWW (bez hasła) i ostatnie sprawdzenia. */
export type PortalSettings = {
  configured: boolean
  login: string | null
  enabled: boolean
  updatedAt: string | null
  updatedBy: string | null
  agentReady: boolean
  minAgentVersion: string
  /** Osobne konto SOWA (zapowiedzi gazetki warzyw); puste = nie ma go. */
  sowaLogin: string | null
  sowaAgentReady: boolean
  minSowaAgentVersion: string
  tasks: PortalTask[]
}

/** Wiersz wierności: rejon, suma departamentu albo całość. `index` = (baza + DDD) / FIFO jako ułamek. */
export type LoyaltyLine = {
  kind: 'REGION' | 'DEPARTMENT' | 'TOTAL'
  code: string | null
  name: string
  department: string | null
  basePurchase: number
  /** DDD po nomenklaturze linii dokumentu. */
  dddPurchase: number
  /** DDD po kategoriach pliku obrotów (jak portal). */
  dddByCategory: number
  fifoSales: number
  index: number | null
  indexByCategory: number | null
  officialIndex: number | null
}

/** Kategoria pliku obrotów z zakupem od DDD: wiersz wierności (puste = nie liczy się) i czy sklep musi go wybrać. */
export type LoyaltyCategory = {
  id: string
  name: string
  amount: number
  regionCode: string | null
  chosen: boolean
  needsSetting: boolean
  suggestions: string[]
}

/** Kod nomenklatury dostawcy DDD w kilku kategoriach bez zapamiętanej odpowiedzi. */
export type LoyaltyQuestion = {
  nip: string
  supplierName: string | null
  code: string
  amount: number
  categories: { id: string; name: string }[]
}

/** Wierność liczona na bieżąco z dokumentów PZ i sprzedaży, w układzie raportu z portalu. */
export type LoyaltyStatus = {
  storeNumber: string
  from: string
  to: string
  lastSaleDate: string | null
  documentsCoveredUntil: string | null
  salesReportGeneratedAt: string | null
  documentsReportGeneratedAt: string | null
  dddSuppliers: number
  dddFromOtherStores: boolean
  dddMonth: string | null
  officialTo: string | null
  lines: LoyaltyLine[]
  categories: LoyaltyCategory[]
  questions: LoyaltyQuestion[]
  /** Zakup DDD bez kategorii pliku obrotów (w wersji z kategoriami się nie liczy). */
  uncategorized: number
  targets: { code: string; name: string }[]
}

export type ProduceCategory = 'VEGETABLE' | 'FRUIT' | 'HERB' | 'MUSHROOM' | 'OTHER'

export type ProduceOrderFlag =
  | 'PROMOTION'
  | 'SEASON_STARTS'
  | 'SEASON_ENDS'
  | 'HIGH_LOSS'
  | 'OUT_OF_STOCK'
  | 'RARE'
  | 'NEGATIVE_STOCK'
  | 'NO_HISTORY'

/** Artykuł rodzaju; ilości w jego jednostce sprzedaży (opakowania albo kg). */
export type ProduceOrderArticle = {
  itm8: string
  name: string
  brand: string | null
  weighed: boolean
  packKilograms: number | null
  quantity: number | null
  share: number
  lastSale: string | null
  stock: number | null
  lossQuantity: number
  lossPercent: number | null
  promotion: boolean
  /** Na stanie, a jeszcze się nie sprzedawał (pierwsza dostawa): w podziale liczy się jak przeciętny towar rodzaju. */
  fresh: boolean
}

/** Rodzaj warzywa lub owocu do zamówienia; ilości w kg albo w sztukach (`kilograms`). */
export type ProduceOrderItem = {
  kindId: string
  name: string
  category: ProduceCategory
  kilograms: boolean
  /** Skąd poziom sprzedaży: ostatnie tygodnie, inne sklepy (u nas go nie ma) albo rok temu. */
  basis: 'RECENT' | 'OTHER_STORES' | 'LAST_YEAR'
  quantity: number
  forecast: number
  /** Ile w tyle dni bierze zwykle kuchnia; nie wchodzi do `quantity`, bo kuchnia zamawia osobno. */
  ownUse: number
  days: number[]
  dailyNow: number | null
  seasonFactor: number
  promoFactor: number
  lossPercent: number | null
  lossQuantity: number
  lossValue: number
  lossFactor: number
  buffer: number | null
  stock: number | null
  stockAtDelivery: number | null
  value: number | null
  /** Prawdziwa sprzedaż, gdy te dni już minęły. */
  sold: number | null
  /** Prawdziwe wydania wewnętrzne z tych dni. */
  used: number | null
  shelfLifeDays: number | null
  note: string | null
  sellingStores: number
  flags: ProduceOrderFlag[]
  articles: ProduceOrderArticle[]
  /** Zapowiedzi gazetki w dniach zamówienia; `deliveries` to dostawy z formularza w SOWA. */
  promotions: ProduceOrderPromotion[]
}

export type ProduceOrderPromotion = {
  name: string
  dateFrom: string
  dateTo: string
  salePrice: number | null
  cardPrice: number | null
  orderUntil: string | null
  deliveries: string[]
}

export type ProduceLeafletLine = {
  id: string
  /** Przyszły kod centrali, jeszcze nie z kartoteki. */
  code: string | null
  name: string
  pack: string | null
  basePrice: number | null
  /** Cena zakupu po korekcie zapowiedzianej w formularzu; puste = bez korekty. */
  correctedBasePrice: number | null
  salePrice: number | null
  cardPrice: number | null
  shelfCode: string | null
  /** Uwaga formularza do artykułu. */
  note: string | null
  /** Puste = nie wpływa na propozycję. */
  kindId: string | null
  kindName: string | null
  /** Nazwy naszych artykułów uznanych za ten sam towar. */
  articles: string[]
  edited: boolean
}

export type ProduceLeafletForm = {
  id: string
  number: number
  title: string
  /** Gazetka; inaczej stała oferta tygodniowa. */
  promotional: boolean
  validFrom: string
  validTo: string
  orderUntil: string | null
  /** Dni, w których towar jest w sklepie (dzień po każdym rozrzucie). */
  deliveries: string[]
  read: boolean
  lines: ProduceLeafletLine[]
}

/** Formularze zamówień warzyw IMC w SOWA (gazetki i stała oferta), wspólne dla sklepów. */
export type ProduceLeaflets = {
  checkedAt: string | null
  check: { running: boolean; finishedAt: string | null; error: string | null }
  forms: ProduceLeafletForm[]
  kinds: { id: string; name: string }[]
}

/** Ilość artykułu z formularza na jedną dostawę, ma starczyć od `day` do `lastDay`. */
export type ProduceLeafletQuantity = {
  day: string
  lastDay: string
  /** Puste = ten sam artykuł jest policzony w formularzu `otherForm`. */
  quantity: number | null
  kilograms: boolean
  /** Artykułu jeszcze nie sprzedawaliśmy: ilość jak przeciętnego artykułu rodzaju. */
  estimate: boolean
  otherForm: number | null
}

export type ProduceLeafletQuantities = { lines: { lineId: string; deliveries: ProduceLeafletQuantity[] }[] }

/** Wyjątek od stałych dostaw warzyw: dodatkowa dostawa albo odwołana stała. */
export type ProduceDeliveryDay = { id: string; day: string; delivers: boolean }

export type ProduceOrderProposal = {
  calendarReady: boolean
  newNames: number
  orderDate: string
  deliveryDate: string
  nextDeliveryDate: string
  lastSaleDate: string | null
  useStock: boolean
  stockUsed: boolean
  stockDate: string | null
  coverDays: string[]
  lossDays: number
  departmentLoss: number
  departmentLossPercent: number | null
  items: ProduceOrderItem[]
  missing: { kindId: string; name: string; category: ProduceCategory; note: string | null }[]
}

export type ProduceCalendarRun = {
  id: string
  status: 'RUNNING' | 'DONE' | 'FAILED'
  stage: 'KINDS' | 'NAMES' | 'SEASONS'
  doneCount: number
  totalCount: number
  message: string | null
  startedAt: string
  finishedAt: string | null
}

export type ProduceArticleName = { nameKey: string; name: string }

export type ProduceKind = {
  id: string
  name: string
  category: ProduceCategory
  core: boolean
  /** Popyt 0-100 od stycznia; puste, póki sezon nie jest opisany. */
  monthDemand: number[] | null
  /** 12 znaków od stycznia: P = polski, I = z importu, - = brak. */
  monthOrigins: string | null
  shelfLifeDays: number | null
  note: string | null
  editedAt: string | null
  articles: ProduceArticleName[]
}

/** Kalendarz sezonowości, jeden dla wszystkich sklepów. */
export type ProduceCalendar = {
  aiAvailable: boolean
  newNames: number
  undescribed: number
  run: ProduceCalendarRun | null
  kinds: ProduceKind[]
  notProduce: ProduceArticleName[]
}

/** Dlaczego stan wygląda na błędny: ujemny, leży a się nie sprzedaje, więcej niż przyszło w czasie trwałości. */
export type ProduceRecountReason = 'NEGATIVE' | 'NOT_SELLING' | 'OLDER_THAN_DELIVERIES'

export type ProduceRecountItem = {
  itm8: string
  ean: string | null
  name: string
  brand: string | null
  kind: string
  /** Na wagę: kg, inaczej sztuki. */
  weighed: boolean
  stock: number
  reason: ProduceRecountReason
  /** Ile stanu jest najpewniej błędne. */
  suspect: number
  /** To w cenie zakupu; null = nieznana cena. */
  value: number | null
  average: number
  idleDays: number
  lastSale: string | null
  received: number | null
  shelfDays: number
}

export type ProduceRecountCounted = {
  id: string
  itm8: string
  name: string
  weighed: boolean
  reason: ProduceRecountReason | null
  stockBefore: number
  quantity: number
  /** Policzone minus stan, w cenie zakupu. */
  difference: number | null
  countedAt: string
  countedBy: string | null
  /** Inwentaryzacja z tym przeliczeniem jest już wgrana do Mercalys. */
  loaded: boolean
}

export type ProduceRecountList = {
  stockDate: string | null
  salesDate: string | null
  deliveriesKnown: boolean
  pauseDays: number
  /** Inwentaryzacja, w której zbierają się przeliczenia i czeka na wgranie. */
  waiting: { id: string; createdAt: string; lineCount: number } | null
  items: ProduceRecountItem[]
  counted: ProduceRecountCounted[]
}
