import { useState } from 'react'
import { ChevronLeftIcon, ChevronRightIcon } from 'lucide-react'
import { toast } from 'sonner'

import { Button } from '@/components/ui/button'
import { ApiError } from '@/lib/api'
import { cn } from '@/lib/utils'

import { type AssistantMessage, type QuestionKind, useAnswerQuestion } from './api'
import { DeletionQuestion } from './article-deletions'
import { CodeQuestion, CodeRemovalQuestion } from './code-links'
import { NewArticleQuestion } from './new-articles'
import { type PendingQuestion } from './pending-questions'
import { LabelsQuestion, PluQuestion } from './plu-codes'
import { PromoQuestion } from './promotions'
import { QuestionPanel } from './question-panel'
import { SaleFixQuestion } from './sale-fixes'
import { TransferQuestion } from './stock-transfers'
import { ProtocolQuestion } from './store-protocols'
import { TransferNoteQuestion } from './transfer-notes'

/**
 * Pytania asystenta do kliknięcia, zawsze nad polem tekstu, niezależnie od przewinięcia rozmowy. Naraz jedno, od
 * najnowszego; przy kilku strzałki.
 */
export function QuestionDock({
  storeId,
  conversationId,
  questions,
  onAnswer,
  onOpenNote,
  onAddToNote,
}: {
  storeId: string
  conversationId: string
  questions: PendingQuestion[]
  /** Kliknięta odpowiedź na pytanie z wyborem: idzie jako wiadomość osoby. */
  onAnswer: (text: string) => void
  /** Otwiera MM obok rozmowy. */
  onOpenNote: (id: string) => void
  /** Osoba chce dopisać do MM: pole tekstu czeka na kody z ilościami. */
  onAddToNote: () => void
}) {
  const [position, setPosition] = useState(0)
  const answer = useAnswerQuestion(storeId, conversationId)
  if (questions.length === 0) return null
  const index = Math.min(position, questions.length - 1)
  const question = questions[index]
  const { messageId, kind } = question

  const settle = (answered: boolean, undo: boolean) =>
    answer.mutate(
      { messageId, kind, answered },
      {
        onSuccess: () => {
          if (undo) {
            toast('Pytanie odłożone', {
              action: { label: 'Przywróć', onClick: () => answer.mutate({ messageId, kind, answered: false }) },
            })
          }
        },
        onError: (error) => toast.error(error instanceof ApiError ? error.message : 'Nie udało się zapisać odpowiedzi'),
      },
    )
  const decline = () => settle(true, true)

  return (
    <div className="bg-muted px-3 pt-3 pb-1.5 sm:px-4">
      <div className={cn('relative mx-auto max-w-3xl', questions.length > 1 && '[&_h3]:pr-36')}>
        {questions.length > 1 && (
          <div className="absolute top-0 right-0 flex items-center gap-1 text-xs text-muted-foreground tabular-nums">
            <Button
              variant="ghost"
              size="icon-xs"
              aria-label="Nowsze pytanie"
              title="Nowsze pytanie"
              disabled={index === 0}
              onClick={() => setPosition(index - 1)}
            >
              <ChevronLeftIcon />
            </Button>
            Pytanie {index + 1} z {questions.length}
            <Button
              variant="ghost"
              size="icon-xs"
              aria-label="Starsze pytanie"
              title="Starsze pytanie"
              disabled={index === questions.length - 1}
              onClick={() => setPosition(index + 1)}
            >
              <ChevronRightIcon />
            </Button>
          </div>
        )}
        <Question
          key={`${messageId}-${kind}-${question.kind === 'TRANSFER_NOTE' ? question.note.id : question.kind === 'CODES' && question.proposals[0].removal ? 'removal' : ''}`}
          storeId={storeId}
          question={question}
          onDecline={decline}
          onSettled={() => settle(true, false)}
          onAnswer={onAnswer}
          onOpenNote={onOpenNote}
          onAddToNote={onAddToNote}
        />
      </div>
    </div>
  )
}

