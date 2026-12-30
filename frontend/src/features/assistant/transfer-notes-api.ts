import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { toast } from 'sonner'

import { useCan } from '@/features/auth/api'
import { useExistingNote } from '@/features/transfers/use-existing-note'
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
  source: 'FORM' | 'HANDWRITTEN' | 'ADDED' | 'CORRECTION' | 'TRANSFER'
  itm8: string | null
  ean: string | null
  name: string | null
  brand: string | null
  unit: string | null
  /** Zamówiono, przy wycofaniu ilość na MM przed zmianą, a przy przyjęciu ile wydał drugi sklep. */
  orderedQuantity: number | null
  quantity: number | null
  unitNet: number | null
  readName: string | null
  readNote: string | null
  /** Przyjęcie: artykuł sklepu, który wydał towar. */
  sourceItm8: string | null
  sourceEan: string | null
  /** Ile policzył magazynier i jego uwaga; `changedBy…`: kto to potem poprawił na komputerze. */
  countedQuantity: number | null
  countNote: string | null
  changedByName: string | null
  changedAt: string | null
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

/**
 * MM z aplikacji. `ISSUE`: wydanie do sklepu `target…`; `RECEIPT`: przyjęcie od sklepu `target…`, `source…` to jego
 * MM; `REVERSAL`: wycofanie albo poprawa wcześniejszej (`sourceNumber`).
 */
