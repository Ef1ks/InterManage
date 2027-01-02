// Typy odpowiedzi API, te same co w frontend/src/lib/types.ts (tylko to, czego używa aplikacja).

export type PermissionLevel = 'VIEW' | 'EDIT'

export type StoreSummary = {
  id: string
  number: string
  name: string
  active: boolean
  /** Tryb testowy sklepu: automatyzacje w budowie (np. przyjęcie dostaw) działają tylko tu. */
  testMode: boolean
}

export type Me = {
  id: string
  username: string
  displayName: string
  roleName: string
  owner: boolean
  /** Konto zleca zadania (właściciel albo włączone przez niego zlecanie). */
  canAssignTasks?: boolean
  permissions: Partial<Record<string, PermissionLevel>>
  passwordChangeRequired: boolean
  stores: StoreSummary[]
  /** Zdjęcie profilowe (ustawiane w przeglądarce, Moje konto), `null` = inicjały. */
  avatar: { id: string; url: string } | null
  /** Uprawnienia w każdym sklepie (ranga konta w sklepie); `permissions` to już uprawnienia wybranego sklepu. */
  storePermissions?: Record<string, Partial<Record<string, PermissionLevel>>>
  /** Ranga konta w sklepie (id sklepu → nazwa). */
  storeRoles?: Record<string, string>
  /** Sklepy, w których konto zleca zadania. */
  taskAssignStores?: string[]
  /** Sklepy, w których konto widzi liderów i „Aktualnie w pracy” (od zastępcy kierownika w górę). */
  teamStores?: string[]
  /** To samo dla wybranego sklepu (liczone w telefonie). */
  seesTeam?: boolean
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
  /** Lider jest na ekranie głównym od razu, pozostali po kliknięciu. */
  onDashboard: boolean
  leader: TeamPerson | null
  deputy: TeamPerson | null
  people: TeamPerson[]
}

/** Zespół sklepu w tej chwili, działami w kolejności drzewa zespołu (TeamNowResponse). */
export type TeamNow = {
  at: string
  hours: boolean
  canSetLeaders: boolean
  pendingOffers: number
  departments: TeamDepartment[]
}

export type MobileLogin = { token: string; me: Me }

/** Hasło się zgadza, ale konto ma weryfikację dwuetapową: serwer czeka na kod z aplikacji albo z maila. */
export type TwoFactorChallenge = {
  twoFactorRequired: true
  challenge: string
  method: 'TOTP' | 'EMAIL'
  /** Zakryty adres, na który poszedł kod (przy `EMAIL`). */
  destination: string | null
  expiresAt: string
}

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
  active: boolean | null
  /** Był w najnowszym raporcie kartoteki; bez tego ITM8 zniknął z systemu sklepu (np. połączony z innym). */
  inLastReport: boolean
}

export type ProductListPage = {
  items: ProductListItem[]
  total: number
  hasMore: boolean
}

export type NomenclatureOption = { code: string; name: string }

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
  vatPercent: number | null
  stock: number | null
  rotation: number | null
  caseSize: number | null
  /** Kod PLU z raportu kartoteki. */
  plu: string | null
  reportGeneratedAt: string | null
  nomenclaturePath: NomenclatureOption[]
  cadencier: boolean
  cadencierPrice: number | null
  /** Dzisiejsze ceny artykułu aktywnego w cadencier (plik TOP): zakup netto, sprzedaż brutto. */
  cadencierCurrent: {
    nrCad: string
    from: string
    purchasePrice: number | null
    salePrice: number | null
  } | null
  promoPrice: number | null
  promoFrom: string | null
  promoTo: string | null
}

export type SalesReportsOverview = {
  firstSaleDate: string | null
  lastSaleDate: string | null
  lastReportGeneratedAt: string | null
}

export type SalesFigures = {
  quantity: number
  costValue: number | null
  saleValueGross: number
  saleValueNet: number
  marginValue: number | null
}

export type SalesHistory = {
  from: string
  to: string
  days: { date: string; figures: SalesFigures; lossValue: number }[]
  total: SalesFigures
  lossValue: number
}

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
  meaCodes: string[]
}

export type ArticleProtocol = {
  documentId: string
  documentType: string
  documentNumber: string
  documentDate: string
  label: string
  gratis: boolean
  quantity: number
}

export type ProductPromotion = {
  startDate: string
  endDate: string
  regularSalePrice: number | null
  promoPrice: number | null
  catalogPurchasePrice: number | null
  marginPercent: number | null
  cancelled: boolean
}

