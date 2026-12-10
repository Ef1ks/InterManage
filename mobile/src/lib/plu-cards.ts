import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'

import { api, filePart } from './api'
import type { PickedImage } from './chat-images'
import type { PluCard, PluCardArticle, PluCardStatus, PluProductType } from './types'

const key = (storeId: string) => ['stores', storeId, 'plu-cards'] as const
const path = (storeId: string) => `/stores/${storeId}/plu-cards`

/** Limity wagi (ustalenie z 4.12.2026), te same co na serwerze (`PluText`). */
export const PLU_LIMITS = {
  composition: 500,
  producer: 100,
  storage: 100,
} as const

/** Odczyt zdjęcia przez AI trwa kilka do kilkunastu sekund, przy przeciążeniu modelu dłużej. */
const SCAN_TIMEOUT_MS = 150_000

/** Stany, w których coś jeszcze się dzieje na komputerze sklepu: wtedy karta odświeża się sama. */
export const ACTIVE: ReadonlySet<PluCardStatus> = new Set(['WAITING', 'RUNNING', 'LABELS'])

export const STATUS_LABEL: Record<PluCardStatus, string> = {
  TO_CONFIRM: 'Do potwierdzenia',
  WAITING: 'Czeka na komputer',
  RUNNING: 'Wpisuję w Mercalys',
  FAILED: 'Makro nie przeszło',
  LABELS: 'Etykiety i kasy',
  DONE: 'Gotowe',
  LABELS_FAILED: 'Etykiety nie przeszły',
  CANCELLED: 'Anulowana',
}

export const TYPE_OPTIONS: { value: PluProductType; label: string }[] = [
  { value: 'COLD_CUT', label: 'Wędlina · 10 dni' },
  { value: 'CHEESE', label: 'Ser · 4 dni' },
  { value: 'OTHER', label: 'Inne' },
]

/** Ostatnie karty sklepu (20); odświeża się, póki któraś jest w drodze. */
/**
 * Serwer sprzed dodania pól (np. produkcja przed wdrożeniem) ich nie wysyła; bez uzupełnienia
 * `card.barcodes.length` wywracał ekran karty zaraz po odczycie zdjęcia.
 */
const normalize = (card: PluCard): PluCard => ({
  ...card,
  barcodes: card.barcodes ?? [],
  barcodeMatch: card.barcodeMatch ?? false,
  pluCode: card.pluCode ?? null,
  candidates: card.candidates ?? [],
})

export function usePluCards(storeId: string | undefined) {
  return useQuery({
    queryKey: key(storeId ?? ''),
    queryFn: async () => (await api<PluCard[]>(path(storeId!))).map(normalize),
    enabled: storeId !== undefined,
    refetchInterval: (query) => (query.state.data?.some((card) => ACTIVE.has(card.status)) ? 4000 : false),
  })
}

export function usePluCard(storeId: string | undefined, id: string | null) {
  return useQuery({
    queryKey: [...key(storeId ?? ''), id],
    queryFn: async () => normalize(await api<PluCard>(`${path(storeId!)}/${id}`)),
    enabled: storeId !== undefined && id !== null,
    refetchInterval: (query) => (query.state.data && ACTIVE.has(query.state.data.status) ? 3000 : false),
  })
}

/**
 * Artykuły wagowe z kartoteki po nazwie, marce, EAN-ie albo ITM8; pełny kod z etykiety (z wagą)
 * też trafia. Poprzednie wyniki zostają na ekranie, póki pisanie trwa.
 */
export function useScaleArticles(storeId: string, query: string, producer: string) {
  return useQuery({
    queryKey: [...key(storeId), 'articles', query, producer],
    queryFn: () => api<PluCardArticle[]>(`${path(storeId)}/articles?${new URLSearchParams({ query, producer })}`),
    enabled: query.trim().length > 0,
    placeholderData: (previous) => (query.trim() ? previous : undefined),
    staleTime: 60_000,
  })
}

export type PluCardUpdate = {
  productId: string
  composition: string
  producer: string
  storage: string
  productType: PluProductType
  /** Tylko przy „Inne”: termin w dniach; null zostawia termin w Mercalys bez zmian. */
  shelfLifeDays: number | null
}

export function usePluCardActions(storeId: string) {
  const queryClient = useQueryClient()
  const store = (card: PluCard) => {
    queryClient.setQueryData([...key(storeId), card.id], normalize(card))
    void queryClient.invalidateQueries({ queryKey: key(storeId), exact: true })
  }
  return {
    scan: useMutation({
      mutationFn: (photo: PickedImage) => {
        const form = new FormData()
        form.append('file', filePart(photo.uri, photo.name, photo.type))
        return api<PluCard>(`${path(storeId)}/scan`, {
          method: 'POST',
          form,
          timeoutMs: SCAN_TIMEOUT_MS,
        })
      },
      onSuccess: store,
    }),
    confirm: useMutation({
      mutationFn: ({ id, update }: { id: string; update: PluCardUpdate }) =>
        api<PluCard>(`${path(storeId)}/${id}`, { method: 'PUT', json: update }),
      onSuccess: store,
    }),
    cancel: useMutation({
      mutationFn: (id: string) => api<PluCard>(`${path(storeId)}/${id}/cancel`, { method: 'POST' }),
      onSuccess: store,
    }),
    restore: useMutation({
      mutationFn: (id: string) => api<PluCard>(`${path(storeId)}/${id}/restore`, { method: 'POST' }),
      onSuccess: store,
    }),
  }
}
