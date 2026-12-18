import { useState } from 'react'
import { FileSearchIcon, Link2Icon, LinkIcon, RotateCcwIcon, SparklesIcon } from 'lucide-react'
import { Link } from 'react-router'
import { toast } from 'sonner'

import { SearchInput } from '@/components/SearchInput'
import { TableSkeletonRows } from '@/components/TableSkeleton'
import {
  AlertDialog,
  AlertDialogAction,
  AlertDialogCancel,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
} from '@/components/ui/alert-dialog'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { useCan } from '@/features/auth/api'
import { InvoiceFileActions } from '@/features/data-entry/InvoiceFileActions'
import { useEntryAction, useInvoiceCandidates, useLinkInvoice } from '@/features/delivery-intake/api'
import { EntryDialog } from '@/features/delivery-intake/EntryDialog'
import { formatPrice } from '@/features/documents/format'
import { TOOL_ROUTES } from '@/features/tools/categories'
import { ApiError } from '@/lib/api'
import { duplicateText, sharedInvoiceText } from '@/features/delivery-intake/duplicate'
import type { DeliveryStage, IntakeDelivery } from '@/lib/types'
import { cn } from '@/lib/utils'

const shortDate = new Intl.DateTimeFormat('pl-PL', { day: '2-digit', month: '2-digit', year: 'numeric' })

type Tone = 'waiting' | 'ready' | 'busy' | 'done' | 'danger' | 'neutral'

const STAGES: Record<Exclude<DeliveryStage, 'NEW' | 'CANCELLED'>, { label: string; tone: Tone; hint: string }> = {
  WAITING_INVOICE: {
    label: 'Czeka na fakturę z KSeF',
    tone: 'waiting',
    hint: 'Serwer co 5 minut szuka faktury po NIP-ie dostawcy i numerze dokumentu. Możesz ją przypiąć sam.',
  },
  DUPLICATE: {
    label: 'Zgłoszona drugi raz',
    tone: 'danger',
    hint: 'Ta dostawa nie dostanie faktury, bo ma ją tamta. Anuluj tę dostawę albo przypnij fakturę ręcznie, jeśli to inna dostawa.',
  },
  SHARED_INVOICE: {
    label: 'Na fakturze innej dostawy',
    tone: 'neutral',
    hint: 'Towar z obu WZ wchodzi razem, z całą fakturą, więc tej dostawy nie trzeba wprowadzać. Jeśli to pomyłka, przypnij właściwą fakturę ręcznie.',
  },
  WAITING_CORRECTION: {
    label: 'Czeka na korektę',
    tone: 'waiting',
    hint: 'Magazynier zaznaczył, że dostawca wystawi korektę. Dostawa wejdzie, gdy korekta będzie w KSeF.',
  },
  ALREADY_ENTERED: {
    label: 'Faktura już wprowadzona',
    tone: 'neutral',
    hint: 'Ta faktura ma już przyjęcie w sklepie, więc serwer nie wprowadzi jej drugi raz.',
  },
  READY: { label: 'Gotowa do wprowadzenia', tone: 'ready', hint: 'Kliknij „Wprowadź”, żeby zobaczyć podgląd zmian.' },
  PREVIEW: { label: 'Podgląd do akceptacji', tone: 'ready', hint: 'Sprawdź pozycje z uwagami i zatwierdź.' },
  SAVING: {
    label: 'Zapis na komputerze sklepu',
    tone: 'busy',
    hint: 'Agent zapisuje plik faktury, zmianę cen i nowe artykuły; potem dostawa trafi do kolejki zamknięć.',
  },
  WAITING_ARTICLES: {
    label: 'Czeka na nowe artykuły',
    tone: 'busy',
    hint: 'Najpierw nowe artykuły: makro wczytuje je do programu sklepu. Plik faktury powstanie dopiero po nich, żeby program sklepu nie wczytał faktury bez artykułów.',
  },
  WAITING_PRICES: {
    label: 'Czeka na zmianę cen',
    tone: 'busy',
    hint: 'Faktura jest w programie sklepu. Zamknięcie ruszy, gdy makro wczyta zmianę cen z tej dostawy.',
  },
  CLOSE_QUEUED: {
    label: 'Czeka na zamknięcie',
    tone: 'busy',
    hint: 'Faktura jest w programie sklepu. Makro zamyka dostawy z kolejki razem, o pełnej godzinie, z wydrukiem.',
  },
  CLOSING: { label: 'Zamykanie dostawy', tone: 'busy', hint: 'Makro zamyka dostawę w programie sklepu z wydrukiem.' },
  ENTERED: { label: 'Wprowadzona', tone: 'done', hint: 'Dostawa zamknięta.' },
  FAILED: { label: 'Wprowadzanie przerwane', tone: 'danger', hint: '' },
  MANUAL: { label: 'Wymaga wprowadzenia ręcznego', tone: 'danger', hint: '' },
}

