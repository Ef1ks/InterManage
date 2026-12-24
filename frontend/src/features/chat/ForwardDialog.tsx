import { useMemo, useState } from 'react'
import { CheckIcon, XIcon } from 'lucide-react'
import { toast } from 'sonner'

import { LoadingPanel } from '@/components/LoadingPanel'
import { SearchInput } from '@/components/SearchInput'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { UserAvatar } from '@/components/UserAvatar'
import { useCurrentStore } from '@/features/stores/current-store'
import type { ChatConversation, ChatPerson } from '@/lib/types'
import { cn } from '@/lib/utils'

import { useCandidates, useChatActions, useConversations } from './api'
import { ConversationIcon } from './ConversationIcon'
import { showError } from './errors'
import { conversationTitle, counted } from './format'

/** Tyle samo co na serwerze (i w WhatsAppie). */
const MAX_TARGETS = 5

type Target = { key: string; title: string; conversation?: ChatConversation; person?: ChatPerson }

/** „Przekaż”: rozmowy od najświeższej, pod nimi osoby, z którymi rozmowy jeszcze nie ma; najwyżej pięć naraz. */
export function ForwardDialog({
  messageIds,
  meId,
  onClose,
  onDone,
}: {
  messageIds: string[] | null
  meId: string
  onClose: () => void
  /** Po wysłaniu; jedna rozmowa = można do niej przejść. */
  onDone: (conversationId: string | null) => void
}) {
  return (
    <Dialog open={messageIds !== null} onOpenChange={(open) => !open && onClose()}>
      <DialogContent className="sm:max-w-md">
        {messageIds && <ForwardForm messageIds={messageIds} meId={meId} onDone={onDone} />}
      </DialogContent>
    </Dialog>
  )
}

function ForwardForm({
  messageIds,
  meId,
  onDone,
}: {
  messageIds: string[]
  meId: string
  onDone: (conversationId: string | null) => void
}) {
  const storeId = useCurrentStore()?.id
  const { data: conversations, isPending } = useConversations(storeId)
  const { data: people = [] } = useCandidates(storeId, true)
  const { forward, direct } = useChatActions()
  const [query, setQuery] = useState('')
  const [chosen, setChosen] = useState<Target[]>([])
  const [sending, setSending] = useState(false)

  const targets = useMemo<Target[]>(() => {
    const list = (conversations ?? [])
      .filter((conversation) => conversation.canPost)
      .sort((a, b) => (b.lastMessageAt ?? '').localeCompare(a.lastMessageAt ?? ''))
    const known = new Set(list.map((conversation) => conversation.peer?.id))
    return [
      ...list.map((conversation) => ({
        key: conversation.id,
        title: conversationTitle(conversation),
        conversation,
      })),
      ...people
        .filter((person) => person.id !== meId && !known.has(person.id))
        .sort((a, b) => a.name.localeCompare(b.name, 'pl'))
        .map((person) => ({ key: `user:${person.id}`, title: person.name, person })),
    ]
  }, [conversations, people, meId])
  const needle = query.trim().toLowerCase()
  const visible = targets.filter((target) => target.title.toLowerCase().includes(needle))

  const toggle = (target: Target) => {
    if (chosen.some((item) => item.key === target.key)) {
      setChosen(chosen.filter((item) => item.key !== target.key))
      return
    }
    if (chosen.length >= MAX_TARGETS) {
      toast.error(`Jednym razem przekażesz najwyżej do ${MAX_TARGETS} rozmów`)
      return
    }
    setChosen([...chosen, target])
  }

  const send = async () => {
    setSending(true)
    try {
      const ids: string[] = []
      for (const target of chosen) {
        ids.push(target.conversation?.id ?? (await direct.mutateAsync({ userId: target.person!.id, storeId })).id)
      }
      await forward.mutateAsync({ messageIds, conversationIds: ids })
      toast.success(
        messageIds.length === 1
          ? 'Wiadomość przekazana'
          : `Przekazano ${counted(messageIds.length, 'wiadomość', 'wiadomości', 'wiadomości')}`,
      )
      onDone(ids.length === 1 ? ids[0] : null)
    } catch (error) {
      showError('Nie udało się przekazać wiadomości')(error)
    } finally {
      setSending(false)
    }
  }

  return (
    <>
      <DialogHeader>
        <DialogTitle>Przekaż do…</DialogTitle>
        <DialogDescription>
          {counted(messageIds.length, 'wiadomość', 'wiadomości', 'wiadomości')}. Wybierz najwyżej {MAX_TARGETS} rozmów.
        </DialogDescription>
      </DialogHeader>
      <SearchInput value={query} onChange={setQuery} placeholder="Szukaj rozmowy albo osoby" autoFocus />
      {chosen.length > 0 && (
        <ul className="flex flex-wrap gap-1.5">
          {chosen.map((target) => (
            <li key={target.key}>
              <button
                type="button"
                onClick={() => toggle(target)}
                aria-label={`Usuń z wybranych: ${target.title}`}
                className="flex max-w-48 items-center gap-1 rounded-full bg-chat-out py-1 pr-2 pl-3 text-xs font-medium"
              >
                <span className="truncate">{target.title}</span>
                <XIcon className="size-3.5 shrink-0" />
              </button>
            </li>
          ))}
        </ul>
      )}
      <ul className="h-80 overflow-y-auto rounded-lg border">
        {isPending && (
          <li>
            <LoadingPanel className="m-1 h-32 rounded-md" label="Wczytuję rozmowy…" />
          </li>
        )}
        {!isPending && visible.length === 0 && (
          <li className="px-3 py-6 text-center text-sm text-muted-foreground">Nikogo nie znaleziono</li>
        )}
        {visible.map((target) => {
          const selected = chosen.some((item) => item.key === target.key)
          return (
            <li key={target.key}>
              <button
                type="button"
                role="checkbox"
                aria-checked={selected}
                onClick={() => toggle(target)}
                className="flex w-full items-center gap-3 px-3 py-2 text-left text-sm hover:bg-muted"
              >
                <span
                  aria-hidden
                  className={cn(
                    'flex size-5 shrink-0 items-center justify-center rounded border-2',
                    selected
                      ? 'border-chat-accent bg-chat-accent text-chat-accent-foreground'
                      : 'border-muted-foreground/60',
                  )}
                >
                  {selected && <CheckIcon className="size-3.5" strokeWidth={3} />}
                </span>
                {target.conversation ? (
                  <ConversationIcon
                    conversation={target.conversation}
                    title={target.title}
                    className="size-9"
                    iconClassName="size-4"
                  />
                ) : (
                  <UserAvatar name={target.title} url={target.person?.avatarUrl} className="size-9 text-xs" />
                )}
                <span className="min-w-0 flex-1 truncate font-medium">{target.title}</span>
              </button>
            </li>
          )
        })}
      </ul>
      <Button size="xl" disabled={chosen.length === 0} loading={sending} onClick={() => void send()}>
        Przekaż
      </Button>
    </>
  )
}
