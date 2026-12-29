import { api } from './api'

// Zlecenia z asystenta poza kodami i kartotekami: promocje i ceny, naprawa kart, przeniesienia stanów, usunięcia
// i protokoły. Typy jak w frontend/src/features/assistant (promotions, sale-fixes, stock-transfers-api,
// article-deletions, store-protocols), tylko używane w telefonie.

type Status = 'WAITING' | 'RUNNING' | 'DONE' | 'FAILED' | 'CANCELLED'

/** Zlecenie promocji (jedno „Tak” z jednym początkiem = jedna operacja w Mercalys) albo zmian cen. */
export type PromotionRequest = {
  id: string
  status: Status
  failure: string | null
  /** „Ponów” ruszy od artykułu, na którym makro stanęło. */
  resumable: boolean
  queuePosition: number | null
  /** Czego udane makro nie zmieniło, np. zablokowana cena zakupu. */
  note?: string | null
}

export type PromotionDraft = {
  itm8: string
  name: string | null
  brand: string | null
  /** Pusta, gdy zmienia się sama cena zakupu. */
  price: number | null
  /** Puste = od dnia założenia. */
  dateFrom: string | null
  /** Puste = zmiana ceny zwykłej od dziś, bez końca (wtedy `regularPrice` to cena obecna). */
  dateTo: string | null
  regularPrice: number | null
  lastPurchasePrice: number | null
  /** Marża od ostatniego zakupu, % ceny brutto. */
  marginPercent: number | null
  requiredMargin: number | null
  warning: 'LOW_MARGIN' | 'UNKNOWN_MARGIN' | 'NOT_CHEAPER' | null
  /** Nowa cena zakupu netto na karcie artykułu; propozycje sprzed 29.12.2026 jej nie mają. */
  newPurchasePrice?: number | null
}

export type PromoProposal = { id: string; promotion: PromotionDraft; request: PromotionRequest | null }

/** Zmiana ceny zwykłej (bez końca), a nie promocja. */
export const isPriceChange = ({ dateTo }: PromotionDraft) => dateTo == null

/** Zlecenie naprawy kart (jedno „Tak” = jedno makro). `PARTIAL`: makro skończyło, ale czegoś nie poprawiło. */
export type SaleFixRequest = {
  id: string
  status: Status | 'PARTIAL'
  failure: string | null
  /** Bez `changes` i `problems` karta była już dobra. */
  results: { itm8: string; changes: string[]; problems: string[] }[]
  queuePosition: number | null
}

/** Co ma być na karcie; `current*` to dane z ostatniego raportu kartoteki. */
export type SaleFixDraft = {
  itm8: string
  name: string | null
  brand: string | null
  weighed: boolean
  currentUnit: string | null
  /** Puste = jednostki makro nie zmienia. */
  unit: string | null
  netContent: number | null
  currentTillCode: number | null
  tillCode: number
  /** Przejścia, które na karcie zostają. */
  tillAllowed: number[]
  vatCode: number | null
  vatPercent: number | null
  scaleCode: string | null
  unblock: boolean
  tillScale: boolean
  doubt: string | null
  currentSaleType: number | null
  saleType: number | null
  /** Towar z lady bez kodu 24 albo kodu PLU. */
  pluMissing: boolean | null
}

export type SaleFixProposal = { id: string; fix: SaleFixDraft; request: SaleFixRequest | null }

/** Zablokowanie sprzedaży (Przejście na kasy 1), a nie naprawa karty. */
export const blocksSale = ({ tillCode }: SaleFixDraft) => tillCode === 1

export type ArticleCandidate = { itm8: string; ean: string | null; name: string | null; brand: string | null }

/**
 * Artykuł z ilością do sprawdzenia przez osobę. Bez `itm8` artykuł wybiera osoba: `readName` to nazwa z kartki albo
 * dokumentu, `candidates` podobne z kartoteki. Pusta `quantity` = nieczytelna. `note`: skąd ilość.
 */
export type StockItem = {
  itm8: string | null
  ean: string | null
  name: string | null
  brand: string | null
  unit: string | null
  stock: number | null
  quantity: number | null
  readName?: string | null
  note?: string | null
  candidates?: ArticleCandidate[]
}

