import { Fragment, useState } from 'react'
import { Link, useSearchParams } from 'react-router'
import {
  CheckIcon,
  FileSpreadsheetIcon,
  FileTextIcon,
  LinkIcon,
  PackageXIcon,
  PrinterIcon,
  SparklesIcon,
  Trash2Icon,
  UnlinkIcon,
  XIcon,
} from 'lucide-react'
import { toast } from 'sonner'

import { TextareaField } from '@/components/form'
import { FullPageMessage } from '@/components/FullPageMessage'
import { HowTo, HowToButton } from '@/components/HowTo'
import { LoadingPanel } from '@/components/LoadingPanel'
import { PageHeader } from '@/components/PageHeader'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Card } from '@/components/ui/card'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { Table, TableBody, TableCell, TableFooter, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import { SupplierPicker } from '@/features/documents/SupplierPicker'
import { ArticleStatsButton } from '@/features/sales/ArticleStatsButton'
import { usePdfColumnsDialog } from '@/features/collectors/PdfColumnsDialog'
import { storeLabel, useCurrentStore } from '@/features/stores/current-store'
import { ApiError, downloadFile, printFile } from '@/lib/api'
import type {
  SupplierReturnCandidates,
  SupplierReturnDetails,
  SupplierReturnDocument,
  SupplierReturnRowAmount,
  SupplierReturnStatus,
  SupplierReturnSummary,
} from '@/lib/types'
import { cn } from '@/lib/utils'

import {
  isOpen,
  STATUS_LABELS,
  STATUS_ORDER,
  STATUS_STYLES,
  supplierReturnFile,
  useSupplierReturn,
  useSupplierReturnActions,
  useSupplierReturnCandidates,
  useSupplierReturns,
  type AttachPart,
} from './api'

const HINT = 'supplier-returns'
const dateTime = new Intl.DateTimeFormat('pl-PL', { dateStyle: 'short', timeStyle: 'short' })
const date = new Intl.DateTimeFormat('pl-PL', { dateStyle: 'short' })
const money = new Intl.NumberFormat('pl-PL', { minimumFractionDigits: 2, maximumFractionDigits: 2 })
const price = new Intl.NumberFormat('pl-PL', { minimumFractionDigits: 2, maximumFractionDigits: 4 })
const quantity = new Intl.NumberFormat('pl-PL', { maximumFractionDigits: 3 })

const errorMessage = (error: unknown, fallback: string) => (error instanceof ApiError ? error.message : fallback)

type Filter = 'otwarte' | 'wszystkie' | SupplierReturnStatus

/**
 * Zwroty do dostawcy: listy z kolektora (protokół „Zwrot do dostawcy”) albo z Protokołów, prowadzone stanami do
 * rozliczenia, z bonem dostawy, bonem korekty i korektą z KSeF. Korekty aplikacja podpina sama po artykułach.
 */
export function SupplierReturnsPage() {
  const store = useCurrentStore()
  return (
    <div data-wide-page>
      <PageHeader
        title="Zwroty do dostawcy"
        description={store ? storeLabel(store) : undefined}
        actions={<HowToButton id={HINT} />}
      />
      {store ? (
        <Returns key={store.id} storeId={store.id} />
      ) : (
        <FullPageMessage title="Brak sklepu" description="Zwroty są w konkretnym sklepie." inline />
      )}
    </div>
  )
}

function Returns({ storeId }: { storeId: string }) {
  const returns = useSupplierReturns(storeId)
  const [params, setParams] = useSearchParams()
  const filter = (params.get('stan') as Filter | null) ?? 'otwarte'

  if (returns.isPending) return <LoadingPanel className="h-72 rounded-xl" />
  if (returns.isError) {
    return (
      <FullPageMessage
        title="Nie udało się wczytać zwrotów"
        action={{ label: 'Spróbuj ponownie', onClick: () => returns.refetch() }}
        inline
      />
    )
  }
  const visible = returns.data.filter((item) =>
    filter === 'wszystkie' ? true : filter === 'otwarte' ? isOpen(item.status) : item.status === filter,
  )
  const picked = params.get('zwrot')
  // Zwrot spoza wybranego stanu się nie otwiera: lista po lewej i szczegóły pokazują ten sam filtr.
  const selected = picked && visible.some((item) => item.id === picked) ? picked : (visible[0]?.id ?? null)

  // Wszystkie zmiany adresu w jednym wywołaniu: dwa wywołania pod rząd biorą ten sam stary adres, więc drugie
  // kasowało pierwsze (filtr stanu nie działał, bo zaraz po nim czyściło się „zwrot”).
  const set = (changes: Record<string, string | null>) =>
    setParams(
      (current) => {
        const next = new URLSearchParams(current)
        Object.entries(changes).forEach(([key, value]) => (value ? next.set(key, value) : next.delete(key)))
        return next
      },
      { replace: true },
    )

  const counts = new Map<Filter, number>()
  counts.set('otwarte', returns.data.filter((item) => isOpen(item.status)).length)
  counts.set('wszystkie', returns.data.length)
  STATUS_ORDER.forEach((status) => counts.set(status, returns.data.filter((item) => item.status === status).length))

  return (
    <div className="grid gap-4">
      <HowTo
        id={HINT}
        title="Zwrot do dostawcy"
        reopenInHeader
        steps={[
          'Zeskanuj towar na kolektorze w „Protokołach” i w Danych z kolektorów wybierz „Zwrot do dostawcy”. Albo wpisz go w Protokołach i wybierz „Zwrot do dostawcy” w „Wytwórz”.',
          'Sprawdź dostawcę (podpowiada go ostatnia dostawa artykułów) i podepnij bony dostaw, z którymi towar przyjechał: przy każdym bonie widać, które artykuły zwrotu na nim są, więc gdy przyszły różnymi dostawami, zaznacz kilka bonów.',
          'Zmieniaj stan, gdy zgłosisz zwrot i gdy dostawca odpowie. Korektę z raportu dokumentów albo z KSeF aplikacja podepnie sama, gdy pojawi się z tymi artykułami.',
        ]}
      />
      <div className="flex flex-wrap gap-1.5">
        {(['otwarte', ...STATUS_ORDER, 'wszystkie'] as Filter[]).map((key) => (
          <Button
            key={key}
            size="sm"
            variant={filter === key ? 'default' : 'outline'}
            onClick={() => set({ stan: key === 'otwarte' ? null : key, zwrot: null })}
          >
            {key === 'otwarte' ? 'Otwarte' : key === 'wszystkie' ? 'Wszystkie' : STATUS_LABELS[key]}
            <span className="tabular-nums opacity-70">{counts.get(key) ?? 0}</span>
          </Button>
        ))}
      </div>
      {returns.data.length === 0 ? (
        <FullPageMessage
          title="Nie ma jeszcze zwrotów"
          description="Zwrot powstaje z listy z kolektora albo z Protokołów."
          inline
        />
      ) : (
        <div className="grid items-start gap-4 lg:grid-cols-[18rem_minmax(0,1fr)]">
          <ReturnList items={visible} selected={selected} onSelect={(id) => set({ zwrot: id })} />
          {selected ? (
            <ReturnDetails key={selected} storeId={storeId} id={selected} onRemoved={() => set({ zwrot: null })} />
          ) : (
            <FullPageMessage title="Nie ma zwrotów w tym stanie" inline />
          )}
        </div>
      )}
    </div>
  )
}

function ReturnList({
  items,
  selected,
  onSelect,
}: {
  items: SupplierReturnSummary[]
  selected: string | null
  onSelect: (id: string) => void
}) {
  return (
    <Card className="gap-0 overflow-hidden p-0 lg:sticky lg:top-[calc(var(--chrome-top)+0.5rem)] lg:max-h-[calc(100dvh-var(--chrome-top)-1.5rem)] lg:overflow-y-auto">
      <ul className="divide-y">
        {items.map((item) => (
          <li key={item.id}>
            <button
              type="button"
              onClick={() => onSelect(item.id)}
              aria-current={item.id === selected || undefined}
              className={cn(
                'grid w-full gap-1 px-3 py-2.5 text-left text-sm transition-colors duration-100',
                item.id === selected ? 'bg-muted' : 'hover:bg-muted/60',
              )}
            >
              <span className="flex items-center gap-1.5 font-medium">
                <PackageXIcon aria-hidden className="size-4 shrink-0 text-muted-foreground" />
                <span className="min-w-0 truncate">{item.supplier?.name ?? 'Dostawca nieustalony'}</span>
              </span>
              <span className="text-xs text-muted-foreground tabular-nums">
                {dateTime.format(new Date(item.createdAt))}, artykułów: {item.lineCount}
              </span>
              <span className="flex flex-wrap gap-1">
                <Badge className={STATUS_STYLES[item.status]}>{STATUS_LABELS[item.status]}</Badge>
                {item.corrections.length > 0 && (
                  <Badge variant="outline">
                    korekta {item.corrections[0].number}
                    {item.corrections.length > 1 && ` +${item.corrections.length - 1}`}
                  </Badge>
                )}
                {item.invoices.length > 0 && <Badge variant="outline">KSeF</Badge>}
              </span>
            </button>
          </li>
        ))}
      </ul>
    </Card>
  )
}

function ReturnDetails({ storeId, id, onRemoved }: { storeId: string; id: string; onRemoved: () => void }) {
  const details = useSupplierReturn(storeId, id)
  const actions = useSupplierReturnActions(storeId)
  const [supplierOpen, setSupplierOpen] = useState(false)
  const pdf = usePdfColumnsDialog('supplier-return')

  if (details.isPending) return <LoadingPanel className="h-96 rounded-xl" />
  if (details.isError) {
    return (
      <FullPageMessage
        title="Nie udało się wczytać zwrotu"
        description={errorMessage(details.error, '')}
        action={{ label: 'Spróbuj ponownie', onClick: () => details.refetch() }}
        inline
      />
    )
  }
  const { summary, events } = details.data
  const fail = (fallback: string) => (error: unknown) => toast.error(errorMessage(error, fallback))
  const file = (request: Promise<void>, fallback: string) => request.catch(fail(fallback))

  const remove = () =>
    actions.remove.mutate(id, {
      onSuccess: () => {
        onRemoved()
        toast.success('Usunięto zwrot', {
          action: {
            label: 'Przywróć',
            onClick: () => actions.restore.mutate(id, { onError: fail('Nie udało się przywrócić zwrotu') }),
          },
        })
      },
      onError: fail('Nie udało się usunąć zwrotu'),
    })

  return (
    <div className="grid min-w-0 gap-4">
      <Card className="grid gap-4 p-4">
        <div className="flex flex-wrap items-start justify-between gap-3">
          <div className="grid gap-1">
            <h2 className="text-lg font-semibold">
              {summary.supplier ? summary.supplier.name : 'Dostawca nieustalony'}
              {summary.supplier?.code && (
                <span className="ml-2 text-sm font-normal text-muted-foreground">kod {summary.supplier.code}</span>
              )}
            </h2>
            <p className="text-sm text-muted-foreground">
              {summary.source === 'COLLECTOR' ? 'Z kolektora' : 'Z Protokołów'},{' '}
              {dateTime.format(new Date(summary.createdAt))}
              {summary.createdBy && `, ${summary.createdBy}`}
            </p>
          </div>
          <div className="flex flex-wrap gap-2">
            <Button variant="outline" size="sm" onClick={() => setSupplierOpen(true)}>
              Zmień dostawcę
            </Button>
            <Button
              variant="outline"
              size="sm"
              onClick={() =>
                void file(downloadFile(supplierReturnFile(storeId, id, 'xlsx')), 'Nie udało się pobrać Excela')
              }
            >
              <FileSpreadsheetIcon aria-hidden />
              Excel
            </Button>
            <Button
              variant="outline"
              size="sm"
              onClick={() => pdf.open(supplierReturnFile(storeId, id, 'pdf'), 'download')}
            >
              <FileTextIcon aria-hidden />
              PDF
            </Button>
            <Button
              variant="outline"
              size="sm"
              onClick={() => pdf.open(supplierReturnFile(storeId, id, 'pdf'), 'print')}
            >
              <PrinterIcon aria-hidden />
              Drukuj
            </Button>
            {pdf.dialog}
            <Button variant="ghost" size="icon-sm" aria-label="Usuń zwrot" title="Usuń zwrot" onClick={remove}>
              <Trash2Icon aria-hidden />
            </Button>
          </div>
        </div>

        <div className="grid gap-2">
          <span className="text-sm font-medium">Stan</span>
          <div className="flex flex-wrap gap-1.5">
            {STATUS_ORDER.map((status) => (
              <button
                key={status}
                type="button"
                aria-pressed={summary.status === status}
                disabled={actions.status.isPending}
                onClick={() =>
                  summary.status !== status &&
                  actions.status.mutate({ id, status }, { onError: fail('Nie udało się zmienić stanu') })
                }
                className={cn(
                  'rounded-full px-3 py-1 text-sm font-medium transition-[background-color,box-shadow] duration-100',
                  summary.status === status
                    ? cn(STATUS_STYLES[status], 'ring-2 ring-foreground/40')
                    : 'bg-muted text-muted-foreground hover:text-foreground',
                )}
              >
                {STATUS_LABELS[status]}
              </button>
            ))}
          </div>
        </div>

        <Attachments storeId={storeId} details={details.data} />

        <TextareaField
          key={summary.note ?? ''}
          label="Notatka (np. numer zgłoszenia u dostawcy)"
          rows={2}
          maxLength={500}
          defaultValue={summary.note ?? ''}
          onBlur={(event) => {
            const note = event.target.value.trim()
            if (note !== (summary.note ?? '')) {
              actions.note.mutate({ id, note }, { onError: fail('Nie udało się zapisać notatki') })
            }
          }}
        />
      </Card>

      <ReturnRows details={details.data} />

      {events.length > 0 && (
        <Card className="grid gap-2 p-4">
          <h3 className="font-medium">Historia</h3>
          <ol className="grid gap-1.5 text-sm">
            {events.map((event, index) => (
              <li key={index} className="flex flex-wrap gap-x-2">
                <span className="text-muted-foreground tabular-nums">{dateTime.format(new Date(event.createdAt))}</span>
                <span className="min-w-0 flex-1">{event.detail}</span>
                <span className="text-muted-foreground">
                  {event.automatic ? (
                    <span className="inline-flex items-center gap-1">
                      <SparklesIcon className="size-3.5" aria-hidden />
                      automatycznie
                    </span>
                  ) : (
                    event.createdBy
                  )}
                </span>
              </li>
            ))}
          </ol>
        </Card>
      )}

      <Dialog open={supplierOpen} onOpenChange={setSupplierOpen}>
        <DialogContent className="sm:max-w-lg">
          <DialogHeader>
            <DialogTitle>Dostawca zwrotu</DialogTitle>
            <DialogDescription>Od niego aplikacja szuka bonów i korekt z tymi artykułami.</DialogDescription>
          </DialogHeader>
          <SupplierPicker
            storeId={storeId}
            selectedId={summary.supplier?.id ?? null}
            suggested={null}
            onSelect={(supplierId) =>
              actions.supplier.mutate(
                { id, supplierId },
                { onSuccess: () => setSupplierOpen(false), onError: fail('Nie udało się zmienić dostawcy') },
              )
            }
          />
        </DialogContent>
      </Dialog>
    </div>
  )
}

const PARTS: { part: AttachPart; label: string; add: string; empty: string }[] = [
  { part: 'delivery', label: 'Bony dostawy', add: 'Dodaj bon', empty: 'Z którymi dostawami towar przyjechał' },
  {
    part: 'correction',
    label: 'Bony korekty',
    add: 'Dodaj korektę',
    empty: 'Korekta od dostawcy albo błędu sklepu z raportu dokumentów',
  },
  { part: 'invoice', label: 'Korekty z KSeF', add: 'Dodaj korektę', empty: 'Faktury korygujące od dostawcy' },
]

/** Nazwy artykułów zwrotu z numerów wierszy, w kolejności zwrotu. */
const namesOf = (rows: number[], names: string[]) => [...rows].sort((a, b) => a - b).map((row) => names[row] ?? '')

/**
 * Bony dostawy, bony korekty (po kilka: artykuły zwrotu przyjeżdżają różnymi dostawami) i korekty z KSeF (też po kilka:
 * dostawca potrafi rozliczyć zwrot kilkoma fakturami korygującymi). Przy każdym
 * dokumencie: które artykuły zwrotu na nim są; pod bonami: których artykułów nie ma jeszcze na żadnym.
 */
function Attachments({ storeId, details }: { storeId: string; details: SupplierReturnDetails }) {
  const { summary } = details
  const actions = useSupplierReturnActions(storeId)
  const [picking, setPicking] = useState<AttachPart | null>(null)
  const candidates = useSupplierReturnCandidates(storeId, summary.id, picking !== null)
  const names = details.items.rows.map((row) => row.name)
  const rowsOf = new Map(details.matches.map((match) => [match.id, match.rows]))
  const fail = (fallback: string) => (error: unknown) => toast.error(errorMessage(error, fallback))

  const attach = (documentId: string) =>
    actions.attachDocument.mutate({ id: summary.id, documentId }, { onError: fail('Nie udało się podpiąć bonu') })
  const detach = (documentId: string) =>
    actions.detachDocument.mutate(
      { id: summary.id, documentId },
      {
        onSuccess: () =>
          toast.success('Odpięto bon', {
            action: {
              label: 'Przywróć',
              onClick: () => attach(documentId),
            },
          }),
        onError: fail('Nie udało się odpiąć bonu'),
      },
    )
  const attachInvoice = (invoiceId: string) =>
    actions.attachInvoice.mutate({ id: summary.id, invoiceId }, { onError: fail('Nie udało się podpiąć korekty') })
  const detachInvoice = (invoiceId: string) =>
    actions.detachInvoice.mutate(
      { id: summary.id, invoiceId },
      {
        onSuccess: () =>
          toast.success('Odpięto korektę', {
            action: {
              label: 'Przywróć',
              onClick: () => attachInvoice(invoiceId),
            },
          }),
        onError: fail('Nie udało się odpiąć korekty'),
      },
    )

  return (
    <div className="grid gap-2 lg:grid-cols-3">
      {PARTS.map(({ part, label, add, empty }) => {
        const documents = part === 'delivery' ? summary.deliveries : part === 'correction' ? summary.corrections : []
        const invoices = part === 'invoice' ? summary.invoices : []
        const covered = new Set(documents.flatMap((document) => rowsOf.get(document.id) ?? []))
        const uncovered = names.map((_, row) => row).filter((row) => !covered.has(row))
        const attached = documents.length > 0 || invoices.length > 0
        return (
          <div key={part} className="grid content-start gap-2 rounded-lg border p-3">
            <span className="text-xs font-medium text-muted-foreground uppercase">{label}</span>
            {documents.map((document) => (
              <div key={document.id} className="flex items-start gap-2">
                <div className="grid min-w-0 flex-1 gap-1">
                  <DocumentLink document={document} />
                  <MatchedNames rows={rowsOf.get(document.id) ?? []} names={names} />
                </div>
                <Button
                  size="icon-sm"
                  variant="ghost"
                  aria-label={`Odepnij ${documentTitle(document)}`}
                  title="Odepnij"
                  disabled={actions.detachDocument.isPending}
                  onClick={() => detach(document.id)}
                >
                  <UnlinkIcon aria-hidden />
                </Button>
              </div>
            ))}
            {invoices.map((invoice) => (
              <div key={invoice.id} className="flex items-start gap-2">
                <div className="grid min-w-0 flex-1 gap-1">
                  <span className="grid text-sm">
                    <span className="font-medium">{invoice.invoiceNumber}</span>
                    <span className="text-xs text-muted-foreground tabular-nums">
                      {invoice.issueDate && date.format(new Date(invoice.issueDate))}
                      {invoice.netAmount != null && ` · ${money.format(invoice.netAmount)} zł netto`}
                    </span>
                  </span>
                  <MatchedNames rows={rowsOf.get(invoice.id) ?? []} names={names} />
                </div>
                <Button
                  size="icon-sm"
                  variant="ghost"
                  aria-label={`Drukuj ${invoice.invoiceNumber}`}
                  title="Drukuj"
                  onClick={() =>
                    void printFile(`/stores/${storeId}/ksef/invoices/${invoice.id}/pdf`).catch(() =>
                      toast.error('Nie udało się wydrukować korekty'),
                    )
                  }
                >
                  <PrinterIcon aria-hidden />
                </Button>
                <Button
                  size="icon-sm"
                  variant="ghost"
                  aria-label={`Odepnij ${invoice.invoiceNumber}`}
                  title="Odepnij"
                  disabled={actions.detachInvoice.isPending}
                  onClick={() => detachInvoice(invoice.id)}
                >
                  <UnlinkIcon aria-hidden />
                </Button>
              </div>
            ))}
            {!attached && <span className="text-xs text-muted-foreground">{empty}</span>}
            {part !== 'invoice' && documents.length > 0 && uncovered.length > 0 && (
              <p className="rounded-md bg-amber-200 px-2 py-1 text-xs text-amber-950 dark:bg-amber-900/70 dark:text-amber-100">
                Nie ma na żadnym {part === 'delivery' ? 'bonie' : 'bonie korekty'}:{' '}
                {namesOf(uncovered, names).join(', ')}
              </p>
            )}
            <div className="flex flex-wrap gap-1.5">
              <Button size="sm" variant={attached ? 'ghost' : 'outline'} onClick={() => setPicking(part)}>
                <LinkIcon aria-hidden />
                {attached ? add : 'Podepnij'}
              </Button>
            </div>
          </div>
        )
      })}
      <Dialog open={picking !== null} onOpenChange={(open) => !open && setPicking(null)}>
        <DialogContent className="sm:max-w-2xl">
          <DialogHeader>
            <DialogTitle>{PARTS.find((item) => item.part === picking)?.label}</DialogTitle>
            <DialogDescription>
              {summary.supplier
                ? `Od ${summary.supplier.name}, najpierw z największą liczbą artykułów zwrotu.`
                : 'Zwrot nie ma dostawcy: wyszukiwanie po samych artykułach.'}
              {picking === 'invoice'
                ? ' Zaznacz wszystkie korekty, którymi dostawca rozliczył zwrot.'
                : ' Zaznacz wszystkie bony, na których są artykuły zwrotu.'}
              {' Na zielono ilość zgodna ze zwrotem.'}
            </DialogDescription>
          </DialogHeader>
          {candidates.isPending ? (
            <LoadingPanel className="h-48 rounded-xl" />
          ) : candidates.isError ? (
            <p className="text-sm text-destructive">Nie udało się wczytać dokumentów.</p>
          ) : (
            picking && (
              <CandidateList
                part={picking}
                candidates={candidates.data}
                busy={
                  actions.attachDocument.isPending ||
                  actions.detachDocument.isPending ||
                  actions.attachInvoice.isPending ||
                  actions.detachInvoice.isPending
                }
                onToggle={(id, attached) =>
                  picking === 'invoice'
                    ? attached
                      ? detachInvoice(id)
                      : attachInvoice(id)
                    : attached
                      ? detach(id)
                      : attach(id)
                }
              />
            )
          )}
          <div className="flex justify-end">
            <Button onClick={() => setPicking(null)}>Gotowe</Button>
          </div>
        </DialogContent>
      </Dialog>
    </div>
  )
}

/** „Piwo, Masło” (artykuły zwrotu na dokumencie); pusto, gdy nie ma żadnego. */
function MatchedNames({ rows, names }: { rows: number[]; names: string[] }) {
  if (rows.length === 0) {
    return <span className="text-xs text-muted-foreground">Bez artykułów zwrotu</span>
  }
  return (
    <span className="text-xs text-emerald-800 dark:text-emerald-300">
      <CheckIcon aria-hidden className="mr-1 inline size-3.5 align-[-0.15em]" />
      {rows.length === names.length ? 'Wszystkie artykuły zwrotu' : namesOf(rows, names).join(', ')}
    </span>
  )
}

function CandidateList({
  part,
  candidates,
  busy,
  onToggle,
}: {
  part: AttachPart
  candidates: SupplierReturnCandidates
  busy: boolean
  onToggle: (id: string, attached: boolean) => void
}) {
  const names = candidates.lines.map((line) => line.name)
  const rows =
    part === 'invoice'
      ? candidates.invoices.map((item) => ({
          id: item.invoice.id,
          title: item.invoice.invoiceNumber,
          meta: [
            item.invoice.issueDate && date.format(new Date(item.invoice.issueDate)),
            item.invoice.netAmount != null && `${money.format(item.invoice.netAmount)} zł netto`,
          ],
          common: item.common,
          matched: item.rows,
          amounts: item.amounts,
          attached: item.attached,
        }))
      : (part === 'delivery' ? candidates.deliveries : candidates.corrections).map((item) => ({
          id: item.document.id,
          title: documentTitle(item.document),
          meta: [
            item.document.documentDate && date.format(new Date(item.document.documentDate)),
            item.document.supplierDocumentNumber && `nr dostawcy ${item.document.supplierDocumentNumber}`,
            item.document.purchaseValue != null && `${money.format(item.document.purchaseValue)} zł netto`,
          ],
          common: item.common as number | null,
          matched: item.rows,
          amounts: item.amounts,
          attached: item.attached,
        }))
  if (rows.length === 0) {
    return <p className="py-6 text-center text-sm text-muted-foreground">Nie ma pasujących dokumentów.</p>
  }
  const covered = new Set(rows.filter((row) => row.attached).flatMap((row) => row.matched))
  const uncovered = candidates.lines.map((line) => line.row).filter((row) => !covered.has(row))
  return (
    <div className="grid gap-2">
      {part !== 'invoice' && covered.size > 0 && (
        <p
          className={cn(
            'rounded-md px-3 py-2 text-sm',
            uncovered.length === 0
              ? 'bg-emerald-200 text-emerald-950 dark:bg-emerald-900/70 dark:text-emerald-100'
              : 'bg-amber-200 text-amber-950 dark:bg-amber-900/70 dark:text-amber-100',
          )}
        >
          {uncovered.length === 0
            ? 'Wszystkie artykuły zwrotu są na podpiętych bonach.'
            : `Jeszcze bez bonu: ${namesOf(uncovered, names).join(', ')}`}
        </p>
      )}
      <ul className="max-h-[60vh] divide-y overflow-y-auto rounded-lg border" data-drag-select="off">
        {rows.map((row) => {
          const missing = candidates.lines.map((line) => line.row).filter((index) => !row.matched.includes(index))
          // Bon, który dokłada artykuły jeszcze bez bonu, wyróżniony, żeby od razu było widać, który dobrać.
          const adds = !row.attached && row.matched.some((index) => !covered.has(index))
          return (
            <li key={row.id}>
              <button
                type="button"
                disabled={busy}
                aria-pressed={row.attached}
                onClick={() => onToggle(row.id, row.attached)}
                className={cn(
                  'flex w-full items-start gap-3 px-3 py-2.5 text-left text-sm transition-colors duration-100 disabled:opacity-60',
                  row.attached ? 'bg-emerald-100 dark:bg-emerald-950/60' : 'hover:bg-muted',
                )}
              >
                <span
                  aria-hidden
                  className={cn(
                    'mt-0.5 flex size-4 shrink-0 items-center justify-center rounded-[0.25rem] border',
                    row.attached ? 'border-emerald-700 bg-emerald-700 text-white' : 'border-input',
                  )}
                >
                  {row.attached && <CheckIcon className="size-3" />}
                </span>
                <span className="grid min-w-0 flex-1 gap-0.5">
                  <span className="font-medium">{row.title}</span>
                  <span className="text-xs text-muted-foreground tabular-nums">
                    {row.meta.filter(Boolean).join(' · ')}
                  </span>
                  {row.common != null && row.amounts.length > 0 && (
                    <CandidateAmounts
                      amounts={row.amounts}
                      lines={candidates.lines}
                      label={part === 'delivery' ? 'Na bonie' : part === 'correction' ? 'Na korekcie' : 'Na fakturze'}
                    />
                  )}
                  {row.common != null && row.matched.length > 0 && missing.length > 0 && (
                    <span className="text-xs text-muted-foreground">
                      <XIcon aria-hidden className="mr-1 inline size-3.5 align-[-0.15em]" />
                      {missing.length > 4
                        ? `bez ${missing.length} artykułów zwrotu`
                        : namesOf(missing, names).join(', ')}
                    </span>
                  )}
                </span>
                <span className="shrink-0 text-xs tabular-nums">
                  {row.common == null ? (
                    <span className="text-muted-foreground">XML nieodczytany</span>
                  ) : (
                    <span
                      className={cn(
                        row.common > 0 && 'font-semibold text-emerald-700 dark:text-emerald-300',
                        adds &&
                          'rounded bg-amber-200 px-1.5 py-0.5 text-amber-950 dark:bg-amber-900/70 dark:text-amber-100',
                      )}
                    >
                      {row.common} z {candidates.lineCount}
                    </span>
                  )}
                </span>
              </button>
            </li>
          )
        })}
      </ul>
    </div>
  )
}

/**
 * Artykuły zwrotu na kandydacie: ile oddajemy, a ile i po jakiej cenie jest na dokumencie. Ilość zgodna ze zwrotem
 * (bez znaku: korekta jest na minus) na zielono, bo po niej widać, której dostawy albo korekty dotyczy zwrot.
 */
function CandidateAmounts({
  amounts,
  lines,
  label,
}: {
  amounts: SupplierReturnRowAmount[]
  lines: SupplierReturnCandidates['lines']
  label: string
}) {
  return (
    <span className="mt-1 grid grid-cols-[minmax(0,1fr)_auto_auto] gap-x-3 gap-y-0.5 text-xs tabular-nums">
      <span className="text-faint-foreground">Artykuł</span>
      <span className="text-right text-faint-foreground">Zwrot</span>
      <span className="text-right text-faint-foreground">{label}</span>
      {amounts.map((amount) => {
        const line = lines.find((item) => item.row === amount.row)
        const same = line != null && amount.quantity != null && Math.abs(amount.quantity) === Math.abs(line.quantity)
        return (
          <Fragment key={amount.row}>
            <span className="truncate" title={line?.name}>
              {line?.name}
            </span>
            <span className="text-right">{line && quantity.format(line.quantity)}</span>
            <span className="text-right whitespace-nowrap">
              {amount.quantity == null ? (
                <span className="text-muted-foreground">jest</span>
              ) : (
                <span
                  className={cn(
                    'font-medium',
                    same && 'rounded bg-emerald-200 px-1 text-emerald-950 dark:bg-emerald-900/70 dark:text-emerald-100',
                  )}
                >
                  {amount.quantity < 0 ? '−' : ''}
                  {quantity.format(Math.abs(amount.quantity))}
                </span>
              )}
              {amount.price != null && ` × ${price.format(amount.price)} zł`}
            </span>
          </Fragment>
        )
      })}
    </span>
  )
}

function documentTitle(document: SupplierReturnDocument) {
  if (document.type === 'PZ') return `Bon ${document.bonNumber}`
  return `${document.type === 'WZ' ? 'Korekta od dostawcy' : 'Korekta błędu sklepu'} ${document.number}`
}

function DocumentLink({ document }: { document: SupplierReturnDocument }) {
  return (
    <span className="grid text-sm">
      <Link
        to={`/dokumenty/${document.type.toLowerCase()}/${document.id}`}
        className="font-medium underline-offset-2 hover:underline"
      >
        {documentTitle(document)}
      </Link>
      <span className="text-xs text-muted-foreground tabular-nums">
        {document.documentDate && date.format(new Date(document.documentDate))}
        {document.purchaseValue != null && ` · ${money.format(document.purchaseValue)} zł netto`}
      </span>
    </span>
  )
}

/** Krótka etykieta dokumentu przy artykule: „9993”, „WZ0001”, „KSeF”. */
type RowDocument = { id: string; label: string; title: string; kind: 'delivery' | 'correction' | 'invoice' }

function ReturnRows({ details }: { details: SupplierReturnDetails }) {
  const { items, summary } = details
  const rowsOf = new Map(details.matches.map((match) => [match.id, match.rows]))
  const documents: RowDocument[] = [
    ...summary.deliveries.map((document) => ({
      id: document.id,
      label: document.bonNumber,
      title: `${documentTitle(document)} (dostawa)`,
      kind: 'delivery' as const,
    })),
    ...summary.corrections.map((document) => ({
      id: document.id,
      label: document.number,
      title: documentTitle(document),
      kind: 'correction' as const,
    })),
    ...summary.invoices.map((invoice) => ({
      id: invoice.id,
      label: summary.invoices.length > 1 ? `KSeF ${invoice.invoiceNumber}` : 'KSeF',
      title: invoice.invoiceNumber,
      kind: 'invoice' as const,
    })),
  ]
  const showDocuments = documents.length > 0
  const onRow = (row: number) => documents.filter((document) => rowsOf.get(document.id)?.includes(row))
  return (
    <Card className="gap-0 overflow-hidden p-0">
      <Table>
        <TableHeader>
          <TableRow>
            <TableHead>ITM8</TableHead>
            <TableHead>EAN</TableHead>
            <TableHead>Nazwa</TableHead>
            <TableHead>Marka</TableHead>
            {showDocuments && <TableHead>Na dokumentach</TableHead>}
            <TableHead className="text-right">Zakup netto</TableHead>
            <TableHead className="text-right">Zakup × ilość</TableHead>
            <TableHead className="text-right">Ilość</TableHead>
          </TableRow>
        </TableHeader>
        <TableBody>
          {items.rows.map((row, index) => {
            const found = showDocuments ? onRow(index) : []
            const delivered = found.some((document) => document.kind === 'delivery')
            return (
              <TableRow key={`${row.itm8}-${index}`}>
                <TableCell className="tabular-nums">{row.itm8.replace(/^0+/, '')}</TableCell>
                <TableCell className="tabular-nums">{row.ean}</TableCell>
                <TableCell className="min-w-56 whitespace-normal">
                  <span className="flex items-center gap-1.5">
                    <span className="font-medium">{row.name}</span>
                    {row.known ? (
                      <ArticleStatsButton article={{ itm8: row.itm8, name: row.name }} />
                    ) : (
                      <Badge className="bg-rose-200 text-rose-950 dark:bg-rose-900/70 dark:text-rose-100">
                        spoza kartoteki
                      </Badge>
                    )}
                  </span>
                </TableCell>
                <TableCell>{row.brand}</TableCell>
                {showDocuments && (
                  <TableCell>
                    <span className="flex flex-wrap gap-1">
                      {found.map((document) => (
                        <Badge
                          key={document.id}
                          title={document.title}
                          variant={document.kind === 'delivery' ? 'outline' : undefined}
                          className={cn(
                            'tabular-nums',
                            document.kind !== 'delivery' &&
                              'bg-emerald-200 text-emerald-950 dark:bg-emerald-900/70 dark:text-emerald-100',
                          )}
                        >
                          {document.kind === 'delivery' ? `bon ${document.label}` : document.label}
                        </Badge>
                      ))}
                      {summary.deliveries.length > 0 && !delivered && (
                        <Badge className="bg-amber-200 text-amber-950 dark:bg-amber-900/70 dark:text-amber-100">
                          bez bonu dostawy
                        </Badge>
                      )}
                    </span>
                  </TableCell>
                )}
                <TableCell className="text-right tabular-nums">
                  {row.purchasePrice == null ? '–' : money.format(row.purchasePrice)}
                </TableCell>
                <TableCell className="text-right tabular-nums">
                  {row.purchaseValue == null ? '–' : money.format(row.purchaseValue)}
                </TableCell>
                <TableCell className="text-right text-base font-semibold tabular-nums">
                  {quantity.format(row.quantity)}
                </TableCell>
              </TableRow>
            )
          })}
        </TableBody>
        <TableFooter>
          <TableRow>
            <TableCell colSpan={showDocuments ? 6 : 5}>Razem: {items.rows.length} artykułów</TableCell>
            <TableCell className="text-right tabular-nums">{money.format(items.totalPurchaseValue)}</TableCell>
            <TableCell className="text-right tabular-nums">{quantity.format(items.totalQuantity)}</TableCell>
          </TableRow>
        </TableFooter>
      </Table>
    </Card>
  )
}
