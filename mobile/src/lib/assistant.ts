import { useMutation, useQuery, useQueryClient, type QueryClient } from '@tanstack/react-query'

import { api, ApiError, filePart, readStored, writeStored } from './api'
import {
  deletionWorking,
  taskWorking,
  type DeleteProposal,
  type PromoProposal,
  type ProtocolProposal,
  type SaleFixProposal,
  type StockTransferProposal,
} from './assistant-tasks'
import { isLiveConnected } from './live'
import { transferNoteWorking, type AssistantTransferNotes } from './transfer-notes'

// Typy jak w frontend/src/features/assistant (api, code-links, plu-codes, new-articles-api), tylko używane w telefonie.

/** Artykuł, o który pytano: dane z karty artykułu z chwili odpowiedzi. */
export type AssistantArticle = {
  itm8: string
  ean: string | null
  name: string | null
  brand: string | null
  active: boolean | null
  stock: number | null
  rotation: number | null
  caseSize: number | null
  salePrice: number | null
  purchasePrice: number | null
  vatPercent: number | null
  marginPercent: number | null
  promoPrice: number | null
  nomenclature: string | null
  suppliers: { code: string | null; name: string; lastDelivery: string }[]
  leafletPromotion: { number: string | null; title: string | null; from: string; to: string } | null
  tillPromotion: { price: number; regularPrice: number | null; from: string; to: string } | null
  losses: { from: string; to: string; value: number; percent: number | null }[]
  /** Inny sklep, z którego są dane; brak = sklep rozmowy. */
  store?: { number: string; name: string } | null
  pluCode?: string | null
  scaleCode?: string | null
}

/** Zatwierdzone dopięcie kodu; kod w Mercalys dopisuje makro na komputerze sklepu. */
export type CodeLink = {
  id: string
  itm8: string
  name: string | null
  ean: string
  status: 'WAITING' | 'FAILED' | 'NO_ARTICLE' | 'DONE'
  confirmed: boolean
  noDeposit: boolean
  salePack: number | null
  priceFactor: number | null
  inMacro: boolean
  failure: string | null
  articleQueued: boolean
  /** Zlecenie usuwa kod z artykułu, a nie dopina (brak w starszym serwerze). */
  removal?: boolean
  createdBy?: string | null
  createdAt?: string
}

export type CodeProposal = {
  itm8: string
  name: string | null
  brand: string | null
  ean: string
  noDeposit: boolean | null
  salePack: number | null
  /** Współczynnik ceny kodu promocyjnego (kod 30… = obniżka o 30% = 0,7); puste = zwykły kod. */
  priceFactor: number | null
  manual: boolean | null
  /** Artykuł, z którego kod się przenosi. */
  movedFrom: string | null
  /** Artykuł założony po ostatnim raporcie kartoteki: `itm8` to na razie jego EAN. */
  newArticle: boolean | null
  /** Kod ma zniknąć z artykułu; `newPriority` to kod, na który przejdzie priorytet. */
  removal?: boolean | null
  newPriority?: string | null
  link: CodeLink | null
}

export type PluCode = {
  id: string
  itm8: string
  name: string | null
  scaleEan: string
  newScaleCode: boolean
  status: 'LINKING' | 'WAITING' | 'RUNNING' | 'DONE' | 'FAILED' | 'CANCELLED'
  pluCode: string | null
  failure: string | null
  queuePosition: number | null
  /** Zmiana samej Karty PLU artykułu, który ma już kod PLU (brak w starszym serwerze). */
  textsOnly?: boolean
  /** Samo usunięcie kodu PLU, bez nowego. */
  removePlu?: boolean
  createdAt?: string
}

export type PluCardField = 'COMPOSITION' | 'PRODUCER' | 'STORAGE' | 'SHELF_LIFE'

