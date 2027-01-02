import { type QueryClient, useMutation, useQuery, useQueryClient } from '@tanstack/react-query'

import { api } from '@/lib/api'
import type { AiUsageSummary } from '@/lib/types'

import type { DeleteProposal } from './article-deletions'
import type { CodeProposal } from './code-links'
import type { ArticleProposal } from './new-articles-api'
import type { PluProposal } from './plu-codes'
import type { PromoProposal } from './promotions'
import type { SaleFixProposal } from './sale-fixes'
import type { ProtocolProposal } from './store-protocols'
import type { TransferProposal } from './stock-transfers-api'
import type { AssistantTransferNotes } from './transfer-notes-api'

/** Artykuł, o który pytano: dane z karty artykułu z chwili odpowiedzi. */
export type AssistantArticle = {
  itm8: string
  ean: string | null
  name: string | null
  brand: string | null
  unit: string | null
  active: boolean | null
  stock: number | null
  rotation: number | null
  caseSize: number | null
  salePrice: number | null
  purchasePrice: number | null
  vatPercent: number | null
  marginPercent: number | null
  promoPrice: number | null
  promoFrom: string | null
  promoTo: string | null
  cadencier: boolean
  nomenclature: string | null
  reportGeneratedAt: string | null
  /** Ostatni różni dostawcy z przyjęć, od najnowszego (najwyżej 3). */
  suppliers: { code: string | null; name: string; lastDelivery: string }[]
  /** Ostatnia gazetka (też trwająca): MEA z numerem i tytułem albo gazetka sklepu bez nich. */
  leafletPromotion: { number: string | null; title: string | null; from: string; to: string } | null
  tillPromotion: { price: number; regularPrice: number | null; from: string; to: string } | null
  /** Straty w okresach, o które pytano; % sprzedaży brutto, pusty bez sprzedaży. */
  losses: { from: string; to: string; value: number; percent: number | null }[]
  /** Inny sklep, z którego są dane; brak = sklep rozmowy. */
  store?: { number: string; name: string } | null
  /** Numer PLU wagi i kod 24; karty zapisane wcześniej ich nie mają. */
  pluCode?: string | null
  scaleCode?: string | null
}

/** Pytanie asystenta z odpowiedziami do kliknięcia. */
export type AssistantChoice = { question: string; options: string[] }

/** Rodzaj pytania nad polem tekstu; `LABELS`: cenówki z założonymi kodami PLU. */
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

/** Raport aplikacji przy odpowiedzi: adres z filtrami i filtry słowami. */
export type AssistantReport = { path: string; title: string; details: string }

/** Komórka tabeli: tekst, liczba, dzień RRRR-MM-DD (DATE, MONTH) albo brak. */
export type AssistantCell = string | number | null

export type AssistantColumn = {
  label: string
  kind: 'TEXT' | 'DATE' | 'MONTH' | 'MONEY' | 'PRICE' | 'QUANTITY' | 'PERCENT'
}

/** Tabela z wyniku narzędzia; `itm8` wiersza, gdy wiersz jest artykułem. */
export type AssistantTable = {
  title: string
  columns: AssistantColumn[]
  rows: { itm8: string | null; cells: AssistantCell[] }[]
  total: AssistantCell[] | null
}

/** Informacja z internetu; `suggestions`: HTML podpowiedzi Google, pokazywany bez zmian (wymóg Google). */
export type AssistantWebResult = {
  kind: 'SEARCH' | 'PAGE'
  /** Szukane hasło albo adres strony. */
  subject: string
  text: string
  sources: { url: string; title: string }[]
  suggestions: string | null
}

export type AssistantToolCall = { name: string; summary: string }

export type AssistantMessage = {
  id: string
  role: 'USER' | 'ASSISTANT'
  content: string
  /** Id zdjęć przy pytaniu. */
  photos: string[]
  /** Id skanów PDF przy pytaniu. */
  documents: string[]
  /** Pozostałe pliki przy pytaniu (Excel, Word, CSV…), do pobrania. */
  files: { id: string; name: string }[]
  articles: AssistantArticle[]
  codeProposals: CodeProposal[]
  articleProposals: ArticleProposal[]
  pluProposals: PluProposal[]
  promoProposals: PromoProposal[]
  saleFixProposals: SaleFixProposal[]
  transferProposals: TransferProposal[]
  deleteProposals: DeleteProposal[]
  protocolProposals: ProtocolProposal[]
  transferNotes: AssistantTransferNotes | null
  choice: AssistantChoice | null
  /** Pytania, na które osoba odpowiedziała „Nie” albo które już załatwiła. */
  answered: QuestionKind[]
  reports: AssistantReport[]
  tables: AssistantTable[]
  webResults: AssistantWebResult[]
  toolCalls: AssistantToolCall[]
  totalTokens: number | null
  createdAt: string
}

