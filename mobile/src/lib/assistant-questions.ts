import type {
  ArticleProposal,
  AssistantChoice,
  AssistantMessage,
  CodeProposal,
  PluCode,
  PluProposal,
  QuestionKind,
} from './assistant'
import {
  sameTransfer,
  type DeleteProposal,
  type PromoProposal,
  type ProtocolProposal,
  type SaleFixProposal,
  type StockTransferProposal,
} from './assistant-tasks'

// Zasady jak w frontend/src/features/assistant/pending-questions.ts. MM do innego sklepu ma w telefonie własny kafelek.

export type PendingQuestion = { messageId: string } & (
  | { kind: 'CODES'; proposals: CodeProposal[] }
  | { kind: 'ARTICLES'; proposals: ArticleProposal[] }
  | { kind: 'PLU'; proposals: PluProposal[] }
  | { kind: 'PROMOTIONS'; proposals: PromoProposal[] }
  | { kind: 'SALE_FIX'; proposals: SaleFixProposal[] }
  | { kind: 'ARTICLE_DELETE'; proposals: DeleteProposal[] }
  | { kind: 'TRANSFER'; proposals: StockTransferProposal[] }
  | { kind: 'PROTOCOL'; proposals: ProtocolProposal[] }
  | { kind: 'LABELS'; requests: PluCode[] }
  | { kind: 'CHOICE'; choice: AssistantChoice }
)

/** O cenówki pytamy przy świeżo założonych kodach; w starej rozmowie zostaje przycisk w kafelku. */
const LABELS_WINDOW_MS = 2 * 24 * 60 * 60 * 1000

const IN_PROGRESS = new Set(['LINKING', 'WAITING', 'RUNNING'])

/** Dzień w telefonie, RRRR-MM-DD. */
function todayIso() {
  const now = new Date()
  const two = (part: number) => String(part).padStart(2, '0')
  return `${now.getFullYear()}-${two(now.getMonth() + 1)}-${two(now.getDate())}`
}

/**
 * Pytanie z odpowiedziami z ostatniej wiadomości dotyczyło MM (np. „Który artykuł?”), a osoba tymczasem ją utworzyła
 * albo odrzuciła. Gdy ta wiadomość nie ma MM, liczy się MM z poprzedniej odpowiedzi, utworzona już po pytaniu.
 */
function choiceSettledByNote(messages: AssistantMessage[]) {
  const [last, previous] = messages
    .filter(({ role }) => role === 'ASSISTANT')
    .slice(-2)
    .reverse()
  if (!last) return false
  const own = last.transferNotes?.notes ?? []
  const notes = own.length > 0 ? own : (previous?.transferNotes?.notes ?? [])
  const asked = new Date(last.createdAt).getTime()
  return (
    notes.length > 0 &&
    notes.every(({ status, approvedAt }) =>
      approvedAt
        ? status !== 'DRAFT' && new Date(approvedAt).getTime() > asked
        : own.length > 0 && status === 'CANCELLED',
    )
  )
}

/**
 * Pytania rozmowy czekające na odpowiedź, pod id wiadomości. Propozycja powtórzona w nowszej odpowiedzi zastępuje
 * starszą (obie zatwierdzone zrobiłyby to samo dwa razy), a pytanie, na które osoba odpowiedziała „Nie”, nie wraca.
 */