export type PluProposal = {
  id: string
  itm8: string
  name: string | null
  brand: string | null
  /** Kod 24, który artykuł już ma; pusty = dostanie wolny kod 24. */
  scaleEan: string | null
  composition: string | null
  producer: string | null
  storage: string | null
  shelfLifeDays: number | null
  request: PluCode | null
  /** Numer PLU, którego Kartę PLU zmieniają same teksty; pusty = zakładanie kodu. */
  editedPlu?: string | null
  /** Numer PLU do usunięcia i założenia od nowa; pusty = zwykłe założenie. */
  replacedPlu?: string | null
  /** Pola Karty PLU do wyczyszczenia. */
  clear?: PluCardField[] | null
  /** Numer PLU, który zostanie tylko usunięty. */
  removedPlu?: string | null
  /** Sekcja wagi: ciasta 2, reszta 1. */
  section?: string | null
}

export type NewArticle = {
  id: string
  ean: string
  name: string
  brand: string | null
  depositCode: number | null
  weighed: boolean
  /** Wyrób na sztuki z kodem PLU (z kalkulatora cen). */
  byPiece?: boolean
  status: 'LOADING' | 'LOAD_BY_HAND' | 'CARD' | 'PRICES' | 'FAILED' | 'DONE'
  articleLoaded: boolean
  cardReady: boolean
  error: string | null
  supplier?: string | null
  createdBy?: string | null
  createdAt?: string
}

export type ArticleProposal = {
  id: string
  ean: string | null
  name: string
  brand: string | null
  size: string | null
  weighed: boolean
  deposit: boolean
  order: NewArticle | null
}

export type SaleUnit = 'kg' | 'L' | 'szt.'

/** Formularz kartoteki wypełniony przez serwer; czego nie znalazł, jest puste. */
export type NewArticleDraft = {
  ean: string | null
  name: string | null
  brand: string | null
  unit: SaleUnit
  netContent: number
  subfamilyCode: string | null
  subfamilyProposals: string[]
  vatPercent: number | null
  purchasePrice: number | null
  salePrice: number | null
  supplierId: string | null
  deposit: boolean
  depositCode: number | null
  weighed: boolean
  notes: string[]
}

export type NewArticleRequest = {
  proposalId: string
  ean: string | null
  name: string
  brand: string | null
  unit: SaleUnit
  netContent: number
  subfamilyCode: string
  vatPercent: number
  purchasePrice: number
  salePrice: number
  supplierId: string
  depositCode: number | null
  weighed: boolean
  pluSection: string | null
  labelFormat: string | null
  shelfLifeDays: number | null
}

/** Dane do założenia artykułu, którego karty w Mercalys nie było przy dopinaniu kodu. */
export type LinkArticleDraft = {
  itm8: string
  ean: string
  name: string
  brand: string | null
  vatPercent: number | null
  lastPurchasePrice: number | null
  lastSalePrice: number | null
  supplierCode: string | null
  supplierName: string | null
  siblings: { itm8: string; name: string; purchasePrice: number | null; salePrice: number | null }[]
}

/**
 * Raport aplikacji przy odpowiedzi (adres z filtrami). `request`: filtry, z których serwer liczy ten sam raport dla
 * telefonu; bez nich (starsze rozmowy, starszy serwer) raport otwiera się tylko w przeglądarce.
 */
export type AssistantReport = { path: string; title: string; details: string; request?: object | null }

export type AssistantColumn = {
  label: string
  kind: 'TEXT' | 'DATE' | 'MONTH' | 'MONEY' | 'PRICE' | 'QUANTITY' | 'PERCENT'
}

export type AssistantCell = string | number | null

/** Tabela z wyniku narzędzia; `itm8` wiersza, gdy wiersz jest artykułem. */
export type AssistantTable = {
  title: string
  columns: AssistantColumn[]
  rows: { itm8: string | null; cells: AssistantCell[] }[]
  total: AssistantCell[] | null
}

/** Raport policzony dla telefonu; `rowCount`: ile wierszy ma cały (`table` jest ucięta przy długich). */
export type AssistantReportView = {
  title: string
  details: string
  path: string
  table: AssistantTable
  rowCount: number
}

