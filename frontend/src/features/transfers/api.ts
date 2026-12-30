import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { toast } from 'sonner'

import { type TransferNote, transferNotesKey, transferNotesPath } from '@/features/assistant/transfer-notes-api'
import type { DateRange } from '@/features/sales/periods'
import { ApiError, api } from '@/lib/api'
import { BACKGROUND, BACKGROUND_STALE, minutes } from '@/lib/poll'

import { quantityDifference } from './quantity'
import { type ExistingDecision, useExistingNote } from './use-existing-note'

/**
 * WAITING: magazynier jeszcze nie przeliczył; COUNTED: przeliczona, czeka na „Przyjmij MM” na komputerze; UNDERWAY:
 * przyjęcie na komputerze sklepu; RECOUNT: liczona jeszcze raz; RECEIVED i DIFFERENCE: zakończona; UNISSUED: przyjęta
 * bez wydania, czeka na parę albo korektę.
 */
export type MovementStatus =
  'WAITING' | 'WITHDRAWN' | 'COUNTED' | 'UNDERWAY' | 'RECOUNT' | 'RECEIVED' | 'DIFFERENCE' | 'UNISSUED'
export type MovementLineStatus = 'WAITING' | 'RECEIVED' | 'PARTIAL' | 'MISSING' | 'EXCESS' | 'UNISSUED'

export type MovementLine = {
  key: string
  itm8: string
  ean: string | null
  name: string | null
  brand: string | null
  unit: string | null
  issued: number | null
  /** Ile policzono w przyjęciu, które czeka na komputer albo na makro. */
  counted: number | null
  received: number | null
  difference: number | null
  status: MovementLineStatus
}

/** MM między sklepami: co wydano i co przyjęto. Bez wydania (`UNISSUED`) jest tylko `receiptId`. */
export type TransferMovement = {
  noteId: string | null
  documentId: string | null
  receiptId: string | null
  /** Wpis dla sklepu przyjmującego z raportu dokumentów. */
  transferId: string | null
  number: string
  date: string
  fromStoreId: string
  fromStore: string
  toStoreId: string
  toStore: string
  status: MovementStatus
  /** Od kiedy MM jest w tym stanie. */
  since: string | null
  /** Makro wydania; puste, gdy MM powstała prosto w Mercalys. */
  issue: {
    status: 'WAITING' | 'RUNNING' | 'DONE' | 'FAILED'
    failure: string | null
    by: string | null
    manual: boolean
  } | null
  count: { receiptId: string; byId: string | null; by: string | null; at: string } | null
  /** „Nie zgadzam się”; `outcome` puste = czeka na ponowne liczenie. */
  dispute: {
    id: string
    storeId: string
    description: string
    by: string | null
    at: string
    outcome: 'CONFIRMED' | 'CORRECTED' | null
    resolvedBy: string | null
    resolvedAt: string | null
  } | null
  /** `manual`: potwierdzone bez makra („Wprowadzone ręcznie”), `note`: opis zamiast dokumentu. */
  receipts: {
    id: string | null
    number: string | null
    date: string
    by: string | null
    countedBy: string | null
    manual: boolean
    note: string | null
    /** „To ta MM”: kto i kiedy połączył przyjęcie z wydaniem. */
    linkedBy: string | null
    linkedAt: string | null
  }[]
  /** Poprawki sklepu wydającego (minus wraca na jego stan); na listach puste. */
  corrections: {
    id: string
    number: string
    by: string | null
    at: string
    entered: boolean
    lines: { name: string | null; unit: string | null; quantity: number }[]
  }[]
  openReceiptId: string | null
  /** Poprawka sklepu wydającego, której nie ma jeszcze w Mercalys. */
  correctionId: string | null
  /** Przyjęta w Mercalys bez przeliczenia w aplikacji. */
  outside: boolean
  /** Czeka, ale jest sprzed kontroli ilości: nie trzeba jej liczyć, zamyka ją kierownik. */
  legacy: boolean
  explanation: { id: string; description: string; by: string | null; at: string } | null
  /** Sklep przyjmujący usunął czekającą MM z listy. */
  dismissal: { by: string | null; at: string } | null
  lines: MovementLine[]
}

