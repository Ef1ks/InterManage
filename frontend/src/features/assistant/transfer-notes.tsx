import { useState } from 'react'
import {
  ArrowDownLeftIcon,
  ArrowUpRightIcon,
  CircleAlertIcon,
  CircleCheckIcon,
  ClockIcon,
  DownloadIcon,
  FilePenIcon,
  LoaderCircleIcon,
  type LucideIcon,
  PanelRightOpenIcon,
  PrinterIcon,
  Undo2Icon,
} from 'lucide-react'
import { toast } from 'sonner'

import { SegmentedField } from '@/components/form/segmented-field'
import { Button } from '@/components/ui/button'
import { ApiError, downloadFile, printFile } from '@/lib/api'
import { cn } from '@/lib/utils'

import { QuestionPanel } from './question-panel'
import {
  type AssistantTransferNotes,
  needsTarget,
  openIssues,
  transferFilePath,
  type TransferNote,
  useCanEditTransferNotes,
  useTransferNoteActions,
} from './transfer-notes-api'

/** Wartość `?mm=` dla listy MM do wycofania; inaczej id MM. */
export const TRANSFER_LIST = 'lista'

const TONES = {
  draft: 'bg-violet-200 text-violet-950 dark:bg-violet-900/70 dark:text-violet-100',
  waiting: 'bg-amber-200 text-amber-950 dark:bg-amber-900/70 dark:text-amber-100',
  working: 'bg-sky-200 text-sky-950 dark:bg-sky-900/70 dark:text-sky-100',
  failed: 'bg-red-200 text-red-950 dark:bg-red-900/70 dark:text-red-100',
  done: 'bg-emerald-200 text-emerald-950 dark:bg-emerald-900/70 dark:text-emerald-100',
}

function statusOf(note: TransferNote): { tone: keyof typeof TONES; icon: LucideIcon; label: string } {
  switch (note.status) {
    case 'DRAFT':
      return { tone: 'draft', icon: FilePenIcon, label: 'Szkic' }
    case 'DONE':
      return {
        tone: 'done',
        icon: CircleCheckIcon,
        label: note.kind === 'RECEIPT' ? 'Przyjęta w Mercalys' : 'MM jest w Mercalys',
      }
    case 'FAILED':
      return { tone: 'failed', icon: CircleAlertIcon, label: 'Makro stanęło' }
    case 'CANCELLED':
      return { tone: 'waiting', icon: CircleAlertIcon, label: note.approvedAt ? 'Anulowana' : 'Odrzucona' }
    case 'RUNNING':
      return {
        tone: 'working',
        icon: LoaderCircleIcon,
        label: note.kind === 'RECEIPT' ? 'Komputer sklepu przyjmuje MM' : 'Komputer sklepu tworzy MM',
      }
    default:
      return {
        tone: 'waiting',
        icon: ClockIcon,
        label:
          note.queuePosition && note.queuePosition > 1
            ? `Czeka na komputer (${note.queuePosition}. w kolejce)`
            : 'Czeka na komputer',
      }
  }
}

export function TransferNoteStatus({ note }: { note: TransferNote }) {
  const { tone, icon: Icon, label } = statusOf(note)
  return (
    <span
      role="status"
      className={cn(
        'inline-flex shrink-0 items-center gap-1 rounded-full px-2.5 py-1 text-xs font-medium whitespace-nowrap',
        TONES[tone],
      )}
    >
      <Icon aria-hidden className={cn('size-3.5', tone === 'working' && 'animate-spin')} />
      {label}
    </span>
  )
}

/** „MM dla 09575 Sklep”, „Przyjęcie MM od 09575 Sklep” albo „Zmiana MM0001…”. */
export function transferTitle(note: TransferNote) {
  if (note.kind === 'REVERSAL') return `Zmiana ${note.sourceNumber ?? 'MM'}`
  if (note.kind === 'RECEIPT') {
    return note.targetName ? `Przyjęcie MM od ${note.targetName}` : 'Przyjęcie MM, sklep do wybrania'
  }
  return note.targetName ? `MM dla ${note.targetName}` : 'MM, sklep do wybrania'
}

