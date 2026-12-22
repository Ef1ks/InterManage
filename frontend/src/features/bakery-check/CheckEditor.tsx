import { useDeferredValue, useRef, useState } from 'react'
import {
  FilesIcon,
  FileTextIcon,
  MailWarningIcon,
  PlusIcon,
  ReceiptTextIcon,
  RefreshCwIcon,
  Trash2Icon,
  XIcon,
} from 'lucide-react'
import { Link, useNavigate, useParams } from 'react-router'
import { toast } from 'sonner'

import { BackLink } from '@/components/BackLink'
import { FullPageMessage } from '@/components/FullPageMessage'
import { PageHeader } from '@/components/PageHeader'
import { SearchInput } from '@/components/SearchInput'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import {
  fetchBakeryMailDraft,
  useAddWz,
  useAttachToCheck,
  useBakeryBons,
  useBakeryCheck,
  useCloseCorrection,
  useDeleteBakeryCheck,
  useDetachFromCheck,
  useInvoiceCandidates,
  useReadMultiScan,
  useRestoreBakeryCheck,
  useSyncWz,
  type CheckLink,
} from '@/features/bakery-check/api'
import { BakeryMails, MailCompose, type MailDraft } from '@/features/bakery-check/BakeryMails'
import { ComparisonPanel } from '@/features/bakery-check/ComparisonPanel'
import { bakeryPath } from '@/features/bakery-check/paths'
import { ReturnRuleButton } from '@/features/bakery-check/ReturnRuleButton'
import { WzArticlesButton } from '@/features/bakery-check/WzArticlesButton'
import { WzCard } from '@/features/bakery-check/WzCard'
import { formatDocumentDate, formatMoney } from '@/features/documents/format'
import { prepareScan } from '@/features/meat/format'
import { ApiError } from '@/lib/api'
import { formatShortDate } from '@/lib/dates'
import type { BakeryCheck, BakeryInvoice, BakeryMultiScanResult } from '@/lib/types'
import { cn } from '@/lib/utils'
import { LoadingPanel } from '@/components/LoadingPanel'

const errorText = (failure: unknown, fallback: string) => (failure instanceof ApiError ? failure.message : fallback)

