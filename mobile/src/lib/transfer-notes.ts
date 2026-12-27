import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Alert } from 'react-native'

import { api, ApiError, readStored, writeStored } from './api'

// Typy i zasady jak w frontend/src/features/assistant/transfer-notes-api.ts.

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
  unit: string | null
  /** Zamówiono, przy wycofaniu ilość na MM przed zmianą, a przy przyjęciu ile z MM zostało do przyjęcia. */
  orderedQuantity: number | null
  quantity: number | null
  readName: string | null
  readNote: string | null
  /** Przyjęcie: artykuł sklepu, który wydał towar. */
  sourceItm8: string | null
  sourceEan: string | null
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
 * MM z asystenta. `ISSUE`: wydanie do sklepu `target…`; `RECEIPT`: przyjęcie od sklepu `target…`, `source…` to jego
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
  sourceNoteId: string | null
  sourceDocumentId: string | null
  sourceNumber: string | null
  documentNumber: string | null
  warnings: string[]
  lines: TransferNoteLine[]
  queuePosition: number | null
  approvedAt: string | null
}

export type AssistantTransferNotes = { notes: TransferNote[]; list: boolean }

export type TransferSourceLine = {
  itm8: string
  ean: string | null
  name: string | null
  unit: string | null
  quantity: number
}

export type TransferSource = {
  noteId: string | null
  documentId: string | null
  number: string
  date: string
  targetName: string | null
  lineCount: number
  lines: TransferSourceLine[]
}

type TransferTargets = { orders: TransferOrder[]; stores: { id: string; number: string; name: string }[] }

export type LineChange = { code?: string; quantity?: number; removed?: boolean }
export type TransferFile = 'pdf' | 'xml' | 'xlsx' | 'proto'

const ACTIVE_REFRESH_MS = 5_000

const path = (storeId: string) => `/stores/${storeId}/transfer-notes`
const key = (storeId: string) => ['stores', storeId, 'transfer-notes'] as const
const noteKey = (storeId: string, id: string) => [...key(storeId), 'note', id] as const

/** Komputer sklepu jeszcze pracuje nad MM. */
export const transferNoteWorking = (note: TransferNote) => note.status === 'WAITING' || note.status === 'RUNNING'

export function useTransferNote(storeId: string, id: string) {
  return useQuery({
    queryKey: noteKey(storeId, id),
    queryFn: () => api<TransferNote>(`${path(storeId)}/${id}`),
    // Szkic mógł się zmienić z rozmowy albo z przeglądarki.
    staleTime: 0,
    refetchInterval: (query) => (query.state.data && transferNoteWorking(query.state.data) ? ACTIVE_REFRESH_MS : false),
  })
}

export function useTransferTargets(storeId: string) {
  return useQuery({
    queryKey: [...key(storeId), 'targets'],
    queryFn: () => api<TransferTargets>(`${path(storeId)}/targets`),
  })
}

export function useTransferSources(storeId: string) {
  return useQuery({
    queryKey: [...key(storeId), 'sources'],
    queryFn: () => api<TransferSource[]>(`${path(storeId)}/sources`),
    staleTime: 0,
  })
}

export const sourceKey = (source: Pick<TransferSource, 'noteId' | 'documentId'>) =>
  source.noteId ? `noteId=${source.noteId}` : `documentId=${source.documentId}`

export function useTransferSource(storeId: string, source: TransferSource) {
  const query = sourceKey(source)
  return useQuery({
    queryKey: [...key(storeId), 'sources', query],
    queryFn: () => api<TransferSource>(`${path(storeId)}/sources/details?${query}`),
    staleTime: 0,
  })
}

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

type IncomingNotes = { waiting: TransferMovement[]; underway: TransferMovement[]; received: TransferMovement[] }

/** Jedno id w adresie: MM z aplikacji, dokument z raportu albo samo przyjęcie. */
export const movementQuery = ({ noteId, documentId, receiptId }: TransferMovement) =>
  noteId ? `noteId=${noteId}` : documentId ? `documentId=${documentId}` : `receiptId=${receiptId}`