export type ProductPriceChange = {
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

/** Co pokazuje wykres wyników sklepu na pulpicie (ustawienie konta, wspólne z aplikacją w przeglądarce). */
export type DashboardChartMetric = 'QUANTITY' | 'SALES' | 'MARGIN'

export type DashboardSettings = { salesChartMetric: DashboardChartMetric }

export type LeaveKind =
  | 'ANNUAL'
  | 'ON_DEMAND'
  | 'CHILD_CARE'
  | 'FORCE_MAJEURE'
  | 'CARE'
  | 'REHABILITATION'
  | 'OCCASIONAL'
  | 'UNPAID'
  | 'B2B_PAID'
  | 'SICK'

/** Własny grafik: ostatnie publikacje, każdy dzień okresu; godziny jako GG:MM:SS. */
export type MySchedule = {
  employee: boolean
  from: string
  to: string
  days: {
    date: string
    shifts: { start: string; end: string; storeNumber: string; storeName: string; department: string }[]
    dayOff: { kind: 'W5' | 'WN' | 'W'; forDate: string | null } | null
    leave: LeaveKind | null
    /** `false`: grafik na ten miesiąc nie jest jeszcze opublikowany. Brak pola: serwer sprzed tej informacji. */
    published?: boolean
  }[]
}

/** Rodzaj wniosku pracownika: o odcinek karty czasu pracy albo zgłoszenie L4. */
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

/** Własny wniosek (`GET /me/time-requests`); `start`/`end` przy odcinku karty, `workDate`..`dateTo` przy L4. */
export type TimeRequest = {
  id: string
  kind: TimeRequestKind
  workDate: string
  dateTo: string | null
  start: string | null
  end: string | null
  minutes: number | null
  reason: string | null
  status: TimeRequestStatus
  needsHr: boolean
  createdAt: string
  manager: { by: string | null; at: string; note: string | null } | null
  hr: { by: string | null; at: string; note: string | null } | null
  canCancel: boolean
}

/** Różnice między odbiciami a grafikiem z ostatnich 14 dni (`GET /me/time-anomalies`). */
export type MyTimeAnomalies = {
  employee: boolean
  /** Ile różnic czeka na wniosek. */
  open: number
  items: {
    date: string
    /** OVERTIME: czas poza grafikiem, SHORTFALL: brak z grafiku, MISSING_EXIT: wejście bez wyjścia. */
    part: 'OVERTIME' | 'SHORTFALL' | 'MISSING_EXIT'
    start: string
    end: string | null
    minutes: number
    plannedStart: string | null
    plannedEnd: string | null
    kinds: TimeRequestKind[]
    request: { id: string; kind: TimeRequestKind; status: TimeRequestStatus } | null
  }[]
}

export type TaskPriority = 'NORMAL' | 'URGENT'
export type TaskStatus = 'OPEN' | 'DONE' | 'ACCEPTED'
export type TaskPerson = { id: string; displayName: string }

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

/** Zadanie sklepu (skopiowane z frontend/src/lib/types.ts, tylko używane pola). */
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
  sourceLabel: string | null
  /** Ścieżka strony w aplikacji w przeglądarce (z filtrami), na której zlecono zadanie. */
  sourceUrl: string | null
  doneBy: TaskPerson | null
  doneComment: string | null
  returnComment: string | null
  items: TaskItem[]
  attachments: TaskAttachment[]
  itemCount: number
  checkedCount: number
  canManage: boolean
  canComplete: boolean
}

/** `storeOpen`: otwarte zadania całego sklepu. */
export type TaskCounts = { open: number; waiting: number; storeOpen: number }

export type TaskGroup = {
  id: string
  total: number
  done: number
  members: { taskId: string; person: TaskPerson | null; status: TaskStatus }[]
}

/** Zrzut ekranu przy zadaniu (dodany w przeglądarce). */
export type TaskAttachment = {
  id: string
  fileName: string
  contentType: string
  sizeBytes: number
  createdAt: string
  createdByName: string | null
  canRemove: boolean
}

// Raporty sprzedaży (skopiowane z frontend/src/lib/types.ts, tylko używane pola).

export type SalesComparisonLevel = 'REGION' | 'FAMILY' | 'SUBFAMILY' | 'PRODUCT'

export type ArticleLeafletMark = {
  number: string | null
  title: string | null
  from: string
  to: string
  previous: boolean
  current: boolean
}

export type SalesComparisonRow = {
  /** Kod nomenklatury bez spacji albo ITM8; pusty = sprzedaż bez nomenklatury. */
  code: string
  name: string | null
  ean: string | null
  brand: string | null
  previous: SalesFigures
  current: SalesFigures
  leaflets: ArticleLeafletMark[]
}

export type SalesComparison = {
  previousFrom: string
  previousTo: string
  currentFrom: string
  currentTo: string
  parent: string | null
  level: SalesComparisonLevel
  rows: SalesComparisonRow[]
  previousTotal: SalesFigures
  currentTotal: SalesFigures
}