function Question({
  storeId,
  question,
  onDecline,
  onSettled,
  onAnswer,
  onOpenNote,
  onAddToNote,
}: {
  storeId: string
  question: PendingQuestion
  onDecline: () => void
  onSettled: () => void
  onAnswer: (text: string) => void
  onOpenNote: (id: string) => void
  onAddToNote: () => void
}) {
  switch (question.kind) {
    case 'CODES':
      return question.proposals[0].removal ? (
        <CodeRemovalQuestion storeId={storeId} proposals={question.proposals} onDecline={onDecline} />
      ) : (
        <CodeQuestion storeId={storeId} proposals={question.proposals} onDecline={onDecline} />
      )
    case 'ARTICLES':
      return <NewArticleQuestion storeId={storeId} proposals={question.proposals} onDecline={onDecline} />
    case 'PLU':
      return <PluQuestion storeId={storeId} proposals={question.proposals} onDecline={onDecline} />
    case 'PROMOTIONS':
      return <PromoQuestion storeId={storeId} proposals={question.proposals} onDecline={onDecline} />
    case 'SALE_FIX':
      return <SaleFixQuestion storeId={storeId} proposals={question.proposals} onDecline={onDecline} />
    case 'TRANSFER':
      return <TransferQuestion storeId={storeId} proposals={question.proposals} onDecline={onDecline} />
    case 'PROTOCOL':
      return <ProtocolQuestion storeId={storeId} proposals={question.proposals} onDecline={onDecline} />
    case 'ARTICLE_DELETE':
      return <DeletionQuestion storeId={storeId} proposals={question.proposals} onDecline={onDecline} />
    case 'TRANSFER_NOTE':
      return (
        <TransferNoteQuestion
          storeId={storeId}
          note={question.note}
          onDecline={onDecline}
          onOpen={() => onOpenNote(question.note.id)}
          onAddMore={onAddToNote}
        />
      )
    case 'LABELS':
      return (
        <LabelsQuestion storeId={storeId} requests={question.requests} onDecline={onDecline} onCreated={onSettled} />
      )
    case 'CHOICE':
      return (
        <QuestionPanel
          title={question.choice.question}
          onDecline={onDecline}
          declineLabel="Pomiń"
          actions={question.choice.options.map((option) => (
            <Button
              key={option}
              variant="outline"
              className="h-auto min-h-9 whitespace-normal"
              onClick={() => onAnswer(option)}
            >
              {option}
            </Button>
          ))}
        />
      )
  }
}

const DECLINED: { kind: QuestionKind; label: string; pending: (message: AssistantMessage) => boolean }[] = [
  {
    kind: 'PROMOTIONS',
    label: 'promocje i zmiany cen',
    pending: (message) => message.promoProposals.some((proposal) => !proposal.request),
  },
  {
    kind: 'SALE_FIX',
    label: 'naprawa karty artykułu',
    pending: (message) => message.saleFixProposals.some((proposal) => !proposal.request),
  },
  {
    kind: 'TRANSFER',
    label: 'przeniesienie stanu',
    pending: (message) => message.transferProposals.some((proposal) => !proposal.request),
  },
  {
    kind: 'ARTICLE_DELETE',
    label: 'usunięcie artykułu',
    pending: (message) => message.deleteProposals.some((proposal) => !proposal.request),
  },
  {
    kind: 'PROTOCOL',
    label: 'protokół',
    pending: (message) => message.protocolProposals.some((proposal) => !proposal.request),
  },
  {
    kind: 'TRANSFER_NOTE',
    label: 'MM do innego sklepu',
    pending: (message) => message.transferNotes?.notes.some(({ status }) => status === 'DRAFT') ?? false,
  },
  {
    kind: 'CODES',
    label: 'zmiany kodów EAN',
    pending: (message) => message.codeProposals.some((proposal) => !proposal.link),
  },
  {
    kind: 'ARTICLES',
    label: 'nowe kartoteki',
    pending: (message) => message.articleProposals.some((proposal) => !proposal.order),
  },
  {
    kind: 'PLU',
    label: 'kody PLU',
    pending: (message) => message.pluProposals.some((proposal) => !proposal.request),
  },
]

/** Ślad odłożonego pytania w rozmowie, z powrotem nad pole tekstu. */
export function DeclinedQuestions({
  storeId,
  conversationId,
  message,
}: {
  storeId: string
  conversationId: string
  message: AssistantMessage
}) {
  const answer = useAnswerQuestion(storeId, conversationId)
  return DECLINED.filter(({ kind, pending }) => message.answered.includes(kind) && pending(message)).map(
    ({ kind, label }) => (
      <p key={kind} className="flex flex-wrap items-center gap-x-2 text-sm text-muted-foreground">
        Odłożone: {label}
        <Button
          variant="outline"
          size="sm"
          loading={answer.isPending}
          onClick={() => answer.mutate({ messageId: message.id, kind, answered: false })}
        >
          Zapytaj ponownie
        </Button>
      </p>
    ),
  )
}
