import { useState } from 'react'
import { CheckIcon, XIcon } from 'lucide-react'

import { Form, FormActions, SwitchField, TextField } from '@/components/form'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { UserAvatar } from '@/components/UserAvatar'
import { ApiError } from '@/lib/api'
import type { ChatMessage, ChatPoll } from '@/lib/types'
import { cn } from '@/lib/utils'

import { useChatActions } from './api'
import { showError } from './errors'
import { counted } from './format'
import { newClientId } from './outbox'
import { useThreadActions } from './thread-context'

const MIN_OPTIONS = 2
const MAX_OPTIONS = 12

/** Ankieta w dymku: klik w odpowiedź głosuje od razu, drugi klik zdejmuje głos. */
export function PollCard({ message, poll }: { message: ChatMessage; poll: ChatPoll }) {
  const { openVotes } = useThreadActions()
  const { vote } = useChatActions()
  // Zaznaczenie widać od razu po kliknięciu, liczby po odpowiedzi serwera.
  const pending = vote.isPending ? vote.variables.optionIds : null
  const chosen = pending ?? poll.options.filter((option) => option.mine).map((option) => option.id)
  const most = Math.max(1, ...poll.options.map((option) => option.votes.length))

  const toggle = (id: string) => {
    const next = chosen.includes(id) ? chosen.filter((item) => item !== id) : poll.multiple ? [...chosen, id] : [id]
    vote.mutate({ messageId: message.id, optionIds: next }, { onError: showError('Nie udało się zagłosować') })
  }

  return (
    <span className="block w-[min(20rem,64vw)] max-w-full">
      <span className="block pr-5 font-semibold">{message.body}</span>
      <span className="block text-xs text-chat-meta">
        {poll.multiple ? 'Możesz wybrać kilka odpowiedzi' : 'Wybierz jedną odpowiedź'}
      </span>
      <span className="mt-2 flex flex-col gap-2.5">
        {poll.options.map((option) => {
          const mine = chosen.includes(option.id)
          return (
            <button
              key={option.id}
              type="button"
              role={poll.multiple ? 'checkbox' : 'radio'}
              aria-checked={mine}
              onClick={() => toggle(option.id)}
              className="group/option flex items-start gap-2 rounded-md text-left outline-none focus-visible:ring-2 focus-visible:ring-ring"
            >
              <span
                aria-hidden
                className={cn(
                  'mt-0.5 flex size-5 shrink-0 items-center justify-center border-2 transition-colors duration-100',
                  poll.multiple ? 'rounded' : 'rounded-full',
                  mine
                    ? 'border-chat-accent bg-chat-accent text-chat-accent-foreground'
                    : 'border-chat-meta/70 group-hover/option:border-chat-accent',
                )}
              >
                {mine && <CheckIcon className="size-3.5" strokeWidth={3} />}
              </span>
              <span className="min-w-0 flex-1">
                <span className="flex items-center gap-2">
                  <span className="min-w-0 flex-1">{option.label}</span>
                  <span className="flex shrink-0 -space-x-1.5">
                    {option.votes.slice(0, 3).map((person) => (
                      <UserAvatar
                        key={person.id}
                        name={person.name}
                        url={person.avatarUrl}
                        className="size-4.5 text-[0.5rem] ring-1 ring-card"
                      />
                    ))}
                  </span>
                  <span className="min-w-4 shrink-0 text-right text-xs tabular-nums">{option.votes.length}</span>
                </span>
                <span className="mt-1 block h-1.5 overflow-hidden rounded-full bg-black/10 dark:bg-white/14">
                  <span
                    className="block h-full origin-left rounded-full bg-chat-accent transition-transform duration-200 ease-snappy motion-reduce:transition-none"
                    style={{ transform: `scaleX(${option.votes.length / most})` }}
                  />
                </span>
              </span>
            </button>
          )
        })}
      </span>
      <button
        type="button"
        disabled={poll.voters === 0}
        onClick={() => openVotes(message.id)}
        className="mt-2.5 block w-full border-t border-black/10 pt-2 text-center text-sm font-medium text-chat-accent enabled:hover:underline disabled:text-chat-meta dark:border-white/14"
      >
        {poll.voters === 0
          ? 'Nikt jeszcze nie głosował'
          : `Pokaż głosy (${counted(poll.voters, 'osoba', 'osoby', 'osób')})`}
      </button>
    </span>
  )
}