const TONES: Record<Tone, string> = {
  waiting: 'bg-amber-200 text-amber-950 dark:bg-amber-900/70 dark:text-amber-100',
  ready: 'bg-sky-200 text-sky-950 dark:bg-sky-900/70 dark:text-sky-100',
  busy: 'bg-violet-200 text-violet-950 dark:bg-violet-900/70 dark:text-violet-100',
  done: 'bg-emerald-200 text-emerald-950 dark:bg-emerald-900/70 dark:text-emerald-100',
  danger: 'bg-red-200 text-red-950 dark:bg-red-900/70 dark:text-red-100',
  neutral: 'bg-muted text-foreground',
}

const LOCKED: DeliveryStage[] = ['SAVING', 'WAITING_ARTICLES', 'WAITING_PRICES', 'CLOSE_QUEUED', 'CLOSING', 'ENTERED']
/** Etapy wprowadzania, które da się zresetować w całości (wszystko przed „Wprowadzona”). */
const RESETTABLE: DeliveryStage[] = [
  'PREVIEW',
  'SAVING',
  'WAITING_ARTICLES',
  'WAITING_PRICES',
  'CLOSE_QUEUED',
  'CLOSING',
  'FAILED',
  'MANUAL',
]
/** Plik faktury mógł już trafić do programu sklepu. */
const AFTER_SAVE: DeliveryStage[] = ['SAVING', 'WAITING_PRICES', 'CLOSE_QUEUED', 'CLOSING', 'FAILED']