/** Weryfikacja: bony i faktury u góry, kafelki WZ, które można zwijać, a na dole podsumowanie całości. */
export function CheckEditor({ storeId }: { storeId: string }) {
  const { checkId = '' } = useParams()
  const { data: check, isPending, isError } = useBakeryCheck(storeId, checkId)
  const navigate = useNavigate()
  const addWz = useAddWz(storeId, checkId)
  const sync = useSyncWz(storeId, checkId)
  const remove = useDeleteBakeryCheck(storeId)
  const restore = useRestoreBakeryCheck(storeId)
  const [picking, setPicking] = useState<'bon' | 'invoice' | null>(null)
  const [added, setAdded] = useState<string | null>(null)
  const [compose, setCompose] = useState<MailDraft | null>(null)
  const multiScan = useReadMultiScan(storeId, checkId)
  const multiInput = useRef<HTMLInputElement>(null)

  if (isPending) return <LoadingPanel className="h-96 rounded-xl" />
  if (isError) {
    return (
      <>
        <BackLink to={bakeryPath}>Weryfikacja piekarni</BackLink>
        <FullPageMessage title="Nie znaleziono weryfikacji" description="Mogła zostać usunięta." inline />
      </>
    )
  }

  const notify = (result: BakeryCheck) => result.notices.forEach((notice) => toast.warning(notice))

  const deleteCheck = () => {
    remove.mutate(checkId, {
      onSuccess: () => {
        navigate(`${bakeryPath}?dostawca=${check.supplierId}`)
        toast('Usunięto weryfikację', { action: { label: 'Przywróć', onClick: () => restore.mutate(checkId) } })
      },
      onError: (failure) => toast.error(errorText(failure, 'Nie udało się usunąć weryfikacji')),
    })
  }

  const uploadMultiScan = async (file: File) => {
    const prepared = await prepareScan(file)
    multiScan.mutate(prepared, {
      onSuccess: (result) => toast.success(multiScanSummary(result), { duration: 10_000 }),
      onError: (failure) => toast.error(errorText(failure, 'Nie udało się odczytać skanu')),
    })
  }

  const hasPinnedInvoice = check.invoices.some((invoice) => invoice.pinned)
  // Pierwszy niewpisany WZ otwarty, reszta zwinięta: siedem otwartych tabel to za dużo przewijania.
  const firstEmpty = check.wz.find((wz) => wz.lines.length === 0)?.id

  return (
    <div>
      <BackLink to={`${bakeryPath}?dostawca=${check.supplierId}`}>Weryfikacja piekarni</BackLink>
      <PageHeader
        title={check.supplierName}
        description="Zakup z WZ kontra bon, zwrot dopisany na WZ kontra korekta od dostawcy."
        actions={
          <Button variant="outline" onClick={deleteCheck} loading={remove.isPending}>
            <Trash2Icon />
            Usuń weryfikację
          </Button>
        }
      />

      <Documents storeId={storeId} check={check} onPick={setPicking} onCompose={setCompose} />

      <section className="mt-8">
        <div className="mb-3 flex flex-wrap items-center justify-between gap-3">
          <h2 className="text-lg font-semibold">Dokumenty WZ ({check.wz.length})</h2>
          <div className="flex flex-wrap gap-2">
            <WzArticlesButton storeId={storeId} supplierId={check.supplierId} supplierName={check.supplierName} />
            <ReturnRuleButton storeId={storeId} supplierId={check.supplierId} supplierName={check.supplierName} />
            {hasPinnedInvoice && (
              <Button
                variant="outline"
                onClick={() =>
                  sync.mutate(undefined, {
                    onSuccess: notify,
                    onError: (failure) => toast.error(errorText(failure, 'Nie udało się odczytać faktury')),
                  })
                }
                loading={sync.isPending}
              >
                <RefreshCwIcon />
                Odczytaj WZ z faktury
              </Button>
            )}
            {check.scanReading && (
              <>
                <input
                  ref={multiInput}
                  type="file"
                  hidden
                  accept="application/pdf,image/*"
                  onChange={(event) => {
                    const file = event.target.files?.[0]
                    event.target.value = ''
                    if (file) void uploadMultiScan(file)
                  }}
                />
                <Button
                  variant="outline"
                  onClick={() => multiInput.current?.click()}
                  loading={multiScan.isPending}
                  title="Jeden plik z kilkoma WZ: AI rozdzieli strony po numerach WZ i wpisze ilości"
                >
                  <FilesIcon />
                  {multiScan.isPending ? 'Odczytuję skan…' : 'Skan kilku WZ'}
                </Button>
              </>
            )}
            <Button
              onClick={() =>
                addWz.mutate(undefined, {
                  onSuccess: (wz) => setAdded(wz.id),
                  onError: (failure) => toast.error(errorText(failure, 'Nie udało się dodać WZ')),
                })
              }
              loading={addWz.isPending}
            >
              <PlusIcon />
              Dodaj WZ
            </Button>
          </div>
        </div>
        {check.wz.length === 0 ? (
          <p className="rounded-xl border px-4 py-6 text-center text-sm text-muted-foreground">
            {hasPinnedInvoice
              ? 'Faktura nie podaje numerów WZ. Dodaj dokumenty przyciskiem „Dodaj WZ”.'
              : 'Przypnij bon albo fakturę, a kafelki WZ powstaną same. Możesz też dodać je ręcznie.'}
          </p>
        ) : (
          <div className="grid gap-2">
            {check.wz.map((wz) => (
              <WzCard
                key={wz.id}
                storeId={storeId}
                checkId={checkId}
                wz={wz}
                articles={check.articles}
                scanReading={check.scanReading}
                returnRule={check.returnRule}
                defaultOpen={wz.id === firstEmpty || wz.id === added}
              />
            ))}
          </div>
        )}
      </section>

      <section className="mt-10">
        <h2 className="mb-3 text-lg font-semibold">Podsumowanie</h2>
        <ComparisonPanel storeId={storeId} checkId={checkId} />
      </section>

      <section className="mt-10">
        <h2 className="mb-3 text-lg font-semibold">Korespondencja z piekarnią</h2>
        <BakeryMails storeId={storeId} check={check} onCompose={setCompose} />
      </section>

      {compose && <MailCompose storeId={storeId} check={check} draft={compose} onClose={() => setCompose(null)} />}

      <Dialog open={picking !== null} onOpenChange={(open) => !open && setPicking(null)}>
        <DialogContent className="gap-4 p-6 sm:max-w-2xl">
          {picking === 'bon' && (
            <BonPicker storeId={storeId} check={check} onDone={() => setPicking(null)} onNotices={notify} />
          )}
          {picking === 'invoice' && (
            <InvoicePicker storeId={storeId} check={check} onDone={() => setPicking(null)} onNotices={notify} />
          )}
        </DialogContent>
      </Dialog>
    </div>
  )
}