export type SalesPromotionShare = {
  previousSaleValueGross: number
  currentSaleValueGross: number
  previousMarginValue: number
  currentMarginValue: number
  previousArticles: number
  currentArticles: number
}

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

export type PeriodSummary = {
  from: string
  to: string
  lastSaleDate: string | null
  documentsCoveredUntil: string | null
  budgetsSet: boolean
  lines: PeriodSummaryLine[]
  total: PeriodSummaryFigures
}

export type PeriodSummaryLevel = {
  level: SalesComparisonLevel
  rows: { code: string; name: string | null; ean: string | null; brand: string | null; figures: PeriodSummaryFigures }[]
}

export type ProfitTargetProgress = {
  year: number
  from: string
  to: string
  target: { year: number; marginValue: number | null; marginAfterLossesValue: number | null } | null
  marginValue: number | null
  marginAfterLossesValue: number | null
}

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

/** Wartości pozycji w kolejności `CounterReport.stores`; `null` = brak sprzedaży w sklepie. */
export type CounterValues = (CounterFigures | null)[]

export type CounterArticle = { itm8: string; name: string | null; brand: string | null; values: CounterValues }

export type CounterReport = {
  from: string
  to: string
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
      subfamilies: { code: string; name: string | null; values: CounterValues; articles: CounterArticle[] }[]
    }[]
  }[]
}

export type CounterStoreOption = { id: string; number: string; name: string; partner: boolean }

export type StockGapKind = 'MISSING' | 'ONE_OFF' | 'RUNNING_OUT' | 'WRONG_STOCK'

export type StockGapItem = {
  kind: StockGapKind
  itm8: string
  ean: string | null
  name: string | null
  brand: string | null
  cadencier: boolean
  stock: number
  typicalWeek: number
  lastSale: string
  silentDays: number
  missedQuantity: number
  coverDays: number | null
  weeklyMargin: number
  lastDeliveryDate: string | null
  supplierName: string | null
}

export type StockGapReport = {
  stockReportGeneratedAt: string | null
  lastSaleDate: string | null
  items: StockGapItem[]
}

// ---------------------------------------------------------------- czat (kopia z frontend/src/lib/types.ts)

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

