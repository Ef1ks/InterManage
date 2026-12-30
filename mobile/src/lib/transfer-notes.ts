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
  /** Szkic wycofania MM, której drugi sklep jeszcze nie przeliczył: tylko w całości. */
  withdrawal: boolean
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

export type MovementStatus =
  | 'WAITING'
  | 'WITHDRAWN'
  | 'COUNTED'
  | 'UNDERWAY'
  | 'RECOUNT'
  | 'RECEIVED'
  | 'DIFFERENCE'
  | 'UNISSUED'

/** Ilości puste = ukryte, bo ten sklep ma dopiero policzyć towar. `counted`: przyjęcie, które jeszcze trwa. */
export type MovementLine = {
  key: string
  ean: string | null
  name: string | null
  brand: string | null
  issued: number | null
  counted: number | null
  received: number | null
  difference: number | null
  /** WAITING: nikt jeszcze nie policzył tego towaru. */
  status: 'WAITING' | 'RECEIVED' | 'PARTIAL' | 'MISSING' | 'EXCESS' | 'UNISSUED'
}

/** MM między sklepami: co wydano i co przyjęto (`TransferMovement` w API). */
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
  /** Sprzed kontroli ilości: nie trzeba jej liczyć. */
  /** Sklep przyjmujący usunął czekającą MM z listy. */
  dismissal?: { by: string | null; at: string } | null
  legacy: boolean
  /** Poprawka albo korekta, której nie ma jeszcze w Mercalys. */
  correctionId: string | null
  issue: { status: 'WAITING' | 'RUNNING' | 'DONE' | 'FAILED'; failure: string | null } | null
  count: { by: string | null; at: string } | null
  dispute: { description: string; by: string | null; outcome: 'CONFIRMED' | 'CORRECTED' | null } | null
  explanation: { description: string; by: string | null } | null
  lines: MovementLine[]
}

type TransferBoard = { incoming: TransferMovement[]; outgoing: TransferMovement[] }

export const movementKey = ({ noteId, documentId, receiptId }: TransferMovement) =>
  noteId ?? documentId ?? receiptId ?? ''

/** Przychodzące i wydane MM ze stanem; przyjęcie i poprawki robi się na komputerze. */
export function useTransferBoard(storeId: string | undefined) {
  return useQuery({
    queryKey: [...key(storeId ?? ''), 'board'],
    queryFn: () => api<TransferBoard>(`${path(storeId ?? '')}/board`),
    enabled: !!storeId,
  })
}

/** MM do przeliczenia; `recount`: jeszcze raz, bo drugi sklep się nie zgadza (`reason`). */
export type CountTask = {
  noteId: string | null
  documentId: string | null
  number: string
  date: string
  fromStore: string
  lineCount: number
  recount: boolean
  reason: string | null
}

export type CountItem = {
  key: string
  ean: string | null
  name: string | null
  brand: string | null
  unit: string | null
  /** Wszystkie kody artykułu: szukanie i aparat. */
  codes: string[]
  /** Ilość na dokumencie. */
  issued: number
}

export type CountSheet = { task: CountTask; items: CountItem[] }

export type CountId = Pick<CountTask, 'noteId' | 'documentId'>

export type CountSubmit = {
  lines: { key: string; quantity: number | null; note?: string }[]
  extras: { code: string; quantity: number; note?: string }[]
}

export const countKey = ({ noteId, documentId }: CountId) => noteId ?? documentId ?? ''

export function useCountTasks(storeId: string | undefined, enabled = true) {
  return useQuery({
    queryKey: [...key(storeId ?? ''), 'counts'],
    queryFn: () => api<CountTask[]>(`${path(storeId ?? '')}/counts`),
    enabled: !!storeId && enabled,
  })
}

export function useCountSheet(storeId: string, id: CountId) {
  return useQuery({
    queryKey: [...key(storeId), 'counts', countKey(id)],
    queryFn: () =>
      api<CountSheet>(
        `${path(storeId)}/counts/sheet?${id.noteId ? `noteId=${id.noteId}` : `documentId=${id.documentId}`}`,
      ),
    staleTime: 0,
  })
}

/** Zatwierdzone ilości. `confirmed`: ponowne liczenie dało te same ilości. */
export function useSubmitCount(storeId: string, { noteId, documentId }: CountId) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (count: CountSubmit) =>
      api<{ receiptId: string; confirmed: boolean }>(`${path(storeId)}/counts`, {
        method: 'POST',
        json: { noteId, documentId, ...count },
      }),
    onError: (error) =>
      Alert.alert('Nie udało się zatwierdzić', error instanceof ApiError ? error.message : 'Spróbuj ponownie.'),
    onSettled: () => queryClient.invalidateQueries({ queryKey: key(storeId) }),
  })
}

type ExistingDocument = { id: string; number: string; date: string }

/** `documentId`: to ta sama MM, więc bez makra; `separate`: mimo takiego samego towaru to nowa. */
type ExistingDecision = { documentId?: string; separate?: boolean }

/** W Mercalys jest już dokument z tym samym towarem: bez pytania makro wprowadziłoby towar drugi raz. */
const askExisting = ({ id, number, date }: ExistingDocument) =>
  new Promise<ExistingDecision | null>((resolve) =>
    Alert.alert(
      'Ta MM wygląda na już wprowadzoną',
      `W Mercalys jest dokument ${number} z ${date.split('-').reverse().join('.')} z tym samym towarem i ilościami.`,
      [
        { text: 'Anuluj', style: 'cancel', onPress: () => resolve(null) },
        { text: 'To nowa MM', onPress: () => resolve({ separate: true }) },
        { text: 'To ta sama', onPress: () => resolve({ documentId: id }) },
      ],
      { cancelable: false },
    ),
  )

export const transferApi = {
  add: (storeId: string, id: string, code: string, quantity: number) =>
    api<TransferNote>(`${path(storeId)}/${id}/lines`, { method: 'POST', json: { items: [{ code, quantity }] } }),
  change: (storeId: string, id: string, lineId: string, change: LineChange) =>
    api<TransferNote>(`${path(storeId)}/${id}/lines/${lineId}`, { method: 'PUT', json: change }),
  target: (storeId: string, id: string, target: { orderId: string | null; storeId: string | null }) =>
    api<TransferNote>(`${path(storeId)}/${id}/target`, { method: 'PUT', json: target }),
  approve: async (storeId: string, id: string, copies: number) => {
    const send = (decision: ExistingDecision) =>
      api<TransferNote>(`${path(storeId)}/${id}/approve`, { method: 'POST', json: { copies, ...decision } })
    try {
      return await send({})
    } catch (error) {
      const found = error instanceof ApiError ? (error.problem.existing as ExistingDocument[] | undefined) : undefined
      if (!found?.length) throw error
      const decision = await askExisting(found[0])
      if (!decision) throw new ApiError('MM jeszcze nie powstała: sprawdź w Mercalys, czy to ta sama.', 409)
      return send(decision)
    }
  },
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
      void queryClient.invalidateQueries({ queryKey: [...key(storeId), 'board'] })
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