function Documents({
  storeId,
  check,
  onPick,
  onCompose,
}: {
  storeId: string
  check: BakeryCheck
  onPick: (kind: 'bon' | 'invoice') => void
  onCompose: (draft: MailDraft) => void
}) {
  const attach = useAttachToCheck(storeId, check.id)
  const detach = useDetachFromCheck(storeId, check.id)
  const closeCorrection = useCloseCorrection(storeId, check.id)
  const [drafting, setDrafting] = useState<string | null>(null)

  /** Błędy faktury do piekarni: szkic z podsumowania, do poprawienia przed wysłaniem. */
  const sendErrors = async (invoice: BakeryInvoice) => {
    setDrafting(invoice.id)
    try {
      const draft = await fetchBakeryMailDraft(storeId, check.id, invoice.id)
      if (draft.errors === 0) toast.info('Podsumowanie nie ma różnic dla tej faktury. Treść możesz dopisać ręcznie.')
      onCompose({
        title: `Błędy faktury ${invoice.invoiceNumber} do piekarni`,
        to: draft.to ?? '',
        subject: draft.subject,
        body: draft.body,
        invoiceId: invoice.id,
        replyToId: null,
      })
    } catch (failure) {
      toast.error(errorText(failure, 'Nie udało się przygotować maila'))
    } finally {
      setDrafting(null)
    }
  }

  const setClosed = (invoice: BakeryInvoice, closed: boolean) =>
    closeCorrection.mutate(
      { invoiceId: invoice.id, closed },
      {
        onSuccess: () =>
          toast(closed ? `Zamknięto sprawę korekty ${invoice.invoiceNumber}` : 'Faktura znowu czeka na korektę', {
            action: closed
              ? { label: 'Cofnij', onClick: () => closeCorrection.mutate({ invoiceId: invoice.id, closed: false }) }
              : undefined,
          }),
        onError: (failure) => toast.error(errorText(failure, 'Nie udało się zmienić sprawy korekty')),
      },
    )

  const unpin = (link: CheckLink, label: string) => {
    detach.mutate(link, {
      onSuccess: () => toast(`Odpięto ${label}`, { action: { label: 'Przywróć', onClick: () => attach.mutate(link) } }),
      onError: (failure) => toast.error(errorText(failure, 'Nie udało się odpiąć')),
    })
  }

  return (
    <div className="grid gap-x-8 gap-y-4 rounded-xl border bg-card px-4 py-3 lg:grid-cols-2">
      <div className="min-w-0">
        <div className="flex items-center justify-between gap-2">
          <h2 className="text-sm font-medium">Bon</h2>
          <Button variant="ghost" size="sm" onClick={() => onPick('bon')}>
            <PlusIcon />
            Przypnij bon
          </Button>
        </div>
        {check.bons.length === 0 ? (
          <p className="text-sm text-muted-foreground">Bez bonu podsumowanie porówna tylko WZ z fakturą.</p>
        ) : (
          <ul className="divide-y">
            {check.bons.map((bon) => (
              <li key={bon.id} className="flex items-center gap-3 py-1.5 text-sm">
                <FileTextIcon className="size-4 shrink-0 text-muted-foreground" aria-hidden />
                <Link to={`/dokumenty/pz/${bon.id}`} className="font-medium tabular-nums hover:underline">
                  Bon {bon.bonNumber}
                </Link>
                <span className="min-w-0 flex-1 truncate text-muted-foreground tabular-nums">
                  {[
                    formatDocumentDate(bon.documentDate),
                    `${formatMoney(bon.purchaseValue)} zł`,
                    bon.correctionCount > 0 && `korekty w sklepie: ${bon.correctionCount} (nie odliczane)`,
                  ]
                    .filter(Boolean)
                    .join(' · ')}
                </span>
                <Button
                  variant="ghost"
                  size="icon-sm"
                  onClick={() => unpin({ kind: 'documents', id: bon.id }, `bon ${bon.bonNumber}`)}
                  aria-label={`Odepnij bon ${bon.bonNumber}`}
                  title="Odepnij"
                >
                  <XIcon />
                </Button>
              </li>
            ))}
          </ul>
        )}
      </div>

      <div className="min-w-0">
        <div className="flex items-center justify-between gap-2">
          <h2 className="text-sm font-medium">Faktura i korekty</h2>
          <Button variant="ghost" size="sm" onClick={() => onPick('invoice')}>
            <PlusIcon />
            Przypnij fakturę
          </Button>
        </div>
        {check.invoices.length === 0 ? (
          <p className="text-sm text-muted-foreground">Przypnij fakturę, żeby porównać z nią WZ.</p>
        ) : (
          <ul className="divide-y">
            {check.invoices.map((invoice) => (
              <li key={invoice.id} className="flex items-center gap-3 py-1.5 text-sm">
                <ReceiptTextIcon className="size-4 shrink-0 text-muted-foreground" aria-hidden />
                <span className="font-medium tabular-nums">{invoice.invoiceNumber}</span>
                <span className="min-w-0 flex-1 truncate text-muted-foreground tabular-nums">
                  {[
                    formatShortDate(invoice.issueDate),
                    `${formatMoney(invoice.netAmount)} zł`,
                    invoice.correction && !invoice.pinned && 'korekta, dołączona sama',
                    invoice.correction && invoice.pinned && 'korekta',
                  ]
                    .filter(Boolean)
                    .join(' · ')}
                </span>
                {invoice.pinned && !invoice.correction && <CorrectionBadge invoice={invoice} />}
                {invoice.pinned && !invoice.correction && invoice.correctionStatus !== 'NONE' && (
                  <Button
                    variant="ghost"
                    size="sm"
                    onClick={() => setClosed(invoice, invoice.correctionStatus !== 'CLOSED')}
                    disabled={closeCorrection.isPending}
                  >
                    {invoice.correctionStatus === 'CLOSED' ? 'Otwórz' : 'Zamknij'}
                  </Button>
                )}
                {invoice.pinned && !invoice.correction && (
                  <Button
                    variant="outline"
                    size="sm"
                    onClick={() => void sendErrors(invoice)}
                    loading={drafting === invoice.id}
                    disabled={!check.mailbox}
                    title={check.mailbox ? undefined : 'Wysyłka maili nie jest ustawiona na serwerze'}
                  >
                    <MailWarningIcon />
                    Wyślij błędy
                  </Button>
                )}
                {invoice.pinned && (
                  <Button
                    variant="ghost"
                    size="icon-sm"
                    onClick={() => unpin({ kind: 'invoices', id: invoice.id }, `fakturę ${invoice.invoiceNumber}`)}
                    aria-label={`Odepnij fakturę ${invoice.invoiceNumber}`}
                    title="Odepnij"
                  >
                    <XIcon />
                  </Button>
                )}
              </li>
            ))}
          </ul>
        )}
      </div>
    </div>
  )
}