export type TransferNote = {
  id: string
  kind: 'ISSUE' | 'REVERSAL' | 'RECEIPT'
  status: 'DRAFT' | 'WAITING' | 'RUNNING' | 'DONE' | 'FAILED' | 'CANCELLED'
  failure: string | null
  targetStoreId: string | null
  targetName: string | null
  order: TransferOrder | null
  orderMessage: string | null
  deliveryDate: string | null
  sourceNoteId: string | null
  sourceDocumentId: string | null
  sourceNumber: string | null
  copies: number | null
  /** Puste = nie ma plików do pobrania (szkic albo przyjęcie, na którym nic nie przyszło). */
  fileName: string | null
  documentId: string | null
  documentNumber: string | null
  /** Przyjęcie po ponownym liczeniu: ilości linii to zmiany wobec `orderedQuantity`. */
  recount: boolean
  /** Osoba albo kolektor. */
  authorName: string | null
  /** Szkic wycofania MM, której drugi sklep jeszcze nie przeliczył: tylko w całości. */
  withdrawal: boolean
  /** Korekta przyjęcia bez wydania: zawsze w całości, towar schodzi ze stanu. */
  receiptCorrection: boolean
  /** Wydanie do towaru, który drugi sklep już przyjął: sklepu nie można zmienić. */
  forReceipt: boolean
  countedById: string | null
  countedByName: string | null
  countedAt: string | null
  warnings: string[]
  lines: TransferNoteLine[]
  computer: string | null
  queuePosition: number | null
  createdAt: string
  approvedAt: string | null
  /** „Wprowadzone ręcznie”: jest w Mercalys bez makra. */
  enteredAt: string | null
  /** Dokument z Mercalys wskazała osoba. */
  documentChosen: boolean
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

export const transferNotesPath = (storeId: string) => `/stores/${storeId}/transfer-notes`
export const transferNotesKey = (storeId: string) => ['stores', storeId, 'transfer-notes'] as const

const showError = (error: Error) =>
  toast.error(error instanceof ApiError ? error.message : 'Nie udało się zapisać zmiany')

/** Wydać, przyjąć na komputerze i poprawić MM może edycja „MM między sklepami”. */
export const useCanEditTransferNotes = () => useCan('TRANSFERS', 'EDIT')
export const useCanSeeTransferNotes = () => useCan('TRANSFERS')

export function useTransferNote(storeId: string, id: string) {
  return useQuery({
    queryKey: [...transferNotesKey(storeId), 'note', id],
    queryFn: () => api<TransferNote>(`${transferNotesPath(storeId)}/${id}`),
  })
}

export function useTransferTargets(storeId: string, enabled: boolean) {
  return useQuery({
    queryKey: [...transferNotesKey(storeId), 'targets'],
    queryFn: () => api<TransferTargets>(`${transferNotesPath(storeId)}/targets`),
    enabled,
  })
}

export function useTransferSources(storeId: string) {
  return useQuery({
    queryKey: [...transferNotesKey(storeId), 'sources'],
    queryFn: () => api<TransferSource[]>(`${transferNotesPath(storeId)}/sources`),
  })
}

export const sourceKey = (source: Pick<TransferSource, 'noteId' | 'documentId'>) =>
  source.noteId ? `noteId=${source.noteId}` : `documentId=${source.documentId}`

export function useTransferSource(storeId: string, source: TransferSource) {
  const query = sourceKey(source)
  return useQuery({
    queryKey: [...transferNotesKey(storeId), 'sources', query],
    queryFn: () => api<TransferSource>(`${transferNotesPath(storeId)}/sources/details?${query}`),
  })
}

type LineChange = { code?: string; quantity?: number; removed?: boolean }

/** Zmiany MM. Odpowiedź od razu trafia do panelu; rozmowa odświeża się ze zdarzenia z serwera. */
export function useTransferNoteActions(
  storeId: string,
  /** „To ta sama”: zamiast szkicu zostaje przyjęcie, które jest już w Mercalys. */
  onReplaced?: (id: string) => void,
) {
  const queryClient = useQueryClient()
  const existing = useExistingNote()
  const save = (note: TransferNote) => {
    queryClient.setQueryData([...transferNotesKey(storeId), 'note', note.id], note)
    void queryClient.invalidateQueries({ queryKey: ['stores', storeId, 'assistant', 'conversations'] })
  }
  const options = { onSuccess: save, onError: showError }
  const post = (id: string, action: string, json?: object) =>
    api<TransferNote>(`${transferNotesPath(storeId)}/${id}/${action}`, { method: 'POST', json })

  const add = useMutation({
    mutationFn: ({ id, items }: { id: string; items: { code: string; quantity: number }[] }) =>
      post(id, 'lines', { items }),
    ...options,
  })
  const change = useMutation({
    mutationFn: ({ id, lineId, ...json }: LineChange & { id: string; lineId: string }) =>
      api<TransferNote>(`${transferNotesPath(storeId)}/${id}/lines/${lineId}`, { method: 'PUT', json }),
    ...options,
  })
  const target = useMutation({
    mutationFn: ({ id, ...json }: { id: string; orderId: string | null; storeId: string | null }) =>
      api<TransferNote>(`${transferNotesPath(storeId)}/${id}/target`, { method: 'PUT', json }),
    ...options,
  })
  const approve = useMutation({
    mutationFn: ({ id, copies }: { id: string; copies: number }) =>
      existing.send((decision) => post(id, 'approve', { copies, ...decision })),
    onSuccess: (note, { id }) => {
      save(note)
      if (note.id !== id) onReplaced?.(note.id)
      // Przyjęta MM znika z listy czekających razem z oknem, więc wynik mówi powiadomienie.
      if (note.kind === 'RECEIPT') {
        toast.success('MM przyjęta', {
          description: note.enteredAt
            ? 'Jest już w Mercalys, więc komputer sklepu niczego nie wprowadzi.'
            : note.fileName
              ? 'Komputer sklepu wprowadzi ją do Mercalys.'
              : 'Nic nie przyszło, więc do Mercalys nic nie wchodzi.',
        })
      }
    },
    onError: showError,
  })
  const retry = useMutation({ mutationFn: (id: string) => post(id, 'retry'), ...options })
  const restore = useMutation({ mutationFn: (id: string) => post(id, 'restore'), ...options })
  const cancel = useMutation({
    mutationFn: (id: string) => post(id, 'cancel'),
    onSuccess: (note) => {
      save(note)
      const recounted = note.kind === 'RECEIPT' && !note.approvedAt
      toast.success(
        recounted ? 'MM wróciła do przeliczenia' : note.approvedAt ? 'Anulowano MM' : 'Odrzucono szkic MM',
        {
          action: { label: 'Przywróć', onClick: () => restore.mutate(note.id) },
        },
      )
    },
    onError: showError,
  })
  const correct = useMutation({
    mutationFn: (json: {
      noteId: string | null
      documentId: string | null
      lines: { itm8: string; quantity: number }[]
    }) => api<TransferNote>(`${transferNotesPath(storeId)}/corrections`, { method: 'POST', json }),
    ...options,
  })
  /** Cofnięte „Wprowadzone ręcznie”: MM wraca do poprzedniego stanu albo zostaje anulowana (wtedy „Przywróć”). */
  const undoEntered = useMutation({
    mutationFn: (id: string) => api<TransferNote>(`${transferNotesPath(storeId)}/${id}/entered`, { method: 'DELETE' }),
    onSuccess: (note) => {
      save(note)
      void queryClient.invalidateQueries({ queryKey: transferNotesKey(storeId) })
      toast.success('Cofnięto „Wprowadzone ręcznie”', {
        action: note.status === 'CANCELLED' ? { label: 'Przywróć', onClick: () => restore.mutate(note.id) } : undefined,
      })
    },
    onError: showError,
  })
  const enter = useMutation({
    mutationFn: (id: string) => post(id, 'entered'),
    onSuccess: (note) => {
      save(note)
      void queryClient.invalidateQueries({ queryKey: transferNotesKey(storeId) })
      toast.success('Oznaczono jako wprowadzoną ręcznie', {
        description: 'Komputer sklepu nie wprowadzi tej MM.',
        action: { label: 'Cofnij', onClick: () => undoEntered.mutate(note.id) },
      })
    },
    onError: showError,
  })
  return {
    add,
    change,
    target,
    approve,
    /** Pytanie „To ta sama MM?”; renderuje je ten, kto wywołuje `approve`. */
    existingDialog: existing.dialog,
    retry,
    restore,
    cancel,
    correct,
    enter,
    undoEntered,
  }
}

export const transferFilePath = (storeId: string, id: string, format: 'pdf' | 'proto' | 'xlsx' | 'xml') =>
  `${transferNotesPath(storeId)}/${id}/export/${format}`

/** MM bez wskazanego sklepu nie da się utworzyć. */
export const needsTarget = (note: TransferNote) => note.kind !== 'REVERSAL' && !note.targetStoreId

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
