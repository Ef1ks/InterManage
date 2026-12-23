import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { toast } from 'sonner'

import { useCan } from '@/features/auth/api'
import { ApiError, api } from '@/lib/api'

export type TransferCandidate = {
  itm8: string
  ean: string | null
  name: string | null
  brand: string | null
  unit: string | null
}

/** `itm8` puste: artykuł do wyboru. `quantity` puste: na kartce nie wpisano ilości. */
export type TransferNoteLine = {
  id: string
  source: 'FORM' | 'HANDWRITTEN' | 'ADDED' | 'CORRECTION'
  itm8: string | null
  ean: string | null
  name: string | null
  unit: string | null
  /** Zamówiono, a przy wycofaniu ilość na MM przed zmianą. */
  orderedQuantity: number | null
  quantity: number | null
  unitNet: number | null
  readName: string | null
  readNote: string | null
  removed: boolean
  candidates: TransferCandidate[]
}

export type TransferOrder = {
  id: string
  storeNumber: string
  storeName: string
  deliveryDate: string
  fulfilled: boolean
}

/** MM z asystenta; `REVERSAL`: wycofanie albo poprawa wcześniejszej (`sourceNumber`). */
export type TransferNote = {
  id: string
  kind: 'ISSUE' | 'REVERSAL'
  status: 'DRAFT' | 'WAITING' | 'RUNNING' | 'DONE' | 'FAILED' | 'CANCELLED'
  failure: string | null
  targetStoreId: string | null
  targetName: string | null
  order: TransferOrder | null
  orderMessage: string | null
  deliveryDate: string | null
  sourceNumber: string | null
  copies: number | null
  documentId: string | null
  documentNumber: string | null
  warnings: string[]
  lines: TransferNoteLine[]
  computer: string | null
  queuePosition: number | null
  createdAt: string
  approvedAt: string | null
}

export type AssistantTransferNotes = { notes: TransferNote[]; list: boolean }

export type TransferSource = {
  noteId: string | null
  documentId: string | null
  number: string
  date: string
  targetName: string | null
  lineCount: number
  lines: { itm8: string; ean: string | null; name: string | null; unit: string | null; quantity: number }[]
}

export type TransferTargets = { orders: TransferOrder[]; stores: { id: string; number: string; name: string }[] }

const path = (storeId: string) => `/stores/${storeId}/transfer-notes`
const key = (storeId: string) => ['stores', storeId, 'transfer-notes'] as const

const showError = (error: Error) =>
  toast.error(error instanceof ApiError ? error.message : 'Nie udało się zapisać zmiany')

export function useCanEditTransferNotes() {
  const dataEntry = useCan('DATA_ENTRY', 'EDIT')
  const deliOrders = useCan('DELI_ORDERS', 'EDIT')
  return dataEntry || deliOrders
}

export function useCanSeeTransferNotes() {
  const dataEntry = useCan('DATA_ENTRY')
  const deliOrders = useCan('DELI_ORDERS')
  return dataEntry || deliOrders
}

export function useTransferNote(storeId: string, id: string) {
  return useQuery({
    queryKey: [...key(storeId), 'note', id],
    queryFn: () => api<TransferNote>(`${path(storeId)}/${id}`),
  })
}

export function useTransferTargets(storeId: string, enabled: boolean) {
  return useQuery({
    queryKey: [...key(storeId), 'targets'],
    queryFn: () => api<TransferTargets>(`${path(storeId)}/targets`),
    enabled,
  })
}

export function useTransferSources(storeId: string) {
  return useQuery({
    queryKey: [...key(storeId), 'sources'],
    queryFn: () => api<TransferSource[]>(`${path(storeId)}/sources`),
  })
}

export const sourceKey = (source: Pick<TransferSource, 'noteId' | 'documentId'>) =>
  source.noteId ? `noteId=${source.noteId}` : `documentId=${source.documentId}`

export function useTransferSource(storeId: string, source: TransferSource) {
  const query = sourceKey(source)
  return useQuery({
    queryKey: [...key(storeId), 'sources', query],
    queryFn: () => api<TransferSource>(`${path(storeId)}/sources/details?${query}`),
  })
}

type LineChange = { code?: string; quantity?: number; removed?: boolean }

/** Zmiany MM. Odpowiedź od razu trafia do panelu; rozmowa odświeża się ze zdarzenia z serwera. */
export function useTransferNoteActions(storeId: string) {
  const queryClient = useQueryClient()
  const save = (note: TransferNote) => {
    queryClient.setQueryData([...key(storeId), 'note', note.id], note)
    void queryClient.invalidateQueries({ queryKey: ['stores', storeId, 'assistant', 'conversations'] })
  }
  const options = { onSuccess: save, onError: showError }
  const post = (id: string, action: string, json?: object) =>
    api<TransferNote>(`${path(storeId)}/${id}/${action}`, { method: 'POST', json })

  const add = useMutation({
    mutationFn: ({ id, items }: { id: string; items: { code: string; quantity: number }[] }) =>
      post(id, 'lines', { items }),
    ...options,
  })
  const change = useMutation({
    mutationFn: ({ id, lineId, ...json }: LineChange & { id: string; lineId: string }) =>
      api<TransferNote>(`${path(storeId)}/${id}/lines/${lineId}`, { method: 'PUT', json }),
    ...options,
  })
  const target = useMutation({
    mutationFn: ({ id, ...json }: { id: string; orderId: string | null; storeId: string | null }) =>
      api<TransferNote>(`${path(storeId)}/${id}/target`, { method: 'PUT', json }),
    ...options,
  })
  const approve = useMutation({
    mutationFn: ({ id, copies }: { id: string; copies: number }) => post(id, 'approve', { copies }),
    ...options,
  })
  const retry = useMutation({ mutationFn: (id: string) => post(id, 'retry'), ...options })
  const restore = useMutation({ mutationFn: (id: string) => post(id, 'restore'), ...options })
  const cancel = useMutation({
    mutationFn: (id: string) => post(id, 'cancel'),
    onSuccess: (note) => {
      save(note)
      toast.success(note.approvedAt ? 'Anulowano MM' : 'Odrzucono szkic MM', {
        action: { label: 'Przywróć', onClick: () => restore.mutate(note.id) },
      })
    },
    onError: showError,
  })
  const correct = useMutation({
    mutationFn: (json: {
      noteId: string | null
      documentId: string | null
      lines: { itm8: string; quantity: number }[]
    }) => api<TransferNote>(`${path(storeId)}/corrections`, { method: 'POST', json }),
    ...options,
  })
  return { add, change, target, approve, retry, restore, cancel, correct }
}

export const transferFilePath = (storeId: string, id: string, format: 'pdf' | 'proto' | 'xlsx' | 'xml') =>
  `${path(storeId)}/${id}/export/${format}`

/** MM bez wskazanego sklepu nie da się utworzyć. */
export const needsTarget = (note: TransferNote) => note.kind === 'ISSUE' && !note.targetName

/** Pozycje do załatwienia przed utworzeniem MM. */
export function openIssues(note: TransferNote) {
  const lines = note.lines.filter((line) => !line.removed)
  return {
    unknown: lines.filter((line) => !line.itm8 && line.quantity !== 0),
    doubtful: lines.filter((line) => line.itm8 && line.readNote),
    empty: lines.filter((line) => line.itm8 && line.quantity === null),
    ready: lines.filter((line) => line.itm8 && line.quantity !== null && line.quantity !== 0),
  }
}