/** Droga potwierdzonej dostawy do wprowadzenia: faktura KSeF, podgląd, zapis, zamknięcie. */
export function DeliveryProgressPanel({ storeId, delivery }: { storeId: string; delivery: IntakeDelivery }) {
  const canEdit = useCan('DELIVERY_INTAKE', 'EDIT')
  const entry = useEntryAction(storeId)
  const [linking, setLinking] = useState(false)
  const [reviewing, setReviewing] = useState(false)
  const [resetting, setResetting] = useState(false)
  const [askArticles, setAskArticles] = useState(false)
  const { progress } = delivery
  const stage = progress.stage
  if (stage === 'NEW' || stage === 'CANCELLED') return null
  const info = STAGES[stage]
  const running = entry.isPending ? entry.variables?.action : null

  const run = (action: 'preview' | 'reset' | 'close' | 'xml', articlesConfirmed = false) =>
    entry.mutate(
      { id: delivery.id, action, articlesConfirmed },
      {
        onSuccess: (updated) => {
          if (action === 'preview') {
            // Pozycje, których AI nie przypięło, przypisuje się w podglądzie (okno otwiera się na pierwszej).
            if (updated.progress.stage === 'PREVIEW' || updated.progress.stage === 'MANUAL') setReviewing(true)
            else toast.warning('Nie udało się przygotować podglądu', { description: updated.progress.entryError })
          }
          if (action === 'close')
            toast.success(
              updated.progress.stage === 'SAVING'
                ? 'Plik faktury idzie do programu sklepu'
                : 'Zlecono zamknięcie dostawy',
            )
          if (action === 'reset') toast.success('Wprowadzanie dostawy zresetowane')
          if (action === 'xml') toast.success('Nowy plik faktury idzie do programu sklepu')
        },
        onError: (error) => {
          // Faktura ma nowe artykuły, których nikt nie potwierdził: zamknięcie dopiero po „Są w programie sklepu”.
          if (error instanceof ApiError && error.problem.newArticlesPending === true) setAskArticles(true)
          else toast.error(error instanceof ApiError ? error.message : 'Nie udało się')
        },
      },
    )

  return (
    <div className="space-y-2 rounded-lg border bg-background/60 p-3 dark:bg-input/20">
      <div className="flex flex-wrap items-center gap-2">
        <span className={cn('rounded-md px-2 py-0.5 text-xs font-semibold', TONES[info.tone])}>{info.label}</span>
        {progress.entryAuto && (
          <span className="flex items-center gap-1 text-xs text-muted-foreground">
            <SparklesIcon className="size-3.5" aria-hidden />
            automat bez akceptacji
          </span>
        )}
      </div>
      {progress.invoice && (
        <p className="text-sm">
          Faktura <span className="font-medium">{progress.invoice.invoiceNumber}</span> z{' '}
          {shortDate.format(new Date(progress.invoice.issueDate))}, netto {formatPrice(progress.invoice.netAmount)} zł
          {progress.invoiceLinkedManually
            ? ' · przypięta ręcznie'
            : progress.invoicePickedByAi
              ? ' · wybrana przez AI ze zdjęcia dokumentu'
              : ' · dopasowana sama'}
          {progress.correction && (
            <>
              {' '}
              · korekta <span className="font-medium">{progress.correction.invoiceNumber}</span>
            </>
          )}
        </p>
      )}
      {progress.sharedInvoice && <p className="text-sm">{sharedInvoiceText(progress.sharedInvoice)}</p>}
      {progress.invoiceAiReason && !progress.sharedInvoice && (
        <p className="flex items-start gap-1.5 text-sm text-muted-foreground">
          <SparklesIcon className="mt-0.5 size-3.5 shrink-0" aria-hidden />
          <span>
            {progress.invoice ? 'AI: ' : 'AI nie wybrało faktury: '}
            {progress.invoiceAiReason}
          </span>
        </p>
      )}
      {stage === 'DUPLICATE' && progress.duplicate && (
        <p className="text-sm">
          Ten sam numer dokumentu: {duplicateText(progress.duplicate).replace(/^ten sam dokument /, '')}.
        </p>
      )}
      {(progress.entryError || info.hint) && (
        <p className={cn('text-sm', progress.entryError ? 'text-destructive' : 'text-muted-foreground')}>
          {progress.entryError ?? info.hint}
        </p>
      )}

      {(canEdit || progress.invoice) && (
        <div className="flex flex-wrap gap-2 pt-1">
          {canEdit && stage === 'MANUAL' && (
            <Button size="sm" onClick={() => setReviewing(true)}>
              <Link2Icon />
              Przypisz artykuły
            </Button>
          )}
          {canEdit && (stage === 'READY' || stage === 'FAILED' || stage === 'MANUAL') && (
            <Button
              size="sm"
              variant={stage === 'MANUAL' ? 'outline' : 'default'}
              loading={running === 'preview'}
              disabled={entry.isPending}
              onClick={() => run('preview')}
              title={stage === 'MANUAL' ? 'Nowy podgląd: AI jeszcze raz szuka artykułów' : undefined}
            >
              <SparklesIcon />
              {stage === 'MANUAL' ? 'Wprowadź od nowa' : 'Wprowadź'}
            </Button>
          )}
          {canEdit && stage === 'PREVIEW' && (
            <Button size="sm" onClick={() => setReviewing(true)}>
              <FileSearchIcon />
              Podgląd zmian
            </Button>
          )}
          {canEdit && stage === 'WAITING_ARTICLES' && (
            <Button
              size="sm"
              variant="outline"
              loading={running === 'close'}
              disabled={entry.isPending}
              onClick={() => setAskArticles(true)}
              title="Gdy makro nie ruszyło, a artykuły wprowadzono ręcznie"
            >
              Artykuły są w programie sklepu
            </Button>
          )}
          {canEdit && stage === 'FAILED' && progress.xmlRegenerable && (
            <Button
              size="sm"
              variant="outline"
              loading={running === 'xml'}
              disabled={entry.isPending}
              onClick={() => run('xml')}
              title="Nowy plik XML faktury do programu sklepu, potem zamknięcie jak zwykle"
            >
              Wygeneruj XML ponownie
            </Button>
          )}
          {canEdit && (stage === 'FAILED' || stage === 'CLOSE_QUEUED') && (
            <Button
              size="sm"
              variant="outline"
              loading={running === 'close'}
              disabled={entry.isPending}
              onClick={() => run('close')}
            >
              {stage === 'CLOSE_QUEUED' ? 'Zamknij teraz' : 'Zamknij dostawę'}
            </Button>
          )}
          {canEdit && stage === 'MANUAL' && (
            <Button size="sm" variant="outline" nativeButton={false} render={<Link to={TOOL_ROUTES.DATA_ENTRY.path} />}>
              Wprowadzanie danych
            </Button>
          )}
          {canEdit && !LOCKED.includes(stage) && (
            <Button size="sm" variant="outline" onClick={() => setLinking(true)}>
              <LinkIcon />
              {progress.invoice ? 'Zmień fakturę' : 'Przypnij fakturę'}
            </Button>
          )}
          {canEdit && RESETTABLE.includes(stage) && (
            <Button
              size="sm"
              variant="outline"
              loading={running === 'reset'}
              disabled={entry.isPending}
              onClick={() => setResetting(true)}
            >
              <RotateCcwIcon />
              Resetuj wprowadzanie
            </Button>
          )}
          {progress.invoice && <InvoiceFileActions storeId={storeId} invoiceId={progress.invoice.id} />}
        </div>
      )}

      <AlertDialog open={resetting} onOpenChange={setResetting}>
        <AlertDialogContent>
          <AlertDialogHeader>
            <AlertDialogTitle>Zresetować wprowadzanie dostawy?</AlertDialogTitle>
            <AlertDialogDescription>
              Dostawa wróci do stanu „Gotowa do wprowadzenia”: podgląd, zapis i zamykanie zostaną skasowane, a plik
              faktury, którego komputer sklepu jeszcze nie zapisał, wypadnie z kolejki.
              {AFTER_SAVE.includes(stage) &&
                ' Plik faktury mógł już trafić do programu sklepu. Sprawdź tam dokument, zanim wprowadzisz dostawę jeszcze raz, żeby faktura nie weszła podwójnie.'}
            </AlertDialogDescription>
          </AlertDialogHeader>
          <AlertDialogFooter>
            <AlertDialogCancel>Nie resetuj</AlertDialogCancel>
            <AlertDialogAction
              onClick={() => {
                setResetting(false)
                run('reset')
              }}
            >
              Resetuj
            </AlertDialogAction>
          </AlertDialogFooter>
        </AlertDialogContent>
      </AlertDialog>

      <AlertDialog open={askArticles} onOpenChange={setAskArticles}>
        <AlertDialogContent>
          <AlertDialogHeader>
            <AlertDialogTitle>Czy nowe artykuły są już w programie sklepu?</AlertDialogTitle>
            <AlertDialogDescription>
              Faktura ma nowe artykuły, a makro „Wczytaj nowe artykuły” nie potwierdziło, że je założyło. Potwierdź
              dopiero wtedy, gdy wszystkie są w Mercalys: dopiero wtedy powstanie plik faktury, bo program sklepu
              wczytuje go sam i bez artykułów przyjąłby dokument z błędami.
            </AlertDialogDescription>
          </AlertDialogHeader>
          <AlertDialogFooter>
            <AlertDialogCancel>Jeszcze nie</AlertDialogCancel>
            <AlertDialogAction
              onClick={() => {
                setAskArticles(false)
                run('close', true)
              }}
            >
              Tak, są w programie sklepu
            </AlertDialogAction>
          </AlertDialogFooter>
        </AlertDialogContent>
      </AlertDialog>

      <InvoiceLinkDialog storeId={storeId} delivery={delivery} open={linking} onClose={() => setLinking(false)} />
      {reviewing && <EntryDialog storeId={storeId} delivery={delivery} onClose={() => setReviewing(false)} />}
    </div>
  )
}

