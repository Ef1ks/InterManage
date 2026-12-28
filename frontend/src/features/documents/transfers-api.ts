import { keepPreviousData, useMutation, useQuery } from '@tanstack/react-query'
import { toast } from 'sonner'

import { type TransferNote, transferNotesKey, transferNotesPath } from '@/features/assistant/transfer-notes-api'
import type { DateRange } from '@/features/sales/periods'
import { ApiError, api } from '@/lib/api'
import { BACKGROUND, BACKGROUND_STALE, minutes } from '@/lib/poll'

export type MovementStatus = 'WAITING' | 'UNDERWAY' | 'RECEIVED' | 'DIFFERENCE' | 'UNISSUED'
export type MovementLineStatus = 'WAITING' | 'RECEIVED' | 'PARTIAL' | 'MISSING' | 'EXCESS' | 'UNISSUED'

export type MovementLine = {
  itm8: string
  ean: string | null
  name: string | null
  unit: string | null
  issued: number
  received: number
  difference: number
  status: MovementLineStatus
}

/** MM między sklepami: co wydano i co przyjęto. Bez wydania (`UNISSUED`) jest tylko `receiptId`. */
export type TransferMovement = {
  noteId: string | null
  documentId: string | null
  receiptId: string | null
  /** Wpis w „Od innych sklepów” z raportu dokumentów. */
  transferId: string | null
  number: string
  date: string
  fromStoreId: string
  fromStore: string
  toStoreId: string
  toStore: string
  status: MovementStatus
  receipts: { id: string | null; number: string | null; date: string; by: string | null }[]
  openReceiptId: string | null
  explanation: { id: string; description: string; by: string | null; at: string } | null
  lines: MovementLine[]
}

export type IncomingNotes = {
  waiting: TransferMovement[]
  underway: TransferMovement[]
  received: TransferMovement[]
}

type MovementId = Pick<TransferMovement, 'noteId' | 'documentId' | 'receiptId'>

/** Jedno id w adresie: MM z aplikacji, dokument z raportu albo samo przyjęcie. */
export const movementQuery = ({ noteId, documentId, receiptId }: MovementId) =>
  noteId ? `noteId=${noteId}` : documentId ? `documentId=${documentId}` : `receiptId=${receiptId}`

const movementBody = ({ noteId, documentId, receiptId }: MovementId) =>
  noteId ? { noteId } : documentId ? { documentId } : { receiptId }

/** Coś się nie zgadza i nikt tego nie wyjaśnił. */
export const isUnresolved = (movement: TransferMovement) =>
  !movement.explanation && (movement.status === 'DIFFERENCE' || movement.status === 'UNISSUED')

/** Ile z MM sklep może jeszcze przyjąć (pozycje). */
export const leftToReceive = (movement: TransferMovement) =>
  movement.status === 'UNISSUED' ? 0 : movement.lines.filter((line) => line.issued > line.received).length

export function useIncomingNotes(storeId: string) {
  return useQuery({
    queryKey: [...transferNotesKey(storeId), 'incoming'],
    queryFn: () => api<IncomingNotes>(`${transferNotesPath(storeId)}/incoming`),
  })
}

/** Licznik w menu i na Pulpicie. Nowa MM daje zdarzenie z serwera, odpytywanie jest tylko na wszelki wypadek. */
export function useIncomingNotesCount(storeId: string, enabled: boolean) {
  return useQuery({
    queryKey: [...transferNotesKey(storeId), 'incoming', 'count'],
    queryFn: () => api<number>(`${transferNotesPath(storeId)}/incoming/count`),
    enabled,
    refetchInterval: minutes(10),
    staleTime: BACKGROUND_STALE,
    meta: BACKGROUND,
  })
}

export function useUnresolvedTransfersCount(storeId: string, enabled: boolean) {
  return useQuery({
    queryKey: [...transferNotesKey(storeId), 'report', 'unresolved'],
    queryFn: () => api<number>(`${transferNotesPath(storeId)}/report/unresolved-count`),
    enabled,
    staleTime: BACKGROUND_STALE,
    meta: BACKGROUND,
  })
}

export function useTransferMovement(storeId: string, noteId: string) {
  return useQuery({
    queryKey: [...transferNotesKey(storeId), 'movement', noteId],
    queryFn: () => api<TransferMovement>(`${transferNotesPath(storeId)}/movement?noteId=${noteId}`),
  })
}

export function useTransferReport(storeId: string, range: DateRange, enabled: boolean) {
  return useQuery({
    queryKey: [...transferNotesKey(storeId), 'report', range],
    queryFn: () => api<TransferMovement[]>(`${transferNotesPath(storeId)}/report?from=${range.from}&to=${range.to}`),
    enabled,
    placeholderData: keepPreviousData,
  })
}

export type Direction = 'ISSUED' | 'RECEIVED'

export function transferReportPdfPath(
  storeId: string,
  range: DateRange,
  direction: Direction | null,
  differences: boolean,
) {
  const params = new URLSearchParams({ from: range.from, to: range.to, differences: String(differences) })
  if (direction) params.set('direction', direction)
  return `${transferNotesPath(storeId)}/report/pdf?${params}`
}

export const movementPdfPath = (storeId: string, movement: MovementId) =>
  `${transferNotesPath(storeId)}/movement/pdf?${movementQuery(movement)}`

const showError = (error: Error) =>
  toast.error(error instanceof ApiError ? error.message : 'Nie udało się zapisać zmiany')

/** „Przyjmij MM”: szkic przyjęcia z tym, co jeszcze zostało; drugie kliknięcie otwiera ten sam. */
export function useOpenReceipt(storeId: string) {
  return useMutation({
    mutationFn: (movement: MovementId) =>
      api<TransferNote>(`${transferNotesPath(storeId)}/receipts`, { method: 'POST', json: movementBody(movement) }),
    onError: showError,
  })
}

export function useExplainTransfer(storeId: string) {
  const path = `${transferNotesPath(storeId)}/explanations`
  const explain = useMutation({
    mutationFn: ({ movement, description }: { movement: MovementId; description: string }) =>
      api<TransferMovement>(path, { method: 'POST', json: { ...movementBody(movement), description } }),
  })
  const unexplain = useMutation({
    mutationFn: (movement: TransferMovement) =>
      api<TransferMovement>(`${path}?${movementQuery(movement)}`, { method: 'DELETE' }),
    onSuccess: (_, movement) => {
      const description = movement.explanation?.description
      toast.success('Cofnięto wyjaśnienie', {
        action: description
          ? { label: 'Przywróć', onClick: () => explain.mutate({ movement, description }, { onError: showError }) }
          : undefined,
      })
    },
    onError: showError,
  })
  return { explain, unexplain }
}
