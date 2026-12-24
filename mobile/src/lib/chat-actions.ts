import * as Clipboard from 'expo-clipboard'
import { Alert } from 'react-native'

import { showError, showSnack } from '@/components/Snackbar'
import { useChatActions } from './chat'
import { conversationTitle, counted } from './chat-format'
import type { ChatConversation, ChatMessage } from './types'

/*
 * Czynności czatu z potwierdzeniem na dole ekranu (te same teksty co w przeglądarce). Każde usunięcie i opuszczenie
 * grupy da się od razu cofnąć.
 */

const copyDate = new Intl.DateTimeFormat('pl-PL', {
  day: '2-digit',
  month: '2-digit',
  year: 'numeric',
  hour: '2-digit',
  minute: '2-digit',
})

const messagesLabel = (count: number) => counted(count, 'wiadomość', 'wiadomości', 'wiadomości')

/** Czynności na jednej albo kilku wiadomościach. */
export function useMessageActions() {
  const { retract, restore, hide, unhide, star, pin, unpin } = useChatActions()
  const restoreError = showError('Nie udało się przywrócić wiadomości')
  return {
    restoreMessage: (id: string) => restore.mutate(id, { onError: restoreError }),
    hideForMe: (ids: string[]) =>
      hide.mutate(ids, {
        onSuccess: () =>
          showSnack(
            ids.length === 1 ? 'Wiadomość usunięta u Ciebie' : `Usunięto u Ciebie: ${messagesLabel(ids.length)}`,
            {
              detail: ids.length === 1 ? 'Inni dalej ją widzą.' : 'Inni dalej je widzą.',
              action: { label: 'Przywróć', run: () => unhide.mutate(ids, { onError: restoreError }) },
            },
          ),
        onError: showError('Nie udało się usunąć wiadomości'),
      }),
    removeForAll: async (ids: string[]) => {
      const results = await Promise.allSettled(ids.map((id) => retract.mutateAsync(id)))
      const done = ids.filter((_, index) => results[index].status === 'fulfilled')
      const failed = results.find((result) => result.status === 'rejected')
      if (failed) showError('Nie udało się usunąć wiadomości')(failed.reason)
      if (done.length === 0) return
      showSnack(
        done.length === 1 ? 'Wiadomość usunięta u wszystkich' : `Usunięto u wszystkich: ${messagesLabel(done.length)}`,
        {
          action: {
            label: 'Przywróć',
            run: () => done.forEach((id) => restore.mutate(id, { onError: restoreError })),
          },
        },
      )
    },
    setStarred: (ids: string[], starred: boolean) =>
      star.mutate(
        { messageIds: ids, starred },
        {
          onSuccess: () => showSnack(starred ? 'Dodano gwiazdkę' : 'Zdjęto gwiazdkę'),
          onError: showError('Nie udało się zmienić gwiazdki'),
        },
      ),
    pinMessage: (messageId: string, hours: number) =>
      pin.mutate(
        { messageId, hours },
        {
          onSuccess: () => showSnack('Wiadomość przypięta u góry rozmowy'),
          onError: showError('Nie udało się przypiąć wiadomości'),
        },
      ),
    unpinMessage: (messageId: string) =>
      unpin.mutate(messageId, {
        onSuccess: () => showSnack('Wiadomość odpięta'),
        onError: showError('Nie udało się odpiąć wiadomości'),
      }),
    /** Jedna wiadomość jako sam tekst, kilka z datą i osobą (jak kopiowanie w WhatsAppie). */
    copy: (messages: ChatMessage[]) => {
      const withText = messages.filter((message) => message.body)
      const text =
        withText.length === 1
          ? (withText[0].body ?? '')
          : withText
              .map(
                (message) =>
                  `[${copyDate.format(new Date(message.createdAt))}] ${message.authorName ?? 'Ktoś'}: ${message.body}`,
              )
              .join('\n')
      void Clipboard.setStringAsync(text)
        .then(() => showSnack(withText.length === 1 ? 'Skopiowano wiadomość' : 'Skopiowano wiadomości'))
        .catch(() => Alert.alert('Nie udało się skopiować'))
    },
  }
}

export type MessageActions = ReturnType<typeof useMessageActions>

/** Na jak długo wyciszyć (jak w WhatsAppie); `null` = na zawsze. */
export const MUTE_TIMES: { hours: number | null; label: string; done: string }[] = [
  { hours: 8, label: 'Na 8 godzin', done: 'na 8 godzin' },
  { hours: 168, label: 'Na tydzień', done: 'na tydzień' },
  { hours: null, label: 'Na zawsze', done: 'na zawsze' },
]

/** Wyciszenie rozmowy; w rozmowie dwóch osób wycisza osobę, więc także w grupach. */
export function useMuteChat() {
  const { muteUser, muteConversation } = useChatActions()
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
        showSnack(`${peerOf(conversation) ? 'Osoba wyciszona' : 'Rozmowa wyciszona'} ${time.done}`, {
          detail: peerOf(conversation)
            ? 'Jej wiadomości nie dają powiadomień ani dźwięku, także w grupach.'
            : 'Bez powiadomień i poza licznikiem. Oznaczenie albo odpowiedź na Twoją wiadomość dalej powiadamia.',
        }),
      ),
    unmute: (conversation: ChatConversation) =>
      change(conversation, false, null, () => showSnack('Powiadomienia włączone')),
    muteAuthor: (message: ChatMessage) => {
      const userId = message.authorId
      if (!userId) return
      muteUser.mutate(
        { userId, muted: true },
        {
          onSuccess: () =>
            showSnack(`Wyciszono: ${message.authorName ?? 'osoba'}`, {
              detail: 'Wiadomości tej osoby nie dają powiadomień ani dźwięku.',
              action: { label: 'Cofnij', run: () => muteUser.mutate({ userId, muted: false }) },
            }),
          onError: showError('Nie udało się wyciszyć osoby'),
        },
      )
    },
  }
}

/** „Opuść grupę”: od razu, a na pasku powrót (sam da się wrócić przez dobę, potem dodaje osoba zarządzająca). */
export function useLeaveGroup() {
  const { leave, rejoin } = useChatActions()
  return (conversation: ChatConversation, onLeft?: () => void) =>
    leave.mutate(conversation.id, {
      onSuccess: () => {
        showSnack(`Nie ma Cię już w grupie ${conversationTitle(conversation)}`, {
          durationMs: 12_000,
          action: {
            label: 'Wróć do grupy',
            run: () => rejoin.mutate(conversation.id, { onError: showError('Nie udało się wrócić do grupy') }),
          },
        })
        onLeft?.()
      },
      onError: showError('Nie udało się opuścić grupy'),
    })
}
