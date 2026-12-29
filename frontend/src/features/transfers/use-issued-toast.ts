import { useNavigate } from 'react-router'
import { toast } from 'sonner'

import type { TransferNote } from '@/features/assistant/transfer-notes-api'
import { useCan } from '@/features/auth/api'

import { transferPaths } from './paths'

/** Powiadomienie po utworzeniu MM z wejściem do jej plików. */
export function useIssuedToast() {
  const navigate = useNavigate()
  const canSee = useCan('TRANSFERS')
  return (note: TransferNote) =>
    toast.success(`Utworzono MM dla ${note.targetName ?? 'sklepu'}`, {
      description:
        note.orderMessage ??
        (note.enteredAt
          ? `W Mercalys to ${note.documentNumber}. Drugi sklep dostał ją do przeliczenia.`
          : 'Drugi sklep dostał ją do przeliczenia.'),
      action: canSee
        ? {
            label: 'Pokaż pliki',
            onClick: () => navigate(transferPaths.movement({ noteId: note.id, documentId: null, receiptId: null })),
          }
        : undefined,
      duration: 15_000,
    })
}
