import { BellIcon, BellOffIcon } from 'lucide-react'
import { toast } from 'sonner'

import {
  DropdownMenuItem,
  DropdownMenuSub,
  DropdownMenuSubContent,
  DropdownMenuSubTrigger,
} from '@/components/ui/dropdown-menu'
import type { ChatConversation } from '@/lib/types'

import { useChatSettingsActions } from './api'
import { showError } from './errors'

/** Na jak długo wyciszyć (jak w WhatsAppie); `null` = na zawsze. */
const MUTE_TIMES: { hours: number | null; label: string; toast: string }[] = [
  { hours: 8, label: 'Na 8 godzin', toast: 'na 8 godzin' },
  { hours: 168, label: 'Na tydzień', toast: 'na tydzień' },
  { hours: null, label: 'Na zawsze', toast: 'na zawsze' },
]

/** Wyciszenie rozmowy; w rozmowie dwóch osób wycisza osobę, więc także w grupach. */
export function useMuteChat() {
  const { muteUser, muteConversation } = useChatSettingsActions()
  const peerOf = (conversation: ChatConversation) =>
    conversation.kind === 'DIRECT' ? (conversation.peer?.id ?? null) : null

  const change = (conversation: ChatConversation, muted: boolean, hours: number | null, onSuccess: () => void) => {
    const peer = peerOf(conversation)
    const options = { onSuccess, onError: showError('Nie udało się zmienić wyciszenia') }
    if (peer) muteUser.mutate({ userId: peer, muted, hours }, options)
    else muteConversation.mutate({ conversationId: conversation.id, muted, hours }, options)
  }

  return {
    pending: muteUser.isPending || muteConversation.isPending,
    mute: (conversation: ChatConversation, time: (typeof MUTE_TIMES)[number]) =>
      change(conversation, true, time.hours, () =>
        toast.success(`${peerOf(conversation) ? 'Osoba wyciszona' : 'Rozmowa wyciszona'} ${time.toast}`, {
          description: peerOf(conversation)
            ? 'Jej wiadomości nie dają powiadomień ani dźwięku, także w grupach.'
            : 'Bez powiadomień i poza licznikiem. Oznaczenie albo odpowiedź na Twoją wiadomość dalej powiadamia.',
        }),
      ),
    unmute: (conversation: ChatConversation) =>
      change(conversation, false, null, () => toast.success('Powiadomienia włączone')),
  }
}

/** Pozycje menu: „Wycisz” z wyborem czasu albo „Włącz powiadomienia”. */
export function MuteMenuItems({ conversation, muted }: { conversation: ChatConversation; muted: boolean }) {
  const { mute, unmute } = useMuteChat()
  if (conversation.self) return null
  if (muted) {
    return (
      <DropdownMenuItem onClick={() => unmute(conversation)}>
        <BellIcon />
        Włącz powiadomienia
      </DropdownMenuItem>
    )
  }
  return (
    <DropdownMenuSub>
      <DropdownMenuSubTrigger>
        <BellOffIcon />
        {conversation.kind === 'DIRECT' ? 'Wycisz osobę' : 'Wycisz powiadomienia'}
      </DropdownMenuSubTrigger>
      <DropdownMenuSubContent>
        {MUTE_TIMES.map((time) => (
          <DropdownMenuItem key={time.label} onClick={() => mute(conversation, time)}>
            {time.label}
          </DropdownMenuItem>
        ))}
      </DropdownMenuSubContent>
    </DropdownMenuSub>
  )
}
