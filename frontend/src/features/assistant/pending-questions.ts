import { todayIso } from '@/lib/dates'

import type { AssistantChoice, AssistantMessage, QuestionKind } from './api'
import type { DeleteProposal } from './article-deletions'
import type { CodeProposal } from './code-links'
import type { ArticleProposal } from './new-articles-api'
import type { PluCode, PluProposal } from './plu-codes'
import type { PromoProposal } from './promotions'
import type { SaleFixProposal } from './sale-fixes'
import type { ProtocolProposal } from './store-protocols'
import { sameTransfer, type TransferProposal } from './stock-transfers-api'
import type { TransferNote } from './transfer-notes-api'

export type PendingQuestion = { messageId: string; kind: QuestionKind } & (
  | { kind: 'CODES'; proposals: CodeProposal[] }
  | { kind: 'ARTICLES'; proposals: ArticleProposal[] }
  | { kind: 'PLU'; proposals: PluProposal[] }
  | { kind: 'PROMOTIONS'; proposals: PromoProposal[] }
  | { kind: 'SALE_FIX'; proposals: SaleFixProposal[] }
  | { kind: 'ARTICLE_DELETE'; proposals: DeleteProposal[] }
  | { kind: 'TRANSFER'; proposals: TransferProposal[] }
  | { kind: 'PROTOCOL'; proposals: ProtocolProposal[] }
  | { kind: 'TRANSFER_NOTE'; note: TransferNote }
  | { kind: 'LABELS'; requests: PluCode[] }
  | { kind: 'CHOICE'; choice: AssistantChoice }
)

/** O cenówki pytamy przy świeżo założonych kodach; w starej rozmowie zostaje przycisk w kafelku. */
const LABELS_WINDOW_MS = 2 * 24 * 60 * 60 * 1000

const IN_PROGRESS = new Set(['LINKING', 'WAITING', 'RUNNING'])

/**
 * Pytanie z odpowiedziami z ostatniej wiadomości dotyczyło MM (np. „Który artykuł?”), a osoba tymczasem ją utworzyła
 * albo odrzuciła. Gdy ta wiadomość nie ma MM, liczy się MM z poprzedniej odpowiedzi, utworzona już po pytaniu.
 */
export function choiceSettledByNote(messages: AssistantMessage[]) {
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
 * Pytania rozmowy czekające na kliknięcie, od najnowszego. Propozycja powtórzona w nowszej odpowiedzi zastępuje starszą,
 * a pytanie, na które osoba odpowiedziała „Nie”, nie wraca. Pytanie z odpowiedziami do wyboru żyje do następnej
 * wiadomości albo do utworzenia MM, której dotyczyło.
 */
export function pendingQuestions(messages: AssistantMessage[]): PendingQuestion[] {
  const result: PendingQuestion[] = []
  const seen = new Set<string>()
  const newerTransfers: TransferProposal[] = []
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

    if (message.choice && index === messages.length - 1 && open('CHOICE') && !choiceSettledByNote(messages)) {
      result.push({ messageId, kind: 'CHOICE', choice: message.choice })
    }
    const promotions = fresh(
      message.promoProposals,
      ({ promotion }) => `${promotion.dateTo == null ? 'price' : 'promo'}:${promotion.itm8}`,
      ({ request, promotion }) => !request && (promotion.dateTo == null || promotion.dateTo >= todayIso()),
    )
    if (promotions.length > 0 && open('PROMOTIONS')) {
      result.push({ messageId, kind: 'PROMOTIONS', proposals: promotions })
    }
    const saleFixes = fresh(
      message.saleFixProposals,
      ({ fix }) => `fix:${fix.itm8}`,
      ({ request }) => !request,
    )
    if (saleFixes.length > 0 && open('SALE_FIX')) {
      result.push({ messageId, kind: 'SALE_FIX', proposals: saleFixes })
    }
    // Poprawione przeniesienie zastępuje starsze, gdy ma ten sam artykuł na plusie: oba podwoiłyby stan.
    const transfers = message.transferProposals.filter(
      (proposal) => !proposal.request && !newerTransfers.some((newer) => sameTransfer(newer, proposal)),
    )
    newerTransfers.push(...message.transferProposals)
    if (transfers.length > 0 && open('TRANSFER')) {
      result.push({ messageId, kind: 'TRANSFER', proposals: transfers })
    }
    const deletions = fresh(
      message.deleteProposals,
      ({ deletion }) => `delete:${deletion.itm8}`,
      ({ request }) => !request,
    )
    if (deletions.length > 0 && open('ARTICLE_DELETE')) {
      result.push({ messageId, kind: 'ARTICLE_DELETE', proposals: deletions })
    }
    // Poprawiony protokół tego samego rodzaju zastępuje starszy: oba zdjęłyby towar ze stanu dwa razy.
    const protocols = fresh(
      message.protocolProposals,
      ({ protocol }) => `protocol:${protocol.kind}`,
      ({ request }) => !request,
    )
    if (protocols.length > 0 && open('PROTOCOL')) {
      result.push({ messageId, kind: 'PROTOCOL', proposals: protocols })
    }
    const notes = fresh(
      message.transferNotes?.notes ?? [],
      (note) => `note:${note.id}`,
      (note) => note.status === 'DRAFT',
    )
    if (open('TRANSFER_NOTE')) {
      notes.forEach((note) => result.push({ messageId, kind: 'TRANSFER_NOTE', note }))
    }
    const codes = fresh(
      message.codeProposals,
      (proposal) => (proposal.removal ? `remove:${proposal.itm8}:${proposal.ean}` : `code:${proposal.ean}`),
      (proposal) => !proposal.link,
    )
    // Dopięcie i usunięcie to osobne pytania, także gdy przyszły w jednej odpowiedzi.
    const [removals, links] = [codes.filter(({ removal }) => removal), codes.filter(({ removal }) => !removal)]
    for (const proposals of [removals, links]) {
      if (proposals.length > 0 && open('CODES')) result.push({ messageId, kind: 'CODES', proposals })
    }
    const articles = fresh(
      message.articleProposals,
      (proposal) => `article:${proposal.ean ?? `${proposal.name} ${proposal.brand ?? ''}`}`,
      (proposal) => !proposal.order,
    )
    if (articles.length > 0 && open('ARTICLES')) result.push({ messageId, kind: 'ARTICLES', proposals: articles })
    const plu = fresh(
      message.pluProposals,
      (proposal) => `plu:${proposal.itm8}`,
      (proposal) => !proposal.request,
    )
    if (plu.length > 0 && open('PLU')) result.push({ messageId, kind: 'PLU', proposals: plu })

    const requests = message.pluProposals.flatMap(({ request }) => (request ? [request] : []))
    const done = requests.filter(
      (request) =>
        request.status === 'DONE' &&
        !request.textsOnly &&
        !request.removePlu &&
        Date.now() - new Date(request.createdAt).getTime() < LABELS_WINDOW_MS,
    )
    if (done.length > 0 && open('LABELS') && !requests.some(({ status }) => IN_PROGRESS.has(status))) {
      result.push({ messageId, kind: 'LABELS', requests: done })
    }
  }
  return result
}