export type TransferBoard = { incoming: TransferMovement[]; outgoing: TransferMovement[]; drafts: TransferNote[] }

export type TransferCounts = {
  toCount: number
  toEnter: number
  differences: number
  drafts: number
  unassigned: number
  /** Przyjęcia bez wydania, u przyjmującego i u wydającego. */
  unpaired: number
  /** Przyjęcia z Mercalys bez wskazanego sklepu. */
  unassignedReceipts: number
}

export type MovementId = Pick<TransferMovement, 'noteId' | 'documentId' | 'receiptId'>

/** Jedno id w adresie: MM z aplikacji, dokument z raportu albo samo przyjęcie. */
export const movementQuery = ({ noteId, documentId, receiptId }: MovementId) =>
  noteId ? `noteId=${noteId}` : documentId ? `documentId=${documentId}` : `receiptId=${receiptId}`

const movementBody = ({ noteId, documentId, receiptId }: MovementId) =>
  noteId ? { noteId } : documentId ? { documentId } : { receiptId }

/** Coś się nie zgadza. Różnicę można wyjaśnić, przyjęcie bez wydania zamyka tylko para albo korekta. */
export const isUnresolved = (movement: TransferMovement) =>
  movement.status === 'UNISSUED' || (movement.status === 'DIFFERENCE' && !movement.explanation)

/** Przyjęcie bez wydania, z którym nikt jeszcze nic nie zrobił. */
export const needsPair = (movement: TransferMovement) => movement.status === 'UNISSUED' && !movement.correctionId

/** MM bez przyjęcia w Mercalys: może jej szukać przyjęcie bez wydania. */
export const awaitsReceipt = (movement: TransferMovement) =>
  (movement.status === 'WAITING' || movement.status === 'COUNTED') && movement.receipts.length === 0

/** Różnica, którą sklep wydający ma wprowadzić u siebie. */
export const needsCorrection = (movement: TransferMovement) =>
  movement.status === 'DIFFERENCE' && !movement.explanation && !movement.correctionId

/** Ilość, która jest albo będzie przyjęta: z przyjęcia w toku, a po nim z Mercalys. */
export const arrived = (line: MovementLine) => line.counted ?? line.received

/** Różnica do pokazania; towar, którego nikt jeszcze nie policzył, nie jest różnicą. */
export function lineDifference(line: MovementLine) {
  if (line.issued === null || line.received === null) return null
  if (line.counted !== null) return quantityDifference(line.counted, line.issued)
  return line.status === 'WAITING' ? null : line.difference
}

const showError = (error: Error) =>
  toast.error(error instanceof ApiError ? error.message : 'Nie udało się zapisać zmiany')

export function useTransferBoard(storeId: string) {
  return useQuery({
    queryKey: [...transferNotesKey(storeId), 'board'],
    queryFn: () => api<TransferBoard>(`${transferNotesPath(storeId)}/board`),
  })
}

/** Liczniki w menu i na Pulpicie. Zmiana daje zdarzenie z serwera, odpytywanie jest tylko na wszelki wypadek. */
export function useTransferCounts(storeId: string, enabled: boolean) {
  return useQuery({
    queryKey: [...transferNotesKey(storeId), 'board', 'counts'],
    queryFn: () => api<TransferCounts>(`${transferNotesPath(storeId)}/board/counts`),
    enabled,
    refetchInterval: minutes(10),
    staleTime: BACKGROUND_STALE,
    meta: BACKGROUND,
  })
}

export function useTransferMovement(storeId: string, id: MovementId) {
  const query = movementQuery(id)
  return useQuery({
    queryKey: [...transferNotesKey(storeId), 'movement', query],
    queryFn: () => api<TransferMovement>(`${transferNotesPath(storeId)}/movement?${query}`),
  })
}