function InvoiceLinkDialog({
  storeId,
  delivery,
  open,
  onClose,
}: {
  storeId: string
  delivery: IntakeDelivery
  open: boolean
  onClose: () => void
}) {
  const [query, setQuery] = useState('')
  const [search, setSearch] = useState('')
  const candidates = useInvoiceCandidates(storeId, open ? delivery.id : null, search)
  const link = useLinkInvoice(storeId)

  const choose = (invoiceId: string | null) =>
    link.mutate(
      { id: delivery.id, invoiceId },
      {
        onSuccess: () => {
          toast.success(invoiceId ? 'Przypięto fakturę' : 'Odpięto fakturę')
          onClose()
        },
        onError: (error) => toast.error(error instanceof ApiError ? error.message : 'Nie udało się przypiąć faktury'),
      },
    )

  return (
    <Dialog open={open} onOpenChange={(next) => !next && onClose()}>
      <DialogContent className="sm:max-w-3xl">
        <DialogHeader>
          <DialogTitle>Faktura dostawy</DialogTitle>
          <DialogDescription>
            Faktury sprzedawcy z miesiąca wokół dostawy. Inną znajdziesz po numerze, nazwie albo NIP-ie. Faktura należy
            do jednej dostawy.
          </DialogDescription>
        </DialogHeader>
        <SearchInput
          value={query}
          onChange={setQuery}
          onEnter={() => setSearch(query.trim())}
          placeholder="Numer faktury, sprzedawca albo NIP i Enter"
        />
        <div className="overflow-x-auto rounded-lg border">
          <table className="w-full text-sm">
            <thead className="bg-muted/60 text-left text-xs text-muted-foreground">
              <tr>
                <th className="px-3 py-2 font-medium">Faktura</th>
                <th className="px-3 py-2 font-medium">Sprzedawca</th>
                <th className="px-3 py-2 text-right font-medium">Netto</th>
                <th className="px-3 py-2" />
              </tr>
            </thead>
            <tbody>
              {candidates.isPending && <TableSkeletonRows rows={4} columns={4} />}
              {candidates.data?.length === 0 && (
                <tr>
                  <td colSpan={4} className="px-3 py-8 text-center text-muted-foreground">
                    Nie ma faktur. Sprawdź, czy KSeF jest pobrany, albo wyszukaj fakturę po numerze.
                  </td>
                </tr>
              )}
              {candidates.data?.map((invoice) => {
                const current =
                  invoice.id === delivery.progress.invoice?.id || invoice.id === delivery.progress.correction?.id
                return (
                  <tr key={invoice.id} className="border-t">
                    <td className="px-3 py-2">
                      <span className="block font-medium">{invoice.invoiceNumber}</span>
                      <span className="block text-xs text-muted-foreground">
                        {shortDate.format(new Date(invoice.issueDate))}
                        {invoice.correction && ' · korekta'}
                        {invoice.baseSupplierInvoice && ` · refaktura bazy za fa ${invoice.baseSupplierInvoice}`}
                        {invoice.numberMatches && ' · numer jak na dokumencie'}
                        {invoice.entered && ' · już wprowadzona w sklepie'}
                        {invoice.takenBy && ` · dostawa z ${shortDate.format(new Date(invoice.takenBy))}`}
                      </span>
                    </td>
                    <td className="px-3 py-2">{invoice.sellerName ?? invoice.sellerNip}</td>
                    <td className="px-3 py-2 text-right tabular-nums">{formatPrice(invoice.netAmount)} zł</td>
                    <td className="px-3 py-2 text-right">
                      <Button
                        size="sm"
                        variant={current ? 'secondary' : 'outline'}
                        disabled={current || invoice.takenBy !== null || link.isPending}
                        onClick={() => choose(invoice.id)}
                      >
                        {current ? 'Przypięta' : 'Przypnij'}
                      </Button>
                    </td>
                  </tr>
                )
              })}
            </tbody>
          </table>
        </div>
        {delivery.progress.invoice && (
          <div className="flex justify-end">
            <Button
              variant="outline"
              loading={link.isPending && link.variables?.invoiceId === null}
              onClick={() => choose(null)}
            >
              Odepnij fakturę
            </Button>
          </div>
        )}
      </DialogContent>
    </Dialog>
  )
}
