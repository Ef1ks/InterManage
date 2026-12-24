import { toast } from 'sonner'

import type { ChatConversation } from '@/lib/types'

import { useChatActions } from './api'
import { showError } from './errors'
import { conversationTitle } from './format'

/** „Opuść grupę”: od razu, a w powiadomieniu powrót (sam da się wrócić przez dobę, potem dodaje osoba zarządzająca). */
export function useLeaveGroup() {
  const { leave, rejoin } = useChatActions()
  return (conversation: ChatConversation, onLeft?: () => void) =>
    leave.mutate(conversation.id, {
      onSuccess: () => {
        toast.success(`Nie ma Cię już w grupie ${conversationTitle(conversation)}`, {
          duration: 12_000,
          action: {
            label: 'Wróć do grupy',
            onClick: () => rejoin.mutate(conversation.id, { onError: showError('Nie udało się wrócić do grupy') }),
          },
        })
        onLeft?.()
      },
      onError: showError('Nie udało się opuścić grupy'),
    })
}