/** `canFinish`: sprawę można oznaczyć ręcznie jako zrobioną, `canReopen`: cofnąć to oznaczenie. */
export type ChatNotice = {
  kind: string
  storeId: string
  storeNumber: string
  title: string
  url: string
  /** Ekran telefonu, na którym widać takie sprawy; `null` = nie ma go. */
  mobileUrl: string | null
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

export type ChatMessage = {
  /** Sprawy do załatwienia (rozmowa „Retilo”); treść wiadomości mówi to samo zwykłym tekstem. */
  notice?: ChatNotice | null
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
}

/** Reakcja emotką: ile osób, czy jestem wśród nich i kto. */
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

/** Wysłana, doszła do wszystkich, wyświetlona przez wszystkich. */
export type ChatMessageStatus = 'SENT' | 'DELIVERED' | 'READ'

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

/** Ustawienia czatu konta; w telefonie potrzebne są tylko wyciszenia i archiwum. */
export type ChatSettings = {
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

/** Motyw czatu (tło rozmowy) konta, ten sam w przeglądarce i w telefonie. */
export type ChatTheme = 'DEFAULT' | 'SAND' | 'MINT' | 'SKY' | 'LAVENDER' | 'ROSE' | 'PEACH' | 'SLATE' | 'DOODLE'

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

/** Oznaczenie „zdjęte” kończącej się promocji (`EndingPromotions.Removal`). */
export type PromotionRemoval = { id: string; removedAt: string; removedBy: string | null }

export type EndingPromotion = {
  itm8: string
  ean: string | null
  name: string | null
  brand: string | null
  stock: number | null
  regionCode: string | null
  regionName: string | null
  startDate: string
  endDate: string
  promoPrice: number | null
  regularPrice: number | null
  /** `LIST` lista promocji, `TILL` plik kasy. */
  source: 'LIST' | 'TILL'
  /** Kolejna promocja w innej cenie od następnego dnia: cenówkę trzeba wymienić, a nie zdjąć. */
  next: { from: string; to: string; promoPrice: number | null } | null
  removal: PromotionRemoval | null
}

export type EndingPromotions = { today: string; from: string; to: string; items: EndingPromotion[] }

/** Panel informacji o rozmowie (jak w WhatsAppie): grupa z opisem i członkami albo osoba ze wspólnymi grupami. */
export type ChatInfo = {
  conversation: ChatConversation
  description: string | null
  /** Członkowie grupy i czatu sklepu (ja na górze); w rozmowie dwóch osób pusto. */
  members: ChatMember[]
  media: { images: number; files: number; recent: ChatMediaItem[] }
  /** Profil drugiej osoby w rozmowie dwóch osób. */
  peer: ChatProfile | null
  commonGroups: { conversation: ChatConversation; memberNames: string[]; memberCount: number }[]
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

export type ChatSearchHit = {
  messageId: string
  authorId: string | null
  authorName: string | null
  preview: string
  createdAt: string
  conversationId: string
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
  me: boolean
}

/** Po wymianie albo usunięciu logo: {@code previousLogoId} do „Przywróć”. */
export type ChatLogoChange = { conversation: ChatConversation; previousLogoId: string | null }

/** Karta PLU ze zdjęcia etykiety (`/stores/{id}/plu-cards`). */
export type PluCardStatus =
  | 'TO_CONFIRM'
  | 'WAITING'
  | 'RUNNING'
  | 'FAILED'
  | 'LABELS'
  | 'DONE'
  | 'LABELS_FAILED'
  | 'CANCELLED'

export type PluProductType = 'CHEESE' | 'COLD_CUT' | 'OTHER'

export type PluCardArticle = {
  id: string
  itm8: string
  ean: string
  name: string
  brand: string | null
}

export type PluMacroState = {
  id: string
  status: string
  computer: string | null
  queuePosition: number | null
  waitReason: string | null
  message: string | null
  finishedAt: string | null
}

export type PluCard = {
  id: string
  status: PluCardStatus
  labelName: string | null
  composition: string | null
  producer: string | null
  storage: string | null
  productType: PluProductType
  shelfLifeDays: number | null
  confidence: number | null
  /** Odczyt pewny: makro ruszyło od razu, bez potwierdzenia. */
  certain: boolean
  /** Kody EAN odczytane z etykiety. */
  barcodes: string[]
  /** Artykuł znaleziony po kodzie z etykiety (propozycje AI tylko bez trafienia). */
  barcodeMatch: boolean
  article: PluCardArticle | null
  /** Kod PLU artykułu: odczytany przez makro w Mercalys (także nowo nadany), bez odczytu z kartoteki. */
  pluCode: string | null
  candidates: PluCardArticle[]
  macro: PluMacroState | null
  labels: PluMacroState | null
  createdBy: string | null
  createdAt: string
  sentAt: string | null
  cancelledAt: string | null
}

/** Przyjęcie dostaw (DeliveryResponse z backendu). */
export type DeliveryKind = 'DOCUMENT' | 'COURIER'
/** Tylko zwykła dostawa (`STANDARD`) idzie do wprowadzenia; reszta ma na komputerze własne zakładki. */
export type DeliveryCategory = 'STANDARD' | 'COST' | 'FREE' | 'BASE'
export type DeliveryPhotoKind = 'DOCUMENT' | 'PALLET' | 'PARCEL'
export type DiscrepancyResolution = 'CORRECTION' | 'REDUCED_INVOICE'

export type DeliverySupplier = { id: string; code: string | null; name: string; nip: string | null }

export type IntakeDelivery = {
  id: string
  kind: DeliveryKind
  /** Brak: serwer sprzed kategorii. */
  category?: DeliveryCategory
  status: 'NEW' | 'CONFIRMED' | 'CANCELLED'
  supplier: DeliverySupplier | null
  supplierName: string | null
  supplierNip: string | null
  documentNumber: string | null
  description: string | null
  quantitiesMatch: boolean
  discrepancyNote: string | null
  discrepancyResolution: DiscrepancyResolution | null
  chilledTemperature: number | null
  frozenTemperature: number | null
  temperatureAlert: boolean
  photos: { id: string; kind: DeliveryPhotoKind; path: string | null }[]
  createdBy: string
  createdAt: string
  confirmedBy: string | null
}

/** Odczyt zdjęcia dokumentu przez AI; `supplier` = dostawca z listy sklepu po NIP-ie. */
export type DeliveryScan = {
  photoId: string
  nip: string | null
  name: string | null
  documentNumber: string | null
  documentDate: string | null
  supplier: DeliverySupplier | null
  readFailed: boolean
  /** O ile stopni w prawo obrócić zdjęcie, żeby dokument dało się czytać (0, 90, 180, 270). */
  rotation: number
}

type TillTotals = { customers: number; gross: number; basket: number | null }

/** Panel „Dzisiaj” na pulpicie (TodayPanel). */
export type TodayPanel = {
  day: string
  previousDay: string
  /** Sklep pobiera sprzedaż w trakcie dnia; inaczej panelu nie ma. */
  expected: boolean
  tills: {
    importedAt: string
    total: TillTotals
    /** Godzina, do której porównanie obejmuje oba dni. */
    until: number
    comparable: TillTotals | null
    previousComparable: TillTotals | null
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