/** Pytanie asystenta z odpowiedziami do kliknięcia. */
export type AssistantChoice = { question: string; options: string[] }

/** Rodzaj pytania; `LABELS`: cenówki z założonymi kodami PLU. */
export type QuestionKind =
  | 'CODES'
  | 'ARTICLES'
  | 'PLU'
  | 'PROMOTIONS'
  | 'SALE_FIX'
  | 'ARTICLE_DELETE'
  | 'TRANSFER'
  | 'TRANSFER_NOTE'
  | 'PROTOCOL'
  | 'LABELS'
  | 'CHOICE'

/** Plik do pytania: zdjęcie po zmniejszeniu, skan PDF albo dowolny dokument. */
export type AssistantFile = { uri: string; name: string; type: string }

export type AssistantMessage = {
  id: string
  role: 'USER' | 'ASSISTANT'
  content: string
  photos: string[]
  /** Id skanów PDF przy pytaniu (brak w starszym serwerze). */
  documents?: string[]
  /** Excel, Word, CSV i inne pliki przy pytaniu (brak w starszym serwerze). */
  files?: { id: string; name: string }[]
  /** MM do innego sklepu: szkice, utworzone i lista do wycofania. */
  transferNotes?: AssistantTransferNotes | null
  /** W treści odpowiedzi tego pytania nie ma. */
  choice?: AssistantChoice | null
  articles: AssistantArticle[]
  codeProposals: CodeProposal[]
  articleProposals: ArticleProposal[]
  pluProposals: PluProposal[]
  promoProposals: PromoProposal[]
  saleFixProposals: SaleFixProposal[]
  transferProposals: StockTransferProposal[]
  deleteProposals: DeleteProposal[]
  protocolProposals: ProtocolProposal[]
  /** Pytania, na które osoba odpowiedziała „Nie” albo które już załatwiła. */
  answered: QuestionKind[]
  /** Serwer sprzed raportów w rozmowie ich nie wysyła. */
  reports?: AssistantReport[]
  tables?: AssistantTable[]
  toolCalls: { name: string; summary: string }[]
  /** Puste przy szybkim poleceniu: model nie był pytany. */
  totalTokens?: number | null
  createdAt: string
}

export type AssistantConversationSummary = { id: string; title: string; updatedAt: string }
export type AssistantConversation = { id: string; title: string; messages: AssistantMessage[] }

type AssistantStatus = {
  configured: boolean
  lastSaleDate: string | null
  conversations: AssistantConversationSummary[]
  /** Szybkie polecenia dla tej osoby (starszy serwer ich nie wysyła); działają też bez klucza AI. */
  quickCommands?: QuickCommand[]
}

/** Szybkie polecenie z kodem: liczy je serwer, bez pytania modelu AI. */
export type QuickCommand =
  | 'ARTICLE'
  | 'SALES'
  | 'PURCHASES'
  | 'LINK'
  | 'DELETE_CODE'
  | 'PROMO_CODES'
  | 'PLU'
  | 'PRICE'
  | 'PROMOTION'
  | 'SALE_FIX'
  | 'BLOCK'

/** Pola zależne od polecenia; `weighed`, `pack`, `move`, `unblock` i `vatPercent` to odpowiedzi na pytanie serwera. */
export type QuickRequest = {
  command: QuickCommand
  code: string
  target?: string
  price?: number
  to?: string
  weighed?: boolean
  pack?: number
  move?: boolean
  unblock?: boolean
  vatPercent?: number
}

/** Bez odpowiedzi do wyboru osoba podaje artykuł w polu `target`. */
export type QuickQuestion = { text: string; options: { label: string; answer: Partial<QuickRequest> }[] }

type QuickReply = { reply: AssistantReply | null; question: QuickQuestion | null }

type AssistantReply = {
  conversation: AssistantConversationSummary
  question: AssistantMessage
  answer: AssistantMessage
}