type PickerProps = {
  storeId: string
  check: BakeryCheck
  onDone: () => void
  onNotices: (check: BakeryCheck) => void
}

function BonPicker({ storeId, check, onDone, onNotices }: PickerProps) {
  const { data, isPending, isError } = useBakeryBons(storeId, check.supplierId)
  const attach = useAttachToCheck(storeId, check.id)
  const pinned = new Set(check.bons.map((bon) => bon.id))
  const available = (data ?? []).filter((bon) => !pinned.has(bon.id))
  return (
    <>
      <DialogHeader>
        <DialogTitle className="text-lg">Przypnij bon</DialogTitle>
        <DialogDescription>Z bonem przyjdzie jego faktura i kafelki WZ, których jeszcze nie ma.</DialogDescription>
      </DialogHeader>
      <div className="max-h-[60svh] overflow-y-auto rounded-xl border">
        {isPending ? (
          <LoadingPanel className="m-3 h-24 rounded-lg" />
        ) : isError ? (
          <p className="px-4 py-6 text-center text-sm text-destructive">Nie udało się wczytać bonów.</p>
        ) : available.length === 0 ? (
          <p className="px-4 py-6 text-center text-sm text-muted-foreground">Nie ma bonów do przypięcia.</p>
        ) : (
          <ul className="divide-y">
            {available.map((bon) => (
              <li key={bon.id} className="flex items-center gap-3 px-4 py-2">
                <span className="min-w-0 flex-1">
                  <span className="block text-sm font-medium tabular-nums">Bon {bon.bonNumber}</span>
                  <span className="block truncate text-xs text-muted-foreground tabular-nums">
                    {[
                      formatDocumentDate(bon.documentDate),
                      bon.invoices.join(', ') || bon.supplierDocumentNumber,
                      `${formatMoney(bon.correctedValue ?? bon.purchaseValue)} zł`,
                    ]
                      .filter(Boolean)
                      .join(' · ')}
                  </span>
                </span>
                <Button
                  size="sm"
                  disabled={attach.isPending || (bon.checkId !== null && bon.checkId !== check.id)}
                  title={bon.checkId ? 'Ten bon jest już w innej weryfikacji' : undefined}
                  onClick={() =>
                    attach.mutate(
                      { kind: 'documents', id: bon.id },
                      {
                        onSuccess: (result) => {
                          onNotices(result)
                          onDone()
                        },
                        onError: (failure) => toast.error(errorText(failure, 'Nie udało się przypiąć bonu')),
                      },
                    )
                  }
                >
                  Przypnij
                </Button>
              </li>
            ))}
          </ul>
        )}
      </div>
    </>
  )
}