export function pendingQuestions(messages: AssistantMessage[]): Map<string, PendingQuestion[]> {
  const result = new Map<string, PendingQuestion[]>()
  const push = (question: PendingQuestion) =>
    result.set(question.messageId, [...(result.get(question.messageId) ?? []), question])
  const seen = new Set<string>()
  const newerTransfers: StockTransferProposal[] = []
  /** Niezatwierdzone propozycje, których nie ma w nowszej wiadomości (zatwierdzona nowsza też zasłania starszą). */
  const fresh = <T>(items: T[], key: (item: T) => string, pending: (item: T) => boolean) => {
    const found = items.filter((item) => pending(item) && !seen.has(key(item)))
    items.forEach((item) => seen.add(key(item)))
    return found
  }
  for (let index = messages.length - 1; index >= 0; index--) {
    const message = messages[index]
    if (message.role !== 'ASSISTANT') continue
    const messageId = message.id
    const open = (kind: QuestionKind) => !message.answered.includes(kind)

    const promotions = fresh(
      message.promoProposals,
      ({ promotion }) => `${promotion.dateTo == null ? 'price' : 'promo'}:${promotion.itm8}`,
      ({ request, promotion }) => !request && (promotion.dateTo == null || promotion.dateTo >= todayIso()),
    )
    if (promotions.length > 0 && open('PROMOTIONS')) push({ messageId, kind: 'PROMOTIONS', proposals: promotions })
    const saleFixes = fresh(
      message.saleFixProposals,
      ({ fix }) => `fix:${fix.itm8}`,
      ({ request }) => !request,
    )
    if (saleFixes.length > 0 && open('SALE_FIX')) push({ messageId, kind: 'SALE_FIX', proposals: saleFixes })
    // Poprawione przeniesienie zastępuje starsze, gdy ma ten sam artykuł na plusie: oba podwoiłyby stan.
    const transfers = message.transferProposals.filter(
      (proposal) => !proposal.request && !newerTransfers.some((newer) => sameTransfer(newer, proposal)),
    )
    newerTransfers.push(...message.transferProposals)
    if (transfers.length > 0 && open('TRANSFER')) push({ messageId, kind: 'TRANSFER', proposals: transfers })
    const deletions = fresh(
      message.deleteProposals,
      ({ deletion }) => `delete:${deletion.itm8}`,
      ({ request }) => !request,
    )
    if (deletions.length > 0 && open('ARTICLE_DELETE')) {
      push({ messageId, kind: 'ARTICLE_DELETE', proposals: deletions })
    }
    // Poprawiony protokół tego samego rodzaju zastępuje starszy: oba zdjęłyby towar ze stanu dwa razy.
    const protocols = fresh(
      message.protocolProposals,
      ({ protocol }) => `protocol:${protocol.kind}`,
      ({ request }) => !request,
    )
    if (protocols.length > 0 && open('PROTOCOL')) push({ messageId, kind: 'PROTOCOL', proposals: protocols })
    const codes = fresh(
      message.codeProposals,
      (proposal) => (proposal.removal ? `remove:${proposal.itm8}:${proposal.ean}` : `code:${proposal.ean}`),
      (proposal) => !proposal.link,
    )
    // Dopięcie i usunięcie to osobne pytania, także gdy przyszły w jednej odpowiedzi.
    const [removals, links] = [codes.filter(({ removal }) => removal), codes.filter(({ removal }) => !removal)]
    for (const proposals of [removals, links]) {
      if (proposals.length > 0 && open('CODES')) push({ messageId, kind: 'CODES', proposals })
    }
    const articles = fresh(
      message.articleProposals,
      (proposal) => `article:${proposal.ean ?? `${proposal.name} ${proposal.brand ?? ''}`}`,
      (proposal) => !proposal.order,
    )
    if (articles.length > 0 && open('ARTICLES')) push({ messageId, kind: 'ARTICLES', proposals: articles })
    const plu = fresh(
      message.pluProposals,
      (proposal) => `plu:${proposal.itm8}`,
      (proposal) => !proposal.request,
    )
    if (plu.length > 0 && open('PLU')) push({ messageId, kind: 'PLU', proposals: plu })

    const requests = message.pluProposals.flatMap(({ request }) => (request ? [request] : []))
    const done = requests.filter(
      (request) =>
        request.status === 'DONE' &&
        !request.textsOnly &&
        !request.removePlu &&
        !!request.createdAt &&
        Date.now() - new Date(request.createdAt).getTime() < LABELS_WINDOW_MS,
    )
    if (done.length > 0 && open('LABELS') && !requests.some(({ status }) => IN_PROGRESS.has(status))) {
      push({ messageId, kind: 'LABELS', requests: done })
    }
    // Pytanie z odpowiedziami żyje do następnej wiadomości; w telefonie stoi na końcu, tuż nad polem tekstu.
    if (message.choice && index === messages.length - 1 && open('CHOICE') && !choiceSettledByNote(messages)) {
      push({ messageId, kind: 'CHOICE', choice: message.choice })
    }
  }
  return result
}

/** Odłożone („Nie”), a niezałatwione: ślad w rozmowie z powrotem do pytania. */
const DECLINED: { kind: QuestionKind; label: string; pending: (message: AssistantMessage) => boolean }[] = [
  {
    kind: 'PROMOTIONS',
    label: 'promocje i zmiany cen',
    pending: (message) => message.promoProposals.some(({ request }) => !request),
  },
  {
    kind: 'SALE_FIX',
    label: 'naprawa karty artykułu',
    pending: (message) => message.saleFixProposals.some(({ request }) => !request),
  },
  {
    kind: 'TRANSFER',
    label: 'przeniesienie stanu',
    pending: (message) => message.transferProposals.some(({ request }) => !request),
  },
  {
    kind: 'ARTICLE_DELETE',
    label: 'usunięcie artykułu',
    pending: (message) => message.deleteProposals.some(({ request }) => !request),
  },
  {
    kind: 'PROTOCOL',
    label: 'protokół',
    pending: (message) => message.protocolProposals.some(({ request }) => !request),
  },
  {
    kind: 'CODES',
    label: 'zmiany kodów EAN',
    pending: (message) => message.codeProposals.some(({ link }) => !link),
  },
  {
    kind: 'ARTICLES',
    label: 'nowe kartoteki',
    pending: (message) => message.articleProposals.some(({ order }) => !order),
  },
  {
    kind: 'PLU',
    label: 'kody PLU',
    pending: (message) => message.pluProposals.some(({ request }) => !request),
  },
]

export const declinedQuestions = (message: AssistantMessage) =>
  DECLINED.filter(({ kind, pending }) => message.answered.includes(kind) && pending(message))