/** Limity jak na serwerze. */
export const MAX_FILES = 10
export const MAX_QUESTION = 3500

/** Odpowiedź to kilka rund modelu i narzędzi, ze zdjęciami jeszcze odczyt etykiety. */
const ASK_TIMEOUT_MS = 180_000
/**
 * Co ile odświeżyć stan zleceń, dopóki komputer sklepu nad nimi pracuje. Zmiany przychodzą strumieniem na żywo
 * (`ASSISTANT_TOPICS`), więc przy działającym strumieniu tylko na zapas.
 */
const ACTIVE_REFRESH_MS = 5_000
const LIVE_REFRESH_MS = 30_000
/** Tematy na żywo, po których zmienia się coś w rozmowie (jak `use-live-events.ts` w przeglądarce). */
export const ASSISTANT_TOPICS = new Set([
  'product-code-links',
  'plu-codes',
  'promotion-requests',
  'sale-fixes',
  'transfer-notes',
  'stock-transfers',
  'store-protocols',
  'article-deletions',
  'new-articles',
])

const path = (storeId: string) => `/stores/${storeId}/assistant`
const statusKey = (storeId: string) => ['stores', storeId, 'assistant', 'status'] as const
export const conversationKey = (storeId: string, id: string) =>
  ['stores', storeId, 'assistant', 'conversations', id] as const

export const assistantPhotoPath = (storeId: string, id: string) => `/api${path(storeId)}/photos/${id}`

export const codeLinkWorking = (link: CodeLink) =>
  link.status === 'WAITING' || (link.status === 'NO_ARTICLE' && link.articleQueued && !link.failure)
export const pluWorking = (request: PluCode) =>
  request.status === 'LINKING' || request.status === 'WAITING' || request.status === 'RUNNING'
export const newArticleWorking = (article: NewArticle) =>
  article.status === 'LOADING' || article.status === 'CARD' || article.status === 'PRICES'

const hasWork = (message: AssistantMessage) =>
  message.codeProposals.some(({ link }) => link && codeLinkWorking(link)) ||
  message.pluProposals.some(({ request }) => request && pluWorking(request)) ||
  message.articleProposals.some(({ order }) => order && newArticleWorking(order)) ||
  message.promoProposals.some(({ request }) => taskWorking(request)) ||
  message.saleFixProposals.some(({ request }) => taskWorking(request)) ||
  message.transferProposals.some(({ request }) => taskWorking(request)) ||
  message.protocolProposals.some(({ request }) => taskWorking(request)) ||
  message.deleteProposals.some(({ request }) => deletionWorking(request)) ||
  !!message.transferNotes?.notes.some(transferNoteWorking)

/** Starszy serwer nie zna wszystkich list; bez nich ekran by się wywrócił. */
const complete = (message: AssistantMessage): AssistantMessage => ({
  ...message,
  photos: message.photos ?? [],
  articles: message.articles ?? [],
  codeProposals: message.codeProposals ?? [],
  articleProposals: message.articleProposals ?? [],
  pluProposals: message.pluProposals ?? [],
  promoProposals: message.promoProposals ?? [],
  saleFixProposals: message.saleFixProposals ?? [],
  transferProposals: message.transferProposals ?? [],
  deleteProposals: message.deleteProposals ?? [],
  protocolProposals: message.protocolProposals ?? [],
  answered: message.answered ?? [],
  toolCalls: message.toolCalls ?? [],
})

export function useAssistantStatus(storeId: string) {
  return useQuery({
    queryKey: statusKey(storeId),
    queryFn: () => api<AssistantStatus>(path(storeId)),
    enabled: storeId !== '',
  })
}

