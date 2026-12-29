import { useCanSeeTransferNotes, useTransferTargets } from '@/features/assistant/transfer-notes-api'

/**
 * Czy sklep ma ten sam NIP co bieżący: wtedy towar jedzie na MM z przeliczeniem, a z innym na fakturę. `null` = jeszcze
 * nie wiadomo albo brak dostępu do MM.
 */
export function useSameCompany(storeId: string, otherId: string): boolean | null {
  const targets = useTransferTargets(storeId, useCanSeeTransferNotes())
  return targets.data ? targets.data.stores.some(({ id }) => id === otherId) : null
}