/** Kierunek dużymi literami: pomyłka zmieniłaby stan w złą stronę. */
export function TransferDirection({ note }: { note: TransferNote }) {
  if (note.kind === 'REVERSAL') return null
  const received = note.kind === 'RECEIPT'
  const Icon = received ? ArrowDownLeftIcon : ArrowUpRightIcon
  return (
    <span
      className={cn(
        'flex items-center gap-2 rounded-lg px-3 py-2 text-base font-semibold',
        received
          ? 'bg-emerald-200 text-emerald-950 dark:bg-emerald-900/70 dark:text-emerald-100'
          : 'bg-sky-200 text-sky-950 dark:bg-sky-900/70 dark:text-sky-100',
      )}
    >
      <Icon aria-hidden className="size-5 shrink-0" />
      <span className="min-w-0 wrap-anywhere">
        {received ? 'PRZYJĘCIE od' : 'WYDANIE do'} {note.targetName ?? 'sklepu do wybrania'}
        <span className="block text-sm font-normal">
          {received ? 'Towar wchodzi na stan tego sklepu.' : 'Towar schodzi ze stanu tego sklepu.'}
        </span>
      </span>
    </span>
  )
}

export const positions = (count: number) => {
  const tens = count % 100
  const ones = count % 10
  if (count === 1) return '1 pozycja'
  return ones >= 2 && ones <= 4 && (tens < 12 || tens > 14) ? `${count} pozycje` : `${count} pozycji`
}

export type Copies = '0' | '1' | '2' | '3'
/** Wspólne z oknem protokołów we Wprowadzaniu danych. */
const COPIES_KEY = 'intermanage.protocolCopies'
const COPIES: { value: Copies; label: string }[] = [
  { value: '0', label: 'Bez wydruku' },
  { value: '1', label: '1 kopia' },
  { value: '2', label: '2 kopie' },
  { value: '3', label: '3 kopie' },
]

/** Liczba kopii wydruku, zapamiętana w przeglądarce; bez wyboru drukujemy jedną. */
export function useTransferCopies() {
  const [copies, setCopies] = useState<Copies>(
    () => COPIES.find(({ value }) => value === localStorage.getItem(COPIES_KEY))?.value ?? '1',
  )
  const choose = (value: Copies) => {
    localStorage.setItem(COPIES_KEY, value)
    setCopies(value)
  }
  return [copies, choose] as const
}

export function CopiesField({ value, onChange }: { value: Copies; onChange: (value: Copies) => void }) {
  return <SegmentedField label="Wydruk MM" options={COPIES} value={value} onChange={onChange} />
}

/** Pytanie nad polem tekstu: czy coś jeszcze ma być na MM, a jeśli nie, jej utworzenie. */
export function TransferNoteQuestion({
  storeId,
  note,
  onDecline,
  onOpen,
  onAddMore,
}: {
  storeId: string
  note: TransferNote
  onDecline: () => void
  onOpen: () => void
  /** Pole tekstu czeka na EAN-y z ilościami. */
  onAddMore: () => void
}) {
  const canEdit = useCanEditTransferNotes(note.kind)
  const { approve } = useTransferNoteActions(storeId)
  const [copies, setCopies] = useTransferCopies()
  const { unknown, doubtful, empty, ready } = openIssues(note)
  const reversal = note.kind === 'REVERSAL'
  const receipt = note.kind === 'RECEIPT'
  const noTarget = needsTarget(note)
  const blocked = unknown.length > 0 || noTarget

  const todo = [
    noTarget && 'wybór sklepu',
    unknown.length > 0 && `${positions(unknown.length)} do wyboru artykułu`,
    doubtful.length > 0 && `${positions(doubtful.length)} do sprawdzenia z kartką`,
    empty.length > 0 && `${positions(empty.length)} bez ilości (nie trafi na MM)`,
  ].filter(Boolean)

  return (
    <QuestionPanel
      title={
        blocked
          ? noTarget
            ? 'MM: najpierw wybierz sklep'
            : `${transferTitle(note)}: najpierw wybierz artykuły`
          : reversal
            ? `${transferTitle(note)}: utworzyć?`
            : receipt
              ? `${transferTitle(note)}: czy przyszło coś jeszcze?`
              : `${transferTitle(note)}: czy ma zawierać coś jeszcze?`
      }
      onDecline={onDecline}
      declineLabel="Później"
      actions={
        <>
          {canEdit && !blocked && ready.length > 0 && (
            <Button loading={approve.isPending} onClick={() => approve.mutate({ id: note.id, copies: Number(copies) })}>
              {reversal ? 'Tak, utwórz' : receipt ? 'Nie, przyjmij MM' : 'Nie, utwórz MM'}
            </Button>
          )}
          <Button variant={blocked ? 'default' : 'outline'} onClick={onOpen}>
            Sprawdź pozycje
          </Button>
          {canEdit && !reversal && (
            <Button variant="outline" onClick={onAddMore}>
              {blocked ? 'Dopisz artykuły' : 'Tak, dopisz artykuły'}
            </Button>
          )}
        </>
      }
      note={
        canEdit
          ? undefined
          : `MM ${receipt ? 'przyjmuje osoba z edycją Dokumentów,' : 'tworzy osoba z edycją'} Wprowadzania danych albo Zamówienia garmażu.`
      }
    >
      <div className="grid gap-2 text-sm">
        <TransferDirection note={note} />
        {receipt && note.sourceNumber && <p>Numer w sklepie, który wydał towar: {note.sourceNumber}</p>}
        <p>
          Na MM: <strong>{positions(ready.length)}</strong>
          {todo.length > 0 && <>. Zostało: {todo.join(', ')}.</>}
        </p>
        {note.warnings.map((warning) => (
          <p key={warning} className="flex items-start gap-1 font-medium text-amber-900 dark:text-amber-200">
            <CircleAlertIcon aria-hidden className="mt-0.5 size-4 shrink-0" />
            {warning}
          </p>
        ))}
        {canEdit && !blocked && <CopiesField value={copies} onChange={setCopies} />}
      </div>
    </QuestionPanel>
  )
}