export function useAssistantConversation(storeId: string, id: string | null) {
  return useQuery({
    queryKey: conversationKey(storeId, id ?? ''),
    queryFn: async () => {
      const conversation = await api<AssistantConversation>(`${path(storeId)}/conversations/${id}`)
      return { ...conversation, messages: conversation.messages.map(complete) }
    },
    enabled: storeId !== '' && id !== null,
    // Stan zleceń mógł się zmienić od ostatniego otwarcia rozmowy.
    staleTime: 30_000,
    refetchInterval: (query) =>
      query.state.data?.messages.some(hasWork) ? (isLiveConnected() ? LIVE_REFRESH_MS : ACTIVE_REFRESH_MS) : false,
    // Rozmowy usuniętej albo z innego sklepu nie ma po co szukać drugi raz.
    retry: (count, error) => !(error instanceof ApiError && error.status === 404) && count < 1,
  })
}

/** Raport z odpowiedzi, policzony na serwerze z bieżących danych. */
export function useReportView(storeId: string, conversationId: string, messageId: string, index: number) {
  return useQuery({
    queryKey: ['stores', storeId, 'assistant-report', messageId, index],
    queryFn: () =>
      api<AssistantReportView>(
        `${path(storeId)}/conversations/${conversationId}/messages/${messageId}/reports/${index}`,
        { timeoutMs: 60_000 },
      ),
    enabled: storeId !== '',
    staleTime: 60_000,
  })
}

const codeLinksKey = (storeId: string) => ['stores', storeId, 'product-code-links'] as const
const newArticlesKey = (storeId: string) => ['stores', storeId, 'new-articles'] as const
/** Listy całego sklepu pokazują te same zlecenia co kafelki w rozmowie. */
export const storeListKeys = (storeId: string) => [codeLinksKey(storeId), newArticlesKey(storeId)]

/** Wszystkie zatwierdzone kody sklepu, najpierw czekające. */
export function useCodeLinks(storeId: string, enabled: boolean) {
  return useQuery({ queryKey: codeLinksKey(storeId), queryFn: () => proposalApi.codeLinks(storeId), enabled })
}

/** Wszystkie zakładane kartoteki sklepu, najpierw niedokończone. */
export function useNewArticles(storeId: string, enabled: boolean) {
  return useQuery({ queryKey: newArticlesKey(storeId), queryFn: () => proposalApi.newArticles(storeId), enabled })
}

/** „Nie” na pytanie w rozmowie albo jego cofnięcie (`answered` = false). */
export const answerQuestion = (
  storeId: string,
  conversationId: string,
  messageId: string,
  kind: QuestionKind,
  answered: boolean,
) =>
  api<void>(`${path(storeId)}/conversations/${conversationId}/messages/${messageId}/answered`, {
    method: 'PUT',
    json: { kind, answered },
  })

/** Odpowiedź od razu trafia do pamięci rozmowy, więc nowa rozmowa nie miga wczytywaniem. */
function remember(queryClient: QueryClient, storeId: string, { conversation, question, answer }: AssistantReply) {
  queryClient.setQueryData<AssistantConversation>(conversationKey(storeId, conversation.id), (current) => ({
    id: conversation.id,
    title: conversation.title,
    messages: [...(current?.messages ?? []), complete(question), complete(answer)],
  }))
}

/** Szybkie polecenie; pytanie serwera (`question`) niczego nie zapisuje. */
export function useQuickCommand(storeId: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (body: QuickRequest & { conversationId: string | null }) =>
      api<QuickReply>(`${path(storeId)}/quick`, { method: 'POST', json: body }),
    onSuccess: ({ reply }) => {
      if (!reply) return
      remember(queryClient, storeId, reply)
      void queryClient.invalidateQueries({ queryKey: statusKey(storeId) })
    },
  })
}

