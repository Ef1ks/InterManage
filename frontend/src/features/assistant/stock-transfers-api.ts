import { useMutation } from '@tanstack/react-query'
import { toast } from 'sonner'

import { ApiError, api } from '@/lib/api'

export type TransferItem = { itm8: string; ean: string; name: string | null; quantity: number }

/**
 * Zlecenie przeniesienia stanów (jedno „Tak” = jedno makro). `CHECK`: makro stanęło przy potwierdzaniu, więc osoba
 * sprawdza w Mercalys pary `UNKNOWN`; puszczone drugi raz przeniosłyby stan podwójnie.
 */
export type TransferRequest = {
  id: string
  status: 'WAITING' | 'RUNNING' | 'DONE' | 'CHECK' | 'FAILED' | 'CANCELLED'
  failure: string | null
  lines: {
    id: string
    proposalId: string | null
    state: 'PENDING' | 'DONE' | 'NOT_DONE' | 'UNKNOWN'
    /** Co naprawdę zlecono: osoba mogła w propozycji zmienić artykuł albo ilość. */
    from: TransferItem
    to: TransferItem[]
  }[]
  computer: string | null
  queuePosition: number | null
}

export type TransferCandidate = { itm8: string; ean: string; name: string | null; brand: string | null }

/**
 * Artykuł pary; `stock` z ostatniego raportu kartoteki, `purchasePrice` netto z ostatniego zakupu. Bez `itm8` artykuł
 * wybiera osoba: `readName` to nazwa z dokumentu, `candidates` podobne z kartoteki. Pusta `quantity` = nieczytelna.
 */
export type TransferSide = {
  itm8: string | null
  ean: string | null
  name: string | null
  brand: string | null
  unit: string | null
  stock: number | null
  purchasePrice: number | null
  quantity: number | null
  readName?: string | null
  /** Skąd ilość, np. „na WZ 2 op. × 6 szt.”. */
  note?: string | null
  candidates?: TransferCandidate[]
}

/**
 * `from` schodzi na minus, `to` dostaje plus, `others`: kolejne na plusie w tym samym przesunięciu (gratisy).
 * `unitCost`: po ile netto wyjdzie średnio jednostka na plusie.
 */
export type TransferDraft = {
  from: TransferSide
  to: TransferSide
  others: TransferSide[]
  value: number | null
  unitCost: number | null
  warnings: string[]
}

/** `print`: osoba poprosiła o wydruk danych transakcji; brak = bez wydruku. */
export type TransferProposal = {
  id: string
  transfer: TransferDraft
  print?: boolean | null
  request: TransferRequest | null
}

/** Przeniesienie po wyborach osoby: wszystkie artykuły i ilości znane. */
export type TransferOrder = {
  proposalId: string
  from: string
  fromQuantity: number
  to: string
  toQuantity: number
  others: { code: string; quantity: number }[]
}

export const plusSides = ({ to, others }: TransferDraft) => [to, ...others]

/** Ten sam artykuł na plusie z tego samego minusa; niewybrany artykuł na minusie może być każdym. */
export function sameTransfer({ transfer: a }: TransferProposal, { transfer: b }: TransferProposal) {
  if (a.from.itm8 !== null && b.from.itm8 !== null && a.from.itm8 !== b.from.itm8) return false
  return plusSides(a).some((one) =>
    plusSides(b).some(
      (two) => (one.itm8 !== null && one.itm8 === two.itm8) || (!!one.readName && one.readName === two.readName),
    ),
  )
}

export const withPrint = (proposals: TransferProposal[]) => proposals.some(({ print }) => print === true)

const path = (storeId: string) => `/stores/${storeId}/stock-transfers`

const showError = (error: Error) =>
  toast.error(error instanceof ApiError ? error.message : 'Nie udało się zapisać zmiany')

export function useTransferActions(storeId: string) {
  const create = useMutation({
    mutationFn: ({ items, print }: { items: TransferOrder[]; print: boolean }) =>
      api<TransferRequest>(path(storeId), { method: 'POST', json: { items, print } }),
    onError: showError,
  })
  const retry = useMutation({
    mutationFn: (id: string) => api<TransferRequest>(`${path(storeId)}/${id}/retry`, { method: 'POST' }),
    onError: showError,
  })
  const resolve = useMutation({
    mutationFn: ({ id, lineId, moved }: { id: string; lineId: string; moved: boolean }) =>
      api<TransferRequest>(`${path(storeId)}/${id}/lines/${lineId}/resolve`, { method: 'POST', json: { moved } }),
    onError: showError,
  })
  const restore = useMutation({
    mutationFn: (id: string) => api<TransferRequest>(`${path(storeId)}/${id}/restore`, { method: 'POST' }),
    onError: showError,
  })
  const cancel = useMutation({
    mutationFn: (id: string) => api<TransferRequest>(`${path(storeId)}/${id}/cancel`, { method: 'POST' }),
    onSuccess: (request) =>
      toast.success('Anulowano przeniesienie stanu', {
        action: { label: 'Przywróć', onClick: () => restore.mutate(request.id) },
      }),
    onError: showError,
  })
  return { create, retry, resolve, restore, cancel }
}
