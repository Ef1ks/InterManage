import { useCallback } from 'react'
import { toast } from 'sonner'

import type { useUserLayout } from '@/lib/user-layout'

import { serializeLayout, type DataEntryLayout } from './layout'

/**
 * Zapis układu konta z toastem „Przywróć” (poprzedni układ wraca jednym kliknięciem). Bez komunikatu zapis idzie po
 * cichu, np. po każdym poszerzeniu kolumny.
 */
export function useUserLayoutSaver(userLayout: ReturnType<typeof useUserLayout>) {
  const { data: previous, save } = userLayout
  return useCallback(
    (layout: DataEntryLayout, message: string | null) => {
      const onError = () => toast.error('Nie udało się zapisać układu. Spróbuj ponownie.')
      save(serializeLayout(layout), { onError })
      if (message) toast.success(message, { action: { label: 'Przywróć', onClick: () => save(previous, { onError }) } })
    },
    [previous, save],
  )
}