export function useAskAssistant(storeId: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: ({ files, ...body }: { question: string; conversationId: string | null; files: AssistantFile[] }) => {
      const url = `${path(storeId)}/ask`
      if (files.length === 0) {
        return api<AssistantReply>(url, { method: 'POST', json: body, timeoutMs: ASK_TIMEOUT_MS })
      }
      const form = new FormData()
      form.append('question', body.question)
      if (body.conversationId) form.append('conversationId', body.conversationId)
      files.forEach((file) => form.append('files', filePart(file.uri, file.name, file.type)))
      return api<AssistantReply>(url, { method: 'POST', form, timeoutMs: ASK_TIMEOUT_MS })
    },
    onSuccess: (reply) => remember(queryClient, storeId, reply),
    onSettled: (_reply, error, { conversationId }) => {
      void queryClient.invalidateQueries({ queryKey: statusKey(storeId) })
      // Zerwane połączenie: serwer mógł odpowiedzieć i zapisać rozmowę mimo błędu w telefonie.
      if (error && conversationId) {
        void queryClient.invalidateQueries({ queryKey: conversationKey(storeId, conversationId) })
      }
    },
  })
}

export function useConversationActions(storeId: string) {
  const queryClient = useQueryClient()
  const onSuccess = () => queryClient.invalidateQueries({ queryKey: statusKey(storeId) })
  return {
    remove: useMutation({
      mutationFn: (id: string) => api<void>(`${path(storeId)}/conversations/${id}`, { method: 'DELETE' }),
      onSuccess,
    }),
    restore: useMutation({
      mutationFn: (id: string) =>
        api<AssistantConversationSummary>(`${path(storeId)}/conversations/${id}/restore`, { method: 'POST' }),
      onSuccess,
    }),
  }
}

/** Żądania pod przyciskami propozycji; po każdym rozmowa odświeża się i pokazuje nowy stan. */
export const proposalApi = {
  codeLinks: (storeId: string) => api<CodeLink[]>(`/stores/${storeId}/product-code-links`),
  newArticles: (storeId: string) => api<NewArticle[]>(`/stores/${storeId}/new-articles`),
  linkCodes: (
    storeId: string,
    codes: {
      itm8: string
      ean: string
      noDeposit: boolean
      salePack: number | null
      priceFactor: number | null
      moved: boolean
      removal?: boolean
    }[],
  ) => api<CodeLink[]>(`/stores/${storeId}/product-code-links/batch`, { method: 'POST', json: { codes } }),
  retryLink: (storeId: string, id: string) =>
    api<CodeLink>(`/stores/${storeId}/product-code-links/${id}/retry`, { method: 'POST' }),
  retryLinks: (storeId: string, ids: string[]) =>
    api<CodeLink[]>(`/stores/${storeId}/product-code-links/retry`, { method: 'POST', json: { ids } }),
  markLinked: (storeId: string, id: string, done: boolean) =>
    api<CodeLink>(`/stores/${storeId}/product-code-links/${id}/done`, { method: done ? 'POST' : 'DELETE' }),
  cancelLink: (storeId: string, id: string) =>
    api<void>(`/stores/${storeId}/product-code-links/${id}`, { method: 'DELETE' }),
  restoreLink: (storeId: string, id: string) =>
    api<CodeLink>(`/stores/${storeId}/product-code-links/${id}/restore`, { method: 'POST' }),
  linkArticleDraft: (storeId: string, id: string) =>
    api<LinkArticleDraft>(`/stores/${storeId}/product-code-links/${id}/article`),
  createLinkArticle: (storeId: string, id: string, prices: { purchasePrice: number; salePrice: number }) =>
    api<CodeLink>(`/stores/${storeId}/product-code-links/${id}/article`, { method: 'POST', json: prices }),

  createPlu: (storeId: string, proposals: PluProposal[]) =>
    api<PluCode[]>(`/stores/${storeId}/plu-codes/batch`, {
      method: 'POST',
      json: {
        items: proposals.map((proposal) => ({
          proposalId: proposal.id,
          itm8: proposal.itm8,
          composition: proposal.composition,
          producer: proposal.producer,
          storage: proposal.storage,
          shelfLifeDays: proposal.shelfLifeDays,
          replace: !!proposal.replacedPlu,
          remove: !!proposal.removedPlu,
          clear: proposal.clear ?? [],
        })),
      },
    }),
  retryPlu: (storeId: string, ids: string[]) =>
    api<PluCode[]>(`/stores/${storeId}/plu-codes/retry`, { method: 'POST', json: { ids } }),
  cancelPlu: (storeId: string, id: string) =>
    api<PluCode>(`/stores/${storeId}/plu-codes/${id}/cancel`, { method: 'POST' }),
  restorePlu: (storeId: string, id: string) =>
    api<PluCode>(`/stores/${storeId}/plu-codes/${id}/restore`, { method: 'POST' }),

  newArticleDraft: (storeId: string, { ean, name, brand, size, weighed, deposit }: ArticleProposal) =>
    api<NewArticleDraft>(`/stores/${storeId}/new-articles/draft`, {
      method: 'POST',
      json: { ean, name, brand, size, weighed, deposit },
      timeoutMs: 90_000,
    }),
  createNewArticle: (storeId: string, request: NewArticleRequest) =>
    api<NewArticle>(`/stores/${storeId}/new-articles`, { method: 'POST', json: request }),
  newArticleStep: (storeId: string, id: string, step: 'retry' | 'confirm' | 'restore') =>
    api<NewArticle>(`/stores/${storeId}/new-articles/${id}/${step}`, { method: 'POST' }),
  cancelNewArticle: (storeId: string, id: string) =>
    api<void>(`/stores/${storeId}/new-articles/${id}`, { method: 'DELETE' }),
}

