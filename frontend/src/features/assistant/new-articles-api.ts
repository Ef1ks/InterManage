import { keepPreviousData, useMutation, useQuery } from '@tanstack/react-query'
import { toast } from 'sonner'

import { ApiError, api } from '@/lib/api'
import type { SaleUnit } from '@/lib/types'

/**
 * `LOADING`: plik czeka na komputer sklepu albo makro, `LOAD_BY_HAND`: plik trzeba wczytać w Mercalys ręcznie,
 * `CARD`: artykuł już jest, ustawia się kaucja albo PLU, `PRICES`: gotowy, drukują się etykiety i idą ceny na kasy.
 */
export type NewArticleStatus = 'LOADING' | 'LOAD_BY_HAND' | 'CARD' | 'PRICES' | 'FAILED' | 'DONE'

/** Zakładana kartoteka. */
export type NewArticle = {
  id: string
  proposalId: string | null
  ean: string
  name: string
  brand: string | null
  supplier: string | null
  depositCode: number | null
  weighed: boolean
  /** Kod PLU na sztuki (wyrób z kalkulacji na sztuki). */
  byPiece: boolean
  status: NewArticleStatus
  articleLoaded: boolean
  /** Kaucja albo PLU gotowe: zostały tylko ceny na kasy. */
  cardReady: boolean
  error: string | null
  createdBy: string | null
  createdAt: string
  doneAt: string | null
}

/** Propozycja założenia kartoteki pod odpowiedzią asystenta; `order` to zlecenie tej kartoteki. */
export type ArticleProposal = {
  id: string
  ean: string | null
  name: string
  brand: string | null
  size: string | null
  weighed: boolean
  deposit: boolean
  order: NewArticle | null
}

/** Formularz wypełniony przez serwer; czego nie znalazł, jest puste. */
export type NewArticleDraft = {
  ean: string | null
  name: string | null
  brand: string | null
  unit: SaleUnit
  netContent: number
  subfamilyCode: string | null
  subfamilyProposals: string[]
  vatPercent: number | null
  purchasePrice: number | null
  salePrice: number | null
  supplierId: string | null
  deposit: boolean
  depositCode: number | null
  weighed: boolean
  byPiece: boolean
  notes: string[]
  /** Te z `notes`, które osoba ma sprawdzić. */
  checks: string[]
  /** Nazwa do ceny sugerowanej (podobne artykuły, cena z banderoli). */
  priceName: string | null
}

export type NewArticleRequest = {
  proposalId: string | null
  calculationId: string | null
  ean: string | null
  name: string
  brand: string | null
  unit: SaleUnit
  netContent: number
  subfamilyCode: string
  vatPercent: number
  purchasePrice: number
  salePrice: number
  supplierId: string
  depositCode: number | null
  weighed: boolean
  pluSection: string | null
  labelFormat: string | null
  shelfLifeDays: number | null
}

const path = (storeId: string) => `/stores/${storeId}/new-articles`

export function useNewArticles(storeId: string, enabled: boolean) {
  return useQuery({
    queryKey: ['stores', storeId, 'new-articles'],
    queryFn: () => api<NewArticle[]>(path(storeId)),
    enabled,
  })
}

/** Zlecenie kartoteki z kalkulacji nowego wyrobu; puste, dopóki nikt jej nie założył. */
export function useCalculationArticle(storeId: string, calculationId: string | undefined) {
  return useQuery({
    queryKey: ['stores', storeId, 'new-articles', 'calculation', calculationId],
    queryFn: () => api<NewArticle[]>(`${path(storeId)}?calculationId=${calculationId}`),
    enabled: calculationId !== undefined,
    select: (orders): NewArticle | null => orders[0] ?? null,
  })
}

/** Co wiadomo o towarze: propozycja asystenta albo kalkulacja nowego wyrobu. */
export type NewArticleDraftInput = Omit<ArticleProposal, 'id' | 'order'> & { calculationId?: string }

/** Skąd zakładany jest artykuł: propozycja asystenta albo kalkulacja nowego wyrobu. */
export type NewArticleSource = { proposal: ArticleProposal } | { calculation: { id: string; name: string } }

export const draftInput = (source: NewArticleSource): NewArticleDraftInput =>
  'calculation' in source
    ? {
        ean: null,
        name: source.calculation.name,
        brand: null,
        size: null,
        weighed: true,
        deposit: false,
        calculationId: source.calculation.id,
      }
    : source.proposal

/** Wypełnienie formularza: mutacja, bo propozycja AI kosztuje i nie może się sama odświeżyć. */
export function useNewArticleDraft(storeId: string) {
  return useMutation({
    mutationFn: ({ ean, name, brand, size, weighed, deposit, calculationId }: NewArticleDraftInput) =>
      api<NewArticleDraft>(`${path(storeId)}/draft`, {
        method: 'POST',
        json: { ean, name, brand, size, weighed, deposit, calculationId },
      }),
    meta: { invalidates: false },
  })
}

export type PriceInputs = { supplierId: string; subfamily: string; unitNet: number; vat: number; name: string | null }

/** Cena sugerowana brutto do bieżących danych formularza; bez kompletu nie pyta. */
export function useSuggestedPrice(storeId: string, inputs: PriceInputs | null) {
  return useQuery({
    queryKey: ['stores', storeId, 'new-articles', 'price', inputs],
    queryFn: () => {
      const { supplierId, subfamily, unitNet, vat, name } = inputs!
      const params = new URLSearchParams({ subfamily, unitNet: String(unitNet), vat: String(vat) })
      if (supplierId) params.set('supplierId', supplierId)
      if (name) params.set('name', name)
      return api<{ suggested: number | null }>(`${path(storeId)}/price?${params}`)
    },
    enabled: inputs !== null,
    placeholderData: keepPreviousData,
  })
}

/** Błędy pokazuje formularz. */
export function useCreateNewArticle(storeId: string) {
  return useMutation({
    mutationFn: (body: NewArticleRequest) => api<NewArticle>(path(storeId), { method: 'POST', json: body }),
  })
}

const showError = (error: Error) =>
  toast.error(error instanceof ApiError ? error.message : 'Nie udało się zapisać zmiany')

export function useNewArticleActions(storeId: string) {
  const step = (name: 'retry' | 'confirm' | 'restore') => (id: string) =>
    api<NewArticle>(`${path(storeId)}/${id}/${name}`, { method: 'POST' })
  const retry = useMutation({ mutationFn: step('retry'), onError: showError })
  const confirm = useMutation({ mutationFn: step('confirm'), onError: showError })
  const restore = useMutation({ mutationFn: step('restore'), onError: showError })
  const cancel = useMutation({
    mutationFn: (article: NewArticle) => api<void>(`${path(storeId)}/${article.id}`, { method: 'DELETE' }),
    onSuccess: (_, article) =>
      toast.success('Anulowano zakładanie kartoteki', {
        description: article.name,
        action: { label: 'Przywróć', onClick: () => restore.mutate(article.id) },
      }),
    onError: showError,
  })
  return { retry, confirm, cancel, busy: retry.isPending || confirm.isPending || cancel.isPending }
}