export function useTransferReport(storeId: string, range: DateRange, enabled: boolean) {
  return useQuery({
    queryKey: [...transferNotesKey(storeId), 'report', range],
    // `allStatuses`: bez niego serwer odpowiada jak starym telefonom, które nie znają części stanów MM.
    queryFn: () =>
      api<TransferMovement[]>(
        `${transferNotesPath(storeId)}/report?from=${range.from}&to=${range.to}&allStatuses=true`,
      ),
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

// --- wydanie ---

export type IssueRequest = {
  storeId?: string
  orderId?: string
  copies: number
  lines: { code: string; quantity: number }[]
  /** Ilości wszystkich pozycji zamówienia; 0 = nie pojechała. */
  orderItems?: { id: string; quantity: number }[]
  /** Kolejna MM do zamówienia, które już jedną ma. */
  again?: boolean
} & ExistingDecision

/** Gotowa MM dla wskazanego sklepu: pliki, makro i od razu do przeliczenia w drugim sklepie. */
export function useIssueTransfer(storeId: string) {
  const { send, dialog } = useExistingNote()
  const issue = useMutation({
    mutationFn: (json: IssueRequest) =>
      send((decision) =>
        api<TransferNote>(`${transferNotesPath(storeId)}/issue`, { method: 'POST', json: { ...json, ...decision } }),
      ),
  })
  return { issue, dialog }
}

// --- przyjęcie bez wydania ---

/** `common`: ile artykułów jest po obu stronach, `same`: zgadza się cały towar. Numer i data są z szukanej strony. */
export type TransferPair = {
  receiptId: string
  noteId: string | null
  documentId: string | null
  number: string
  date: string
  positions: number
  common: number
  same: boolean
}

export function useTransferPairs(storeId: string, movement: MovementId, enabled = true) {
  const query = movementQuery(movement)
  return useQuery({
    queryKey: [...transferNotesKey(storeId), 'pairs', query],
    queryFn: () => api<TransferPair[]>(`${transferNotesPath(storeId)}/pairs?${query}`),
    enabled,
  })
}

/** „To ta MM”, brakujące wydanie i korekta przyjęcia. */
export function usePairActions(storeId: string) {
  const queryClient = useQueryClient()
  const path = `${transferNotesPath(storeId)}/pairs`
  const refresh = () => void queryClient.invalidateQueries({ queryKey: transferNotesKey(storeId) })
  const unlink = useMutation({
    mutationFn: (receiptId: string) => api<TransferMovement>(`${path}/${receiptId}`, { method: 'DELETE' }),
    onSuccess: () => {
      refresh()
      toast.success('Połączenie cofnięte', { description: 'Przyjęcie znowu czeka na swoją MM.' })
    },
    onError: showError,
  })
  const link = useMutation({
    mutationFn: ({ receiptId, noteId, documentId }: TransferPair) =>
      api<TransferMovement>(path, { method: 'POST', json: { receiptId, noteId, documentId } }),
    onSuccess: ({ status, fromStore }, { receiptId }) => {
      refresh()
      toast.success('Połączono przyjęcie z wydaniem', {
        description:
          status === 'DIFFERENCE'
            ? `Ilości się różnią, więc ${fromStore} ma różnicę do wprowadzenia.`
            : 'Do Mercalys nic nie weszło.',
        action: { label: 'Cofnij', onClick: () => unlink.mutate(receiptId) },
      })
    },
  })
  const draft = (action: 'issue' | 'correction') => (receiptId: string) =>
    api<TransferNote>(`${path}/${receiptId}/${action}`, { method: 'POST' })
  const issue = useMutation({ mutationFn: draft('issue'), onError: showError })
  const correct = useMutation({ mutationFn: draft('correction'), onError: showError })
  return { link, unlink, issue, correct }
}

// --- wystawione prosto w Mercalys ---

export type IssuedDocument = {
  id: string
  number: string
  date: string
  lines: { itm8: string; ean: string | null; name: string | null; unit: string | null; quantity: number }[]
  /** Jedyny sklep firmy, który ma drugą stronę z tym samym towarem (`suggestedNumber`). */
  suggestedStoreId: string | null
  suggestedStore: string | null
  suggestedNumber: string | null
  dismissedBy: string | null
  /** Opis ruchu wewnątrz sklepu. */
  dismissedNote: string | null
  /** Przyjęcie, a nie wydanie. */
  receipt: boolean
}

export function useUnassignedTransfers(storeId: string) {
  return useQuery({
    queryKey: [...transferNotesKey(storeId), 'unassigned'],
    queryFn: () =>
      api<{ documents: IssuedDocument[]; receipts: IssuedDocument[]; dismissed: IssuedDocument[] }>(
        `${transferNotesPath(storeId)}/unassigned`,
      ),
  })
}

export function useUnassignedActions(storeId: string) {
  const queryClient = useQueryClient()
  const path = (id: string, action: 'store' | 'sender' | 'dismissal') =>
    `${transferNotesPath(storeId)}/unassigned/${id}/${action}`
  const refresh = () => queryClient.invalidateQueries({ queryKey: transferNotesKey(storeId) })
  const unassign = useMutation({
    mutationFn: (id: string) => api<void>(path(id, 'store'), { method: 'DELETE' }),
    onSuccess: () => {
      void refresh()
      toast.success('Cofnięto wybór sklepu')
    },
    onError: showError,
  })
  const unassignSender = useMutation({
    mutationFn: (id: string) => api<void>(path(id, 'sender'), { method: 'DELETE' }),
    onSuccess: () => {
      void refresh()
      toast.success('Cofnięto wybór sklepu')
    },
    onError: showError,
  })
  const assign = useMutation({
    mutationFn: ({ id, receipt, storeId: target }: { id: string; receipt: boolean; storeId: string; name: string }) =>
      api<void>(path(id, receipt ? 'sender' : 'store'), { method: 'POST', json: { storeId: target } }),
    onSuccess: (_, { id, receipt, name }) => {
      void refresh()
      toast.success(`Przekazano do ${name}`, {
        description: receipt ? 'Sklep ma wskazać swoją MM albo ją utworzyć.' : 'Sklep dostał MM do przeliczenia.',
        action: { label: 'Cofnij', onClick: () => (receipt ? unassignSender : unassign).mutate(id) },
      })
    },
    onError: showError,
  })
  const restore = useMutation({
    mutationFn: (id: string) => api<void>(path(id, 'dismissal'), { method: 'DELETE' }),
    onSuccess: refresh,
    onError: showError,
  })
  const dismiss = useMutation({
    mutationFn: ({ id, description }: { id: string; description: string }) =>
      api<void>(path(id, 'dismissal'), { method: 'POST', json: { description } }),
    onSuccess: (_, { id }) => {
      void refresh()
      toast.success('Zamknięto jako ruch wewnątrz sklepu', {
        action: { label: 'Przywróć', onClick: () => restore.mutate(id) },
      })
    },
  })
  return { assign, unassign, dismiss, restore }
}

// --- przyjęte wcześniej w Mercalys ---

/** `common`: ile artykułów z MM jest na dokumencie, `same`: zgadzają się wszystkie artykuły i ilości. */
export type ReceiptDocument = {
  id: string
  number: string
  date: string
  positions: number
  common: number
  same: boolean
}

export function useReceiptDocuments(storeId: string, movement: MovementId) {
  const query = movementQuery(movement)
  return useQuery({
    queryKey: [...transferNotesKey(storeId), 'confirmations', query],
    queryFn: () => api<ReceiptDocument[]>(`${transferNotesPath(storeId)}/confirmations/documents?${query}`),
  })
}

export function useConfirmReceipt(storeId: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: ({
      movement,
      ...json
    }: {
      movement: MovementId
      receiptDocumentId: string | null
      description: string | null
    }) =>
      api<TransferMovement>(`${transferNotesPath(storeId)}/confirmations`, {
        method: 'POST',
        json: { ...movementBody(movement), ...json },
      }),
    onSuccess: () => void queryClient.invalidateQueries({ queryKey: transferNotesKey(storeId) }),
  })
}

/** „Usuń z listy”: MM, której ten sklep nie musi już liczyć. */
export function useDismissTransfer(storeId: string) {
  const queryClient = useQueryClient()
  const path = `${transferNotesPath(storeId)}/dismissals`
  const refresh = () => void queryClient.invalidateQueries({ queryKey: transferNotesKey(storeId) })
  const restore = useMutation({
    mutationFn: (movement: TransferMovement) =>
      api<TransferMovement>(`${path}?${movementQuery(movement)}`, { method: 'DELETE' }),
    onSuccess: () => {
      refresh()
      toast.success('MM wróciła na listę')
    },
    onError: showError,
  })
  const dismiss = useMutation({
    mutationFn: (movement: TransferMovement) =>
      api<TransferMovement>(path, { method: 'POST', json: movementBody(movement) }),
    onSuccess: (_, movement) => {
      refresh()
      toast.success('MM usunięta z listy', {
        description: 'W Mercalys nic się nie zmieniło.',
        action: { label: 'Przywróć', onClick: () => restore.mutate(movement) },
      })
    },
    onError: showError,
  })
  return { dismiss, restore }
}

// --- „Przyjęcie MM” ---

export type CountTask = {
  noteId: string | null
  documentId: string | null
  number: string
  date: string
  fromStore: string
  lineCount: number
  recount: boolean
  /** Dlaczego trzeba przeliczyć jeszcze raz. */
  reason: string | null
}

/** `codes`: wszystkie kody towaru w sklepie wydającym, żeby skan znalazł pozycję. */
export type CountItem = {
  key: string
  ean: string | null
  name: string | null
  brand: string | null
  unit: string | null
  codes: string[]
  /** Ilość na dokumencie. */
  issued: number
}

export type CountSheet = { task: CountTask; items: CountItem[] }

export function useCountSheet(storeId: string, id: MovementId) {
  const query = movementQuery(id)
  return useQuery({
    queryKey: [...transferNotesKey(storeId), 'counts', query],
    queryFn: () => api<CountSheet>(`${transferNotesPath(storeId)}/counts/sheet?${query}`),
    // Lista pod palcami liczącego nie przeładowuje się sama; o zmianie MM powie zapis.
    refetchOnWindowFocus: false,
  })
}

export type CountRequest = {
  lines: { key: string; quantity: number | null; note?: string }[]
  extras: { code: string; quantity: number; note?: string }[]
}

export function useSubmitCount(storeId: string, id: MovementId) {
  return useMutation({
    mutationFn: (request: CountRequest) =>
      api<{ receiptId: string | null; confirmed: boolean }>(`${transferNotesPath(storeId)}/counts`, {
        method: 'POST',
        json: { ...movementBody(id), ...request },
      }),
  })
}

// --- różnice ---

/** „Wprowadź poprawki”: szkic MM z samymi różnicami; drugie kliknięcie otwiera ten sam. */
export function useOpenDifferences(storeId: string) {
  return useMutation({
    mutationFn: (movement: MovementId) =>
      api<TransferNote>(`${transferNotesPath(storeId)}/differences`, { method: 'POST', json: movementBody(movement) }),
    onError: showError,
  })
}

/** „Nie zgadzam się”: drugi sklep liczy towar jeszcze raz. */
export function useDisputeTransfer(storeId: string) {
  return useMutation({
    mutationFn: ({ movement, description }: { movement: MovementId; description: string }) =>
      api<TransferMovement>(`${transferNotesPath(storeId)}/disputes`, {
        method: 'POST',
        json: { ...movementBody(movement), description },
      }),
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