const movementBody = ({ noteId, documentId, receiptId }: TransferMovement) =>
  noteId ? { noteId } : documentId ? { documentId } : { receiptId }

/** Coś się nie zgadza i nikt tego nie wyjaśnił. */
export const isUnresolved = (movement: TransferMovement) =>
  !movement.explanation && (movement.status === 'DIFFERENCE' || movement.status === 'UNISSUED')

/** Ile pozycji z MM sklep może jeszcze przyjąć. */
export const leftToReceive = (movement: TransferMovement) =>
  movement.status === 'UNISSUED' ? 0 : movement.lines.filter((line) => line.issued > line.received).length

export function useIncomingNotes(storeId: string | undefined, enabled = true) {
  return useQuery({
    queryKey: [...key(storeId ?? ''), 'incoming'],
    queryFn: () => api<IncomingNotes>(`${path(storeId ?? '')}/incoming`),
    enabled: !!storeId && enabled,
  })
}

export function useTransferReport(storeId: string, from: string, to: string, enabled: boolean) {
  return useQuery({
    queryKey: [...key(storeId), 'report', from, to],
    queryFn: () => api<TransferMovement[]>(`${path(storeId)}/report?from=${from}&to=${to}`),
    enabled,
  })
}

/** „Przyjmij MM” i wyjaśnianie różnic; po każdej zmianie listy MM odświeżają się same. */
export function useMovementActions(storeId: string) {
  const queryClient = useQueryClient()
  const options = {
    onError: (error: Error) =>
      Alert.alert('Nie udało się', error instanceof ApiError ? error.message : 'Spróbuj ponownie.'),
    onSettled: () => queryClient.invalidateQueries({ queryKey: key(storeId) }),
  }
  const receive = useMutation({
    mutationFn: (movement: TransferMovement) =>
      api<TransferNote>(`${path(storeId)}/receipts`, { method: 'POST', json: movementBody(movement) }),
    ...options,
  })
  /** Szkic poprawy: na MM zostaje tyle, ile drugi sklep przyjął. */
  const correct = useMutation({
    mutationFn: ({ noteId, documentId, lines }: TransferMovement) =>
      transferApi.correct(storeId, {
        noteId,
        documentId: noteId ? null : documentId,
        lines: lines
          .filter((line) => line.issued > 0 && line.received !== line.issued)
          .map((line) => ({ itm8: line.itm8, quantity: line.received })),
      }),
    ...options,
  })
  const explain = useMutation({
    mutationFn: ({ movement, description }: { movement: TransferMovement; description: string }) =>
      api<TransferMovement>(`${path(storeId)}/explanations`, {
        method: 'POST',
        json: { ...movementBody(movement), description },
      }),
    ...options,
  })
  const unexplain = useMutation({
    mutationFn: (movement: TransferMovement) =>
      api<TransferMovement>(`${path(storeId)}/explanations?${movementQuery(movement)}`, { method: 'DELETE' }),
    ...options,
  })
  return { receive, correct, explain, unexplain }
}

export const transferApi = {
  add: (storeId: string, id: string, code: string, quantity: number) =>
    api<TransferNote>(`${path(storeId)}/${id}/lines`, { method: 'POST', json: { items: [{ code, quantity }] } }),
  change: (storeId: string, id: string, lineId: string, change: LineChange) =>
    api<TransferNote>(`${path(storeId)}/${id}/lines/${lineId}`, { method: 'PUT', json: change }),
  target: (storeId: string, id: string, target: { orderId: string | null; storeId: string | null }) =>
    api<TransferNote>(`${path(storeId)}/${id}/target`, { method: 'PUT', json: target }),
  approve: (storeId: string, id: string, copies: number) =>
    api<TransferNote>(`${path(storeId)}/${id}/approve`, { method: 'POST', json: { copies } }),
  step: (storeId: string, id: string, step: 'retry' | 'restore' | 'cancel') =>
    api<TransferNote>(`${path(storeId)}/${id}/${step}`, { method: 'POST' }),
  correct: (
    storeId: string,
    correction: {
      noteId: string | null
      documentId: string | null
      lines: { itm8: string; quantity: number }[]
    },
  ) => api<TransferNote>(`${path(storeId)}/corrections`, { method: 'POST', json: correction }),
}