/** Kto na co zagłosował. */
export function PollVotesDialog({ message, onClose }: { message: ChatMessage | null; onClose: () => void }) {
  return (
    <Dialog open={!!message?.poll} onOpenChange={(open) => !open && onClose()}>
      <DialogContent className="sm:max-w-sm">
        {message?.poll && (
          <>
            <DialogHeader>
              <DialogTitle className="pr-6 leading-snug">{message.body}</DialogTitle>
              <DialogDescription>Głosowało: {counted(message.poll.voters, 'osoba', 'osoby', 'osób')}</DialogDescription>
            </DialogHeader>
            {message.poll.options.map((option) => (
              <section key={option.id}>
                <h3 className="flex items-baseline justify-between gap-3 border-b pb-1 text-sm font-medium">
                  <span className="min-w-0">{option.label}</span>
                  <span className="shrink-0 text-muted-foreground tabular-nums">{option.votes.length}</span>
                </h3>
                <ul className="mt-1">
                  {option.votes.map((person) => (
                    <li key={person.id} className="flex items-center gap-2.5 py-1 text-sm">
                      <UserAvatar name={person.name} url={person.avatarUrl} className="size-7 text-[0.65rem]" />
                      <span className="min-w-0 truncate">{person.name}</span>
                    </li>
                  ))}
                  {option.votes.length === 0 && <li className="py-1 text-sm text-muted-foreground">Brak głosów</li>}
                </ul>
              </section>
            ))}
          </>
        )}
      </DialogContent>
    </Dialog>
  )
}

/** Nowa ankieta: pytanie i odpowiedzi; pole na kolejną odpowiedź dochodzi samo, gdy wszystkie są wypełnione. */
export function PollDialog({
  conversationId,
  open,
  onOpenChange,
}: {
  conversationId: string
  open: boolean
  onOpenChange: (open: boolean) => void
}) {
  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent className="sm:max-w-md">
        {open && <PollForm conversationId={conversationId} onDone={() => onOpenChange(false)} />}
      </DialogContent>
    </Dialog>
  )
}

function PollForm({ conversationId, onDone }: { conversationId: string; onDone: () => void }) {
  const { createPoll } = useChatActions()
  const [question, setQuestion] = useState('')
  const [options, setOptions] = useState(() => ['', ''])
  const [multiple, setMultiple] = useState(true)
  const [error, setError] = useState<string | null>(null)
  // Ten sam identyfikator przy ponowieniu: serwer nie doda ankiety drugi raz.
  const [clientId] = useState(newClientId)

  const setOption = (index: number, value: string) => {
    const next = options.map((option, position) => (position === index ? value : option))
    if (next.length < MAX_OPTIONS && next.every((option) => option.trim())) next.push('')
    setOptions(next)
  }

  const submit = (event: React.FormEvent) => {
    event.preventDefault()
    const filled = options.map((option) => option.trim()).filter(Boolean)
    if (!question.trim()) {
      setError('Wpisz pytanie')
      return
    }
    if (filled.length < MIN_OPTIONS) {
      setError('Wpisz co najmniej dwie odpowiedzi')
      return
    }
    setError(null)
    createPoll.mutate(
      { conversationId, question: question.trim(), options: filled, multiple, clientId },
      {
        onSuccess: onDone,
        onError: (caught) => setError(caught instanceof ApiError ? caught.message : 'Nie udało się wysłać ankiety'),
      },
    )
  }

  return (
    <Form onSubmit={submit} error={error}>
      <DialogHeader>
        <DialogTitle className="text-lg">Nowa ankieta</DialogTitle>
        <DialogDescription>Wszyscy w rozmowie widzą, kto na co zagłosował.</DialogDescription>
      </DialogHeader>
      <TextField
        label="Pytanie"
        value={question}
        maxLength={300}
        autoFocus
        onChange={(event) => setQuestion(event.target.value)}
      />
      <div className="grid gap-2">
        {options.map((option, index) => (
          <div key={index} className="flex items-center gap-1">
            <TextField
              className="flex-1"
              label={`Odpowiedź ${index + 1}`}
              value={option}
              maxLength={100}
              onChange={(event) => setOption(index, event.target.value)}
            />
            {options.length > MIN_OPTIONS && (
              <Button
                type="button"
                variant="ghost"
                size="icon"
                aria-label={`Usuń odpowiedź ${index + 1}`}
                onClick={() => setOptions(options.filter((_, position) => position !== index))}
              >
                <XIcon />
              </Button>
            )}
          </div>
        ))}
      </div>
      <SwitchField label="Można wybrać kilka odpowiedzi" checked={multiple} onCheckedChange={setMultiple} />
      <FormActions>
        <Button type="button" variant="outline" size="xl" onClick={onDone}>
          Anuluj
        </Button>
        <Button type="submit" size="xl" loading={createPoll.isPending}>
          Wyślij ankietę
        </Button>
      </FormActions>
    </Form>
  )
}
