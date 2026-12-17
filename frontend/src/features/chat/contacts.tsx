import { useMemo, useState } from 'react'
import { useNavigate } from 'react-router'
import { ContactRoundIcon, MessageCircleIcon } from 'lucide-react'
import { toast } from 'sonner'
import { LoadingPanel } from '@/components/LoadingPanel'
import { SearchInput } from '@/components/SearchInput'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { UserAvatar } from '@/components/UserAvatar'
import { useCurrentStore } from '@/features/stores/current-store'
import { ApiError } from '@/lib/api'
import type { ChatPerson } from '@/lib/types'
import { cn } from '@/lib/utils'
import { useCandidates, useChatActions } from './api'
import { CHAT_PATH, CONVERSATION_PARAM } from './notifications'
import { openProfile } from './profile'

/**
 * Przycisk „Wyślij kontakt” przy polu wiadomości: okno z osobami ze wszystkich moich sklepów, klik wysyła kartę osoby.
 * Odbiorca może z karty napisać do tej osoby, także gdy nie ma z nią wspólnego sklepu.
 */
export function ContactPickerButton({ conversationId }: { conversationId: string }) {
  const [open, setOpen] = useState(false)
  return (
    <>
      <Button
        variant="ghost"
        size="icon-lg"
        aria-label="Wyślij kontakt"
        title="Wyślij kontakt do osoby, żeby inni mogli do niej napisać"
        onClick={() => setOpen(true)}
      >
        <ContactRoundIcon />
      </Button>
      <Dialog open={open} onOpenChange={setOpen}>
        <DialogContent className="sm:max-w-md">
          {open && <ContactPicker conversationId={conversationId} onDone={() => setOpen(false)} />}
        </DialogContent>
      </Dialog>
    </>
  )
}

function ContactPicker({ conversationId, onDone }: { conversationId: string; onDone: () => void }) {
  const storeId = useCurrentStore()?.id
  const [query, setQuery] = useState('')
  const { data: people = [], isPending } = useCandidates(storeId, true)
  const { sendContact } = useChatActions()
  const visible = useMemo(() => {
    const needle = query.trim().toLowerCase()
    return [...people]
      .sort((a, b) => a.name.localeCompare(b.name, 'pl'))
      .filter((person) => person.name.toLowerCase().includes(needle))
  }, [people, query])

  const send = (person: ChatPerson) =>
    sendContact.mutate(
      { conversationId, contactId: person.id },
      {
        onSuccess: onDone,
        onError: (error) => toast.error(error instanceof ApiError ? error.message : 'Nie udało się wysłać kontaktu'),
      },
    )

  return (
    <>
      <DialogHeader>
        <DialogTitle>Wyślij kontakt</DialogTitle>
        <DialogDescription>
          W rozmowie pojawi się karta osoby. Każdy, kto ją dostanie, może napisać do tej osoby, także z innego sklepu.
        </DialogDescription>
      </DialogHeader>
      <SearchInput value={query} onChange={setQuery} placeholder="Szukaj osoby" />
      <ul className="max-h-80 overflow-y-auto rounded-lg border">
        {isPending && (
          <li>
            <LoadingPanel className="m-1 h-32 rounded-md" label="Wczytuję osoby…" />
          </li>
        )}
        {!isPending && visible.length === 0 && (
          <li className="px-3 py-6 text-center text-sm text-muted-foreground">Nikogo nie znaleziono</li>
        )}
        {visible.map((person) => (
          <li key={person.id}>
            <button
              type="button"
              disabled={sendContact.isPending}
              onClick={() => send(person)}
              className="flex w-full items-center gap-3 px-3 py-2 text-left text-sm hover:bg-muted disabled:opacity-60"
            >
              <UserAvatar name={person.name} url={person.avatarUrl} className="size-8 text-xs" />
              <span className="min-w-0 flex-1 truncate font-medium">{person.name}</span>
            </button>
          </li>
        ))}
      </ul>
    </>
  )
}

/** Karta wysłanego kontaktu w dymku: zdjęcie i imię (klik = profil z telefonem) oraz „Napisz”. */
export function ContactCard({ person, mine, meId }: { person: ChatPerson; mine: boolean; meId: string }) {
  const storeId = useCurrentStore()?.id
  const { direct } = useChatActions()
  const navigate = useNavigate()
  const write = () =>
    direct.mutate(
      { userId: person.id, storeId },
      {
        onSuccess: (conversation) =>
          navigate(`${CHAT_PATH}?${CONVERSATION_PARAM}=${encodeURIComponent(conversation.id)}`),
        onError: (error) => toast.error(error instanceof ApiError ? error.message : 'Nie udało się otworzyć rozmowy'),
      },
    )
  return (
    <span
      className={cn(
        '-mx-1.5 mt-0.5 flex w-64 max-w-full flex-col gap-2 rounded-xl p-2 not-italic no-underline',
        mine ? 'bg-primary-foreground/15' : 'bg-background/70',
      )}
    >
      <button
        type="button"
        onClick={() => openProfile(person.id)}
        className="flex min-w-0 items-center gap-2.5 rounded-lg text-left focus-visible:outline-2 focus-visible:outline-ring"
      >
        <UserAvatar name={person.name} url={person.avatarUrl} className="size-10 text-sm" />
        <span className="flex min-w-0 flex-col">
          <span className="truncate font-semibold">{person.name}</span>
          <span className={cn('text-xs', mine ? 'text-primary-foreground/75' : 'text-muted-foreground')}>
            Kontakt · pokaż profil
          </span>
        </span>
      </button>
      {person.id !== meId && (
        <Button
          size="sm"
          variant={mine ? 'secondary' : 'outline'}
          loading={direct.isPending}
          onClick={write}
          className="w-full"
        >
          <MessageCircleIcon />
          Napisz
        </Button>
      )}
    </span>
  )
}