export type NomenclatureOption = { code: string; name: string; level: 'REGION' | 'FAMILY' | 'SUBFAMILY' }

export function useNomenclatures(storeId: string) {
  return useQuery({
    queryKey: ['stores', storeId, 'reports', 'nomenclatures'],
    queryFn: () => api<NomenclatureOption[]>(`/stores/${storeId}/reports/nomenclatures`),
  })
}

export function useDepositKinds(storeId: string) {
  return useQuery({
    queryKey: ['stores', storeId, 'deposit-kinds'],
    queryFn: () => api<{ code: number; name: string; value: number }[]>(`/stores/${storeId}/deposit-kinds`),
  })
}

export type PriceInputs = { supplierId: string | null; subfamily: string; unitNet: number; vat: number }

/** Cena sugerowana brutto do danych formularza; bez kompletu nie pyta. */
export function useSuggestedPrice(storeId: string, inputs: PriceInputs | null) {
  return useQuery({
    queryKey: ['stores', storeId, 'new-articles', 'price', inputs],
    queryFn: () => {
      const { supplierId, subfamily, unitNet, vat } = inputs!
      const supplier = supplierId ? `&supplierId=${supplierId}` : ''
      return api<{ suggested: number | null }>(
        `/stores/${storeId}/new-articles/price?subfamily=${subfamily}&unitNet=${unitNet}&vat=${vat}${supplier}`,
      )
    },
    enabled: inputs !== null,
    placeholderData: (previous) => previous,
  })
}

/** Sekcja wagi i format etykiety każdej sekcji, zapamiętane w telefonie (jak w przeglądarce na stanowisku). */
export type PluSettings = { section: '1' | '2'; formats: Record<'1' | '2', string> }

const PLU_SETTINGS_KEY = 'intermanage.plu-settings'
const DEFAULT_PLU: PluSettings = { section: '1', formats: { '1': '83', '2': '' } }

export async function readPluSettings(): Promise<PluSettings> {
  try {
    const saved = JSON.parse((await readStored(PLU_SETTINGS_KEY)) ?? 'null') as Partial<PluSettings> | null
    if (!saved) return DEFAULT_PLU
    return { section: saved.section === '2' ? '2' : '1', formats: { ...DEFAULT_PLU.formats, ...saved.formats } }
  } catch {
    return DEFAULT_PLU
  }
}

export const writePluSettings = (settings: PluSettings) => writeStored(PLU_SETTINGS_KEY, JSON.stringify(settings))