/** Wydruk i PDF utworzonej MM. */
export function TransferPrintButtons({ storeId, note, size }: { storeId: string; note: TransferNote; size?: 'sm' }) {
  const [busy, setBusy] = useState<'print' | 'pdf' | null>(null)
  if (!note.approvedAt) return null
  const run = async (action: 'print' | 'pdf') => {
    const file = transferFilePath(storeId, note.id, 'pdf')
    setBusy(action)
    try {
      if (action === 'print') await printFile(file)
      else await downloadFile(file, 'MM.pdf')
    } catch (error) {
      toast.error(action === 'print' ? 'Nie udało się wydrukować MM' : 'Nie udało się pobrać pliku', {
        description: error instanceof ApiError ? error.message : 'Spróbuj jeszcze raz.',
      })
    } finally {
      setBusy(null)
    }
  }
  return (
    <>
      <Button
        variant="outline"
        size={size}
        loading={busy === 'print'}
        disabled={busy !== null}
        onClick={() => void run('print')}
      >
        <PrinterIcon data-icon="inline-start" />
        Drukuj
      </Button>
      <Button
        variant="outline"
        size={size}
        loading={busy === 'pdf'}
        disabled={busy !== null}
        onClick={() => void run('pdf')}
      >
        <DownloadIcon data-icon="inline-start" />
        PDF
      </Button>
    </>
  )
}

/** MM przy odpowiedzi: stan, wydruk i wejście do panelu po prawej. */
export function TransferNoteTiles({
  storeId,
  transferNotes,
  hidden,
  openNote,
  onOpen,
}: {
  storeId: string
  transferNotes: AssistantTransferNotes | null
  /** MM pokazane w nowszej odpowiedzi. */
  hidden: ReadonlySet<string>
  openNote: string | null
  onOpen: (value: string) => void
}) {
  if (!transferNotes) return null
  return (
    <>
      {transferNotes.list && (
        <Button
          variant={openNote === TRANSFER_LIST ? 'secondary' : 'outline'}
          className="w-fit"
          onClick={() => onOpen(TRANSFER_LIST)}
        >
          <Undo2Icon data-icon="inline-start" />
          Wybierz MM do wycofania albo poprawy
        </Button>
      )}
      {transferNotes.notes
        .filter(({ id }) => !hidden.has(id))
        .map((note) => (
          <section
            key={note.id}
            aria-label={transferTitle(note)}
            className={cn('rounded-lg bg-chat-in p-4 shadow-xs', openNote === note.id && 'ring-2 ring-ring/60')}
          >
            <div className="flex flex-wrap items-center justify-between gap-x-4 gap-y-2">
              <div className="min-w-0">
                <p className="font-medium wrap-anywhere">{transferTitle(note)}</p>
                <p className="text-xs text-muted-foreground tabular-nums">
                  {positions(openIssues(note).ready.length)}
                  {note.documentNumber && <> · nr {note.documentNumber}</>}
                </p>
              </div>
              <div className="flex flex-wrap items-center gap-2">
                <TransferNoteStatus note={note} />
                <TransferPrintButtons storeId={storeId} note={note} size="sm" />
                <Button
                  variant={openNote === note.id ? 'secondary' : 'outline'}
                  size="sm"
                  onClick={() => onOpen(note.id)}
                >
                  <PanelRightOpenIcon data-icon="inline-start" />
                  {note.status === 'DRAFT' ? 'Sprawdź pozycje' : 'Pokaż MM i pliki'}
                </Button>
              </div>
            </div>
            {note.status === 'FAILED' && note.failure && (
              <p className="mt-2 text-sm wrap-anywhere whitespace-pre-line text-destructive">{note.failure}</p>
            )}
          </section>
        ))}
    </>
  )
}