/** Artykuł przeniesienia; `purchasePrice` netto z ostatniego zakupu. */
export type TransferSide = StockItem & { purchasePrice: number | null }

/** `CHECK`: makro stanęło przy potwierdzaniu, więc osoba sprawdza w Mercalys pary `UNKNOWN`. */
export type StockTransferRequest = {
  id: string
  status: Status | 'CHECK'
  failure: string | null
  lines: {
    id: string
    proposalId: string | null
    state: 'PENDING' | 'DONE' | 'NOT_DONE' | 'UNKNOWN'
    /** Co naprawdę zlecono: osoba mogła w propozycji zmienić artykuł albo ilość. */
    from: { itm8: string; name: string | null; quantity: number }
    to: { itm8: string; name: string | null; quantity: number }[]
  }[]
  queuePosition: number | null
}

/** `from` schodzi na minus, `to` dostaje plus, `others`: kolejne na plusie w tym samym przesunięciu (gratisy). */
export type StockTransferDraft = { from: TransferSide; to: TransferSide; others: TransferSide[]; warnings: string[] }

/** `print`: osoba poprosiła o wydruk danych transakcji. */
export type StockTransferProposal = {
  id: string
  transfer: StockTransferDraft
  print?: boolean | null
  request: StockTransferRequest | null
}

export const plusSides = ({ to, others }: StockTransferDraft) => [to, ...others]

/** Ten sam artykuł na plusie z tego samego minusa; niewybrany artykuł na minusie może być każdym. */
export function sameTransfer({ transfer: a }: StockTransferProposal, { transfer: b }: StockTransferProposal) {
  if (a.from.itm8 !== null && b.from.itm8 !== null && a.from.itm8 !== b.from.itm8) return false
  return plusSides(a).some((one) =>
    plusSides(b).some(
      (two) => (one.itm8 !== null && one.itm8 === two.itm8) || (!!one.readName && one.readName === two.readName),
    ),
  )
}

/** Zlecenie usunięcia artykułów (jedno „Tak” = jedno makro); „Ponów” bierze tylko nieusunięte. */
export type DeletionRequest = {
  id: string
  status: Status
  failure: string | null
  lines: {
    id: string
    proposalId: string | null
    /** `ABSENT`: artykułu nie było już w Mercalys. */
    state: 'PENDING' | 'DELETED' | 'ABSENT' | 'NOT_DONE'
    /** Artykuł jest usunięty, ale dopięcia kodów nie udało się zlecić. */
    linkFailure: string | null
    codes: { ean: string; status: 'WAITING' | 'DONE' | 'FAILED' | 'NO_ARTICLE'; failure: string | null }[]
  }[]
  queuePosition: number | null
  /** Makro ruszy samo po przeniesieniu stanu z tego artykułu (starszy serwer tego nie podaje). */
  waitsForTransfer?: boolean
}

/** `link`: dokąd po usunięciu idą kody EAN; bez niego samo usunięcie. */
export type DeletionDraft = {
  itm8: string
  name: string | null
  brand: string | null
  stock: number | null
  link: { itm8: string; name: string | null; brand: string | null; newArticle: boolean; codes: string[] } | null
  warnings: string[]
}

export type DeleteProposal = { id: string; deletion: DeletionDraft; request: DeletionRequest | null }

export type ProtocolKind = 'LIQUIDATION' | 'STORE_NEEDS' | 'ADVERTISING' | 'DONATION' | 'REPRESENTATION' | 'TRANSFER'

/** Zlecony protokół: jedno „Tak” = jeden plik i jedno makro. */
export type ProtocolRequest = {
  id: string
  label: string
  copies: number
  status: Status
  failure: string | null
  lines: { itm8: string; ean: string; name: string | null; quantity: number }[]
  queuePosition: number | null
}

export type ProtocolItem = StockItem & { unitNet: number | null; candidates: ArticleCandidate[] }

export type ProtocolProposal = {
  id: string
  protocol: { kind: ProtocolKind; label: string; items: ProtocolItem[]; warnings: string[] }
  /** Ile kopii wydruku chciała osoba; brak = ostatni wybór. */
  copies: number | null
  request: ProtocolRequest | null
}

export const taskWorking = (request: { status: string } | null) =>
  request?.status === 'WAITING' || request?.status === 'RUNNING'

