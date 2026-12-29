import { useCurrentUser } from '@/features/auth/api'
import { useCurrentStore } from '@/features/stores/current-store'

/** Aderon bieżącego sklepu albo właściciel: może sam przyjąć to, co policzył, i zamknąć różnicę bez poprawki. */
export function useAdministersStore() {
  const me = useCurrentUser()
  const store = useCurrentStore()
  return me.owner || (store !== null && (me.adminStores ?? []).includes(store.id))
}