function InvoicePicker({ storeId, check, onDone, onNotices }: PickerProps) {
  const [query, setQuery] = useState('')
  const deferred = useDeferredValue(query)
  const { data, isPending, isError } = useInvoiceCandidates(storeId, check.id, deferred, true)
  const attach = useAttachToCheck(storeId, check.id)
  const pinned = new Set(check.invoices.map((invoice) => invoice.id))
  const available = (data ?? []).filter((invoice) => !pinned.has(invoice.id))
  return (
    <>
      <DialogHeader>
        <DialogTitle className="text-lg">Przypnij fakturę</DialogTitle>
        <DialogDescription>
          Faktury dostawcy z ostatnich 120 dni. Korekty faktury dołączają się same, gdy ich XML jest odczytany.
        </DialogDescription>
      </DialogHeader>
      <SearchInput value={query} onChange={setQuery} placeholder="Szukaj: numer faktury" />
      <div className="max-h-[55svh] overflow-y-auto rounded-xl border">
        {isPending ? (
          <LoadingPanel className="m-3 h-24 rounded-lg" />
        ) : isError ? (
          <p className="px-4 py-6 text-center text-sm text-destructive">Nie udało się wczytać faktur.</p>
        ) : available.length === 0 ? (
          <p className="px-4 py-6 text-center text-sm text-muted-foreground">Nie ma faktur do przypięcia.</p>
        ) : (
          <ul className="divide-y">
            {available.map((invoice) => (
              <li key={invoice.id} className="flex items-center gap-3 px-4 py-2">
                <span className="min-w-0 flex-1">
                  <span className="block text-sm font-medium tabular-nums">{invoice.invoiceNumber}</span>
                  <span className="block truncate text-xs text-muted-foreground tabular-nums">
                    {[
                      formatShortDate(invoice.issueDate),
                      `${formatMoney(invoice.netAmount)} zł`,
                      invoice.correction &&
                        (invoice.correctedInvoices?.length
                          ? `koryguje ${invoice.correctedInvoices.join(', ')}`
                          : 'korekta'),
                    ]
                      .filter(Boolean)
                      .join(' · ')}
                  </span>
                </span>
                <Button
                  size="sm"
                  disabled={attach.isPending}
                  onClick={() =>
                    attach.mutate(
                      { kind: 'invoices', id: invoice.id },
                      {
                        onSuccess: (result) => {
                          onNotices(result)
                          onDone()
                        },
                        onError: (failure) => toast.error(errorText(failure, 'Nie udało się przypiąć faktury')),
                      },
                    )
                  }
                >
                  Przypnij
                </Button>
              </li>
            ))}
          </ul>
        )}
      </div>
    </>
  )
}