/** Kody usuniętego artykułu dopina osobne makro, już po usunięciu. */
export const deletionWorking = (request: DeletionRequest | null) =>
  taskWorking(request) ||
  !!request?.lines.some(({ codes }) => request.status === 'DONE' && codes.some(({ status }) => status === 'WAITING'))

/** Propozycje jednego zlecenia razem: jeden kafelek na makro. */
export function byRequest<R extends { id: string }, P extends { request: R | null }>(proposals: P[]) {
  const groups = new Map<string, { request: R; proposals: P[] }>()
  for (const proposal of proposals) {
    const { request } = proposal
    if (!request) continue
    const group = groups.get(request.id)
    if (group) group.proposals.push(proposal)
    else groups.set(request.id, { request, proposals: [proposal] })
  }
  return [...groups.values()]
}

type Step = 'retry' | 'cancel' | 'restore'
/** Narzędzia ze zleceniami, które ponawia się, anuluje i przywraca tak samo. */
export type TaskTool = 'promotion-requests' | 'sale-fixes' | 'stock-transfers' | 'article-deletions' | 'store-protocols'

export type StockOrder = {
  proposalId: string
  from: string
  fromQuantity: number
  to: string
  toQuantity: number
  others: { code: string; quantity: number }[]
}

export type ProtocolOrder = {
  proposalId: string
  kind: ProtocolKind
  copies: number
  items: { code: string; quantity: number }[]
}

export const taskApi = {
  step: (storeId: string, tool: TaskTool, id: string, step: Step) =>
    api<unknown>(`/stores/${storeId}/${tool}/${id}/${step}`, { method: 'POST' }),

  /** `confirmed`: osoba widziała ostrzeżenia o marży i potwierdziła. */
  createPromotions: (storeId: string, proposals: PromoProposal[], confirmed: boolean) =>
    api<unknown>(`/stores/${storeId}/promotion-requests`, {
      method: 'POST',
      json: {
        confirmed,
        items: proposals.map(({ id, promotion }) => ({
          proposalId: id,
          code: promotion.itm8,
          price: promotion.price,
          dateFrom: promotion.dateFrom,
          dateTo: promotion.dateTo,
          newPurchasePrice: promotion.newPurchasePrice,
        })),
      },
    }),
  createSaleFixes: (storeId: string, proposals: SaleFixProposal[]) =>
    api<unknown>(`/stores/${storeId}/sale-fixes`, {
      method: 'POST',
      json: {
        items: proposals.map(({ id, fix }) => ({
          proposalId: id,
          code: fix.itm8,
          weighed: fix.weighed,
          vatPercent: fix.vatPercent,
          unblock: fix.unblock,
          tillScale: fix.tillScale,
          block: blocksSale(fix),
        })),
      },
    }),
  createDeletions: (storeId: string, proposals: DeleteProposal[]) =>
    api<unknown>(`/stores/${storeId}/article-deletions`, {
      method: 'POST',
      json: {
        items: proposals.map(({ id, deletion: { itm8, link } }) => ({
          proposalId: id,
          code: itm8,
          linkTo: link?.itm8,
          linkCodes: link?.codes,
        })),
      },
    }),
  createTransfers: (storeId: string, items: StockOrder[], print: boolean) =>
    api<unknown>(`/stores/${storeId}/stock-transfers`, { method: 'POST', json: { items, print } }),
  resolveTransfer: (storeId: string, id: string, lineId: string, moved: boolean) =>
    api<unknown>(`/stores/${storeId}/stock-transfers/${id}/lines/${lineId}/resolve`, {
      method: 'POST',
      json: { moved },
    }),
  /** Po kolei: każdy protokół to osobny plik, a kolejność na komputerze sklepu ma być jak w rozmowie. */
  createProtocols: async (storeId: string, orders: ProtocolOrder[]) => {
    for (const json of orders) await api<unknown>(`/stores/${storeId}/store-protocols`, { method: 'POST', json })
  },
  /** Cenówki kodów PLU zapisuje komputer sklepu: telefon nie ma folderu plików. */
  createPluLabels: (storeId: string, ids: string[]) =>
    api<void>(`/stores/${storeId}/plu-codes/labels`, { method: 'POST', json: { ids } }),
}
