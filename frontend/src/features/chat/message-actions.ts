import { useMemo } from 'react'
import { toast } from 'sonner'

import type { ChatMessage } from '@/lib/types'

import { useChatActions } from './api'
import { showError } from './errors'
import { counted } from './format'

const copyDate = new Intl.DateTimeFormat('pl-PL', {
  day: '2-digit',
  month: '2-digit',
  year: 'numeric',
  hour: '2-digit',
  minute: '2-digit',
})

const messagesLabel = (count: number) => counted(count, 'wiadomość', 'wiadomości', 'wiadomości')

/** Czynności na jednej albo kilku wiadomościach; każde usunięcie ma w powiadomieniu „Przywróć”. */
export function useMessageActions() {
  const { retract, restore, hide, unhide, star, pin, unpin } = useChatActions()
  const actions = {
    restoreMessage: (id: string) => restore.mutate(id, { onError: showError('Nie udało się przywrócić wiadomości') }),
    hideForMe: (ids: string[]) =>
      hide.mutate(ids, {
        onSuccess: () =>
          toast.success(
            ids.length === 1 ? 'Wiadomość usunięta u Ciebie' : `Usunięto u Ciebie: ${messagesLabel(ids.length)}`,
            {
              description: ids.length === 1 ? 'Inni dalej ją widzą.' : 'Inni dalej je widzą.',
              action: {
                label: 'Przywróć',
                onClick: () => unhide.mutate(ids, { onError: showError('Nie udało się przywrócić wiadomości') }),
              },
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
      toast.success(
        done.length === 1 ? 'Wiadomość usunięta u wszystkich' : `Usunięto u wszystkich: ${messagesLabel(done.length)}`,
        {
          action: {
            label: 'Przywróć',
            onClick: () =>
              done.forEach((id) => restore.mutate(id, { onError: showError('Nie udało się przywrócić wiadomości') })),
          },
        },
      )
    },
    setStarred: (ids: string[], starred: boolean) =>
      star.mutate(
        { messageIds: ids, starred },
        {
          onSuccess: () => toast.success(starred ? 'Dodano gwiazdkę' : 'Zdjęto gwiazdkę'),
          onError: showError('Nie udało się zmienić gwiazdki'),
        },
      ),
    pinMessage: (messageId: string, hours: number) =>
      pin.mutate(
        { messageId, hours },
        {
          onSuccess: () => toast.success('Wiadomość przypięta u góry rozmowy'),
          onError: showError('Nie udało się przypiąć wiadomości'),
        },
      ),
    unpinMessage: (messageId: string) =>
      unpin.mutate(messageId, {
        onSuccess: () => toast.success('Wiadomość odpięta'),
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
      void navigator.clipboard
        .writeText(text)
        .then(() => toast.success(withText.length === 1 ? 'Skopiowano wiadomość' : 'Skopiowano wiadomości'))
        .catch(() => toast.error('Nie udało się skopiować'))
    },
  }
  // Mutacje mają stałe funkcje `mutate`, więc zestaw czynności wystarczy złożyć raz.
  // eslint-disable-next-line react-hooks/exhaustive-deps
  return useMemo(() => actions, [])
}

export type MessageActions = ReturnType<typeof useMessageActions>