export const transferFilePath = (storeId: string, id: string, format: TransferFile) =>
  `${path(storeId)}/${id}/export/${format}`

/**
 * Zmiana MM: żądania idą po kolei (każde oddaje całą MM, więc starsza odpowiedź nie nadpisze nowszej), a błąd
 * pokazuje okienko. Rozmowa odświeża się po każdej zmianie, bo kafelek przy odpowiedzi ma ten sam stan.
 */
export function useTransferChange(storeId: string) {
  const queryClient = useQueryClient()
  const { mutateAsync, isPending } = useMutation({
    scope: { id: `transfer-notes-${storeId}` },
    mutationFn: (action: () => Promise<TransferNote>) => action(),
    onSuccess: (note) => queryClient.setQueryData(noteKey(storeId, note.id), note),
    onError: (error) => {
      Alert.alert('Nie udało się', error instanceof ApiError ? error.message : 'Spróbuj ponownie.')
      // Ktoś mógł w tym czasie utworzyć albo zmienić tę MM.
      void queryClient.invalidateQueries({ queryKey: [...key(storeId), 'note'] })
    },
    onSettled: () => {
      void queryClient.invalidateQueries({ queryKey: ['stores', storeId, 'assistant', 'conversations'] })
      void queryClient.invalidateQueries({ queryKey: [...key(storeId), 'incoming'] })
      void queryClient.invalidateQueries({ queryKey: [...key(storeId), 'report'] })
    },
  })
  /** MM po zmianie albo `null` przy błędzie (już pokazanym). */
  const run = (action: () => Promise<TransferNote>) => mutateAsync(action).catch(() => null)
  return { run, isPending }
}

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

/** „MM dla 09575 Sklep”, „Przyjęcie MM od 09575 Sklep” albo „Zmiana MM0001…”. */
export function transferTitle(note: TransferNote) {
  if (note.kind === 'REVERSAL') return `Zmiana ${note.sourceNumber ?? 'MM'}`
  if (note.kind === 'RECEIPT') {
    return note.targetName ? `Przyjęcie MM od ${note.targetName}` : 'Przyjęcie MM, sklep do wybrania'
  }
  return note.targetName ? `MM dla ${note.targetName}` : 'MM, sklep do wybrania'
}

export function positions(count: number) {
  const tens = count % 100
  const ones = count % 10
  if (count === 1) return '1 pozycja'
  return ones >= 2 && ones <= 4 && (tens < 12 || tens > 14) ? `${count} pozycje` : `${count} pozycji`
}

/** Ilość do pola: przecinek, bez odstępów. */
export const quantityText = (value: number) => String(value).replace('.', ',')

/** Ilość z pola: przecinek albo kropka, najwyżej 3 miejsca; `null` = nie liczba. */
export function parseQuantity(text: string, signed = false): number | null {
  const plain = text.trim().replace('−', '-').replace(',', '.')
  return (signed ? /^-?\d{1,5}(\.\d{1,3})?$/ : /^\d{1,5}(\.\d{1,3})?$/).test(plain) ? Number(plain) : null
}

const COPIES_KEY = 'intermanage.protocol-copies'

/** Liczba kopii wydruku, zapamiętana w telefonie; bez wyboru drukujemy jedną. */
export async function readCopies() {
  const saved = await readStored(COPIES_KEY)
  return saved !== null && /^[0-3]$/.test(saved) ? Number(saved) : 1
}

export const writeCopies = (copies: number) => writeStored(COPIES_KEY, String(copies))