/** Co trafiło gdzie po rozdzieleniu skanu kilku WZ. */
function multiScanSummary(result: BakeryMultiScanResult) {
  if (result.parts.length === 0) return 'Na skanie nie znaleziono dokumentów WZ.'
  const created = result.parts.filter((part) => part.created).length
  const unmatched = result.parts.reduce((sum, part) => sum + part.unmatched, 0)
  return [
    `Rozdzielono skan na WZ: ${result.parts.length}`,
    created > 0 && `nowe: ${created}`,
    unmatched > 0 && `pozycji bez artykułu: ${unmatched}`,
    result.skippedPages.length > 0 && `strony bez WZ: ${result.skippedPages.join(', ')}`,
  ]
    .filter(Boolean)
    .join(' · ')
}

/** Stan sprawy korekty faktury po wysłaniu błędów do piekarni. */
function CorrectionBadge({ invoice }: { invoice: BakeryInvoice }) {
  if (invoice.correctionStatus === 'NONE') return null
  const since = invoice.correctionRequestedAt
    ? new Date(invoice.correctionRequestedAt).toLocaleDateString('pl-PL', { day: '2-digit', month: '2-digit' })
    : null
  const label = {
    AWAITING: `czeka na korektę${since ? ` od ${since}` : ''}`,
    RECEIVED: 'korekta przyszła',
    CLOSED: 'sprawa zamknięta',
  }[invoice.correctionStatus]
  return (
    <span
      className={cn(
        'shrink-0 rounded-md px-1.5 py-0.5 text-xs font-medium',
        invoice.correctionStatus === 'AWAITING' && 'bg-amber-200 text-amber-950 dark:bg-amber-900 dark:text-amber-50',
        invoice.correctionStatus === 'RECEIVED' &&
          'bg-emerald-200 text-emerald-950 dark:bg-emerald-900 dark:text-emerald-50',
        invoice.correctionStatus === 'CLOSED' && 'bg-muted text-muted-foreground',
      )}
    >
      {label}
    </span>
  )
}