export type AssistantConversationSummary = { id: string; title: string; updatedAt: string }

export type AssistantConversation = { id: string; title: string; messages: AssistantMessage[] }

export type AssistantStatus = {
  configured: boolean
  lastSaleDate: string | null
  conversations: AssistantConversationSummary[]
  /** Szybkie polecenia, które osoba może zlecić w tym sklepie; działają też bez klucza AI. */
  quickCommands: QuickCommand[]
}

export type AssistantReply = {
  conversation: AssistantConversationSummary
  question: AssistantMessage
  answer: AssistantMessage
  usage: AiUsageSummary | null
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

export type QuickReply = { reply: AssistantReply | null; question: QuickQuestion | null }

const statusKey = (storeId: string) => ['stores', storeId, 'assistant'] as const
const conversationKey = (storeId: string, id: string) => ['stores', storeId, 'assistant', 'conversations', id] as const

export const assistantPhotoUrl = (storeId: string, id: string) => `/api/stores/${storeId}/assistant/photos/${id}`

export function useAssistantStatus(storeId: string) {
  return useQuery({
    queryKey: statusKey(storeId),
    queryFn: () => api<AssistantStatus>(`/stores/${storeId}/assistant`),
  })
}

export function useAssistantConversation(storeId: string, id: string | null) {
  return useQuery({
    queryKey: conversationKey(storeId, id ?? ''),
    queryFn: () => api<AssistantConversation>(`/stores/${storeId}/assistant/conversations/${id}`),
    enabled: id != null,
  })
}

/**
 * Odpowiedź od razu trafia do pamięci zapytań rozmowy, żeby nowa rozmowa nie migała wczytywaniem po przejściu na jej
 * adres.
 */
function remember(queryClient: QueryClient, storeId: string, reply: AssistantReply) {
  queryClient.setQueryData<AssistantConversation>(conversationKey(storeId, reply.conversation.id), (current) => ({
    id: reply.conversation.id,
    title: reply.conversation.title,
    messages: [...(current?.messages ?? []), reply.question, reply.answer],
  }))
}

/** Szybkie polecenie; pytanie serwera (`question`) niczego nie zapisuje. */
export function useQuickCommand(storeId: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (body: QuickRequest & { conversationId: string | null }) =>
      api<QuickReply>(`/stores/${storeId}/assistant/quick`, { method: 'POST', json: body }),
    onSuccess: ({ reply }) => {
      if (reply) remember(queryClient, storeId, reply)
    },
  })
}

/** Pytanie do asystenta. */
export function useAskAssistant(storeId: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: ({ photos, ...body }: { question: string; conversationId: string | null; photos: File[] }) => {
      const path = `/stores/${storeId}/assistant/ask`
      if (photos.length === 0) return api<AssistantReply>(path, { method: 'POST', json: body })
      const formData = new FormData()
      formData.append('question', body.question)
      if (body.conversationId) formData.append('conversationId', body.conversationId)
      photos.forEach((photo) => formData.append('files', photo))
      return api<AssistantReply>(path, { method: 'POST', formData })
    },
    onSuccess: (reply) => remember(queryClient, storeId, reply),
  })
}

/** „Nie” na pytanie nad polem tekstu albo jego cofnięcie (`answered` = false). */
export function useAnswerQuestion(storeId: string, conversationId: string) {
  return useMutation({
    mutationFn: ({ messageId, ...body }: { messageId: string; kind: QuestionKind; answered: boolean }) =>
      api<void>(`/stores/${storeId}/assistant/conversations/${conversationId}/messages/${messageId}/answered`, {
        method: 'PUT',
        json: body,
      }),
  })
}

export function useDeleteAssistantConversation(storeId: string) {
  return useMutation({
    mutationFn: (id: string) => api<void>(`/stores/${storeId}/assistant/conversations/${id}`, { method: 'DELETE' }),
  })
}

export function useRestoreAssistantConversation(storeId: string) {
  return useMutation({
    mutationFn: (id: string) =>
      api<AssistantConversationSummary>(`/stores/${storeId}/assistant/conversations/${id}/restore`, {
        method: 'POST',
      }),
  })
}
