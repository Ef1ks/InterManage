import { useDeferredValue, useState } from 'react'
import {
  ArrowRightLeftIcon,
  BarcodeIcon,
  CheckCircle2Icon,
  ChevronRightIcon,
  DownloadIcon,
  FileSpreadsheetIcon,
  FolderInputIcon,
  PencilIcon,
} from 'lucide-react'
import { Link, useParams } from 'react-router'
import { toast } from 'sonner'

import { BackLink } from '@/components/BackLink'
import { CopyButton } from '@/components/CopyButton'
import { FullPageMessage } from '@/components/FullPageMessage'
import { SearchInput } from '@/components/SearchInput'
import { Button } from '@/components/ui/button'
import { Card } from '@/components/ui/card'
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuSeparator,
  DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu'
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import { useCan } from '@/features/auth/api'
import {
  incomingTransferExportPath,
  incomingTransferPrintPath,
  useIncomingTransfer,
  useMarkTransferEntered,
} from '@/features/documents/api'
import { DocumentPrintMenu } from '@/features/documents/DocumentPrintMenu'
import { BackToTypes } from '@/features/documents/DocumentsList'
import { IncomingProductionCards } from '@/features/deli-production/TransferProductionCards'
import { ReceiveTransferDialog, receivedQuantities } from '@/features/documents/ReceiveTransferDialog'
import {
  MovementActions,
  MovementFacts,
  MovementLines,
  MovementStatusPill,
  ReceiveMovementButton,
} from '@/features/documents/TransferMovementView'
import { TransferReceiptSection } from '@/features/documents/TransferReceipt'
import {
  movementQuery,
  type TransferMovement,
  useIncomingNotes,
  useTransferMovement,
} from '@/features/documents/transfers-api'
import {
  countFormat,
  documentPaths,
  formatDocumentDate,
  formatMoney,
  formatPrice,
  formatQuantity,
} from '@/features/documents/format'
import { ArticleStatsButton } from '@/features/sales/ArticleStatsButton'
import { storeLabel } from '@/features/stores/current-store'
import { ApiError, downloadFile } from '@/lib/api'
import { useProtoFolder } from '@/lib/proto-files'
import { folderSavingSupported, saveApiFileToFolder, useSavedFolder } from '@/lib/saved-folders'
import { matchesSearch } from '@/lib/search'
import { cn } from '@/lib/utils'
import { LoadingPanel } from '@/components/LoadingPanel'

const dateFormat = new Intl.DateTimeFormat('pl-PL', { dateStyle: 'short' })

/**
 * W sklepie wysyłającym ruch międzymagazynowy to wydanie, więc ceny i wartości zakupu mają minus. Sklep docelowy
 * wprowadza go jako przyjęcie, dlatego pokazujemy je bez znaku.
 */
const unsigned = (value: number | null) => (value == null ? null : Math.abs(value))

/** Baner nad kafelkami Dokumentów: MM innych sklepów czekające na przyjęcie. */
export function IncomingTransfersNotice({ storeId }: { storeId: string }) {
  const { data } = useIncomingNotes(storeId)
  if (!data || data.waiting.length === 0) return null

  return (
    <Card className="mb-6 gap-0 border-amber-300 py-0 dark:border-amber-500/40">
      <div className="flex flex-wrap items-center gap-x-4 gap-y-2 border-b px-4 py-3">
        <ArrowRightLeftIcon aria-hidden className="size-5 shrink-0 text-amber-700 dark:text-amber-400" />
        <div className="min-w-0 flex-1">
          <h2 className="text-sm font-semibold">MM do przyjęcia: {countFormat.format(data.waiting.length)}</h2>
          <p className="text-xs text-muted-foreground">Inne sklepy wydały ten towar dla tego sklepu.</p>
        </div>
        <Button variant="outline" render={<Link to={documentPaths.incoming} />}>
          Wszystkie
        </Button>
      </div>
      <MovementList storeId={storeId} movements={data.waiting.slice(0, 5)} />
    </Card>
  )
}

const movementLink = (movement: TransferMovement) =>
  movement.transferId
    ? documentPaths.incomingTransfer(movement.transferId)
    : movement.noteId
      ? documentPaths.incomingNote(movement.noteId)
      : documentPaths.transferReport

function MovementList({ storeId, movements }: { storeId: string; movements: TransferMovement[] }) {
  return (
    <ul className="divide-y">
      {movements.map((movement) => (
        <li key={movementQuery(movement)} className="flex flex-wrap items-center gap-x-4 gap-y-2 px-4 py-2.5">
          <Link
            to={movementLink(movement)}
            className="group flex min-w-56 flex-1 items-center gap-3 rounded-md text-sm tabular-nums outline-none focus-visible:ring-3 focus-visible:ring-ring/50"
          >
            <span className="min-w-0 flex-1">
              <span className="block font-medium wrap-anywhere">Od {movement.fromStore}</span>
              <span className="block text-muted-foreground">
                {movement.number} · {formatDocumentDate(movement.date)} · pozycji: {movement.lines.length}
              </span>
            </span>
            <ChevronRightIcon
              aria-hidden
              className="size-4 text-muted-foreground transition-transform duration-150 group-hover:translate-x-0.5"
            />
          </Link>
          {movement.status !== 'WAITING' && <MovementStatusPill movement={movement} />}
          <ReceiveMovementButton storeId={storeId} movement={movement} />
        </li>
      ))}
    </ul>
  )
}

/** Wszystkie MM od innych sklepów: czekające na przyjęcie, w toku i ostatnio przyjęte. */
export function IncomingTransfersPage({ storeId }: { storeId: string }) {
  const { data, isPending, isError, refetch } = useIncomingNotes(storeId)

  return (
    <>
      <BackToTypes />
      <div className="mb-4 flex flex-wrap items-start justify-between gap-x-6 gap-y-3">
        <div className="max-w-2xl">
          <h2 className="mb-1 text-xl font-semibold tracking-tight">Od innych sklepów</h2>
          <p className="text-sm text-muted-foreground">
            Towar, który inne sklepy wydały dla tego sklepu. „Przyjmij MM” pokazuje ich ilości: popraw te, które
            przyszły inne, a komputer sklepu wprowadzi przyjęcie do Mercalys.
          </p>
        </div>
        <Button variant="outline" render={<Link to={documentPaths.transferReport} />}>
          Raport MM
        </Button>
      </div>
      {isError ? (
        <FullPageMessage
          title="Nie udało się wczytać MM"
          action={{ label: 'Spróbuj ponownie', onClick: () => refetch() }}
          inline
        />
      ) : isPending ? (
        <LoadingPanel className="h-40 rounded-xl" />
      ) : (
        <div className="grid grid-cols-1 gap-6">
          <MovementGroup
            storeId={storeId}
            title="Do przyjęcia"
            movements={data.waiting}
            empty="Żadna MM nie czeka na przyjęcie."
          />
          {data.underway.length > 0 && (
            <MovementGroup storeId={storeId} title="W trakcie przyjmowania" movements={data.underway} />
          )}
          {data.received.length > 0 && (
            <MovementGroup storeId={storeId} title="Przyjęte w ostatnich 30 dniach" movements={data.received} />
          )}
        </div>
      )}
    </>
  )
}

function MovementGroup({
  storeId,
  title,
  movements,
  empty,
}: {
  storeId: string
  title: string
  movements: TransferMovement[]
  empty?: string
}) {
  return (
    <section>
      <h3 className="mb-2 text-sm font-semibold">{title}</h3>
      <Card className="gap-0 py-0">
        {movements.length === 0 ? (
          <p className="px-4 py-6 text-center text-sm text-muted-foreground">{empty}</p>
        ) : (
          <MovementList storeId={storeId} movements={movements} />
        )}
      </Card>
    </section>
  )
}

/** MM wydana w aplikacji innego sklepu, której nie ma jeszcze w raporcie dokumentów. */
export function IncomingNoteDetail({ storeId }: { storeId: string }) {
  const { noteId = '' } = useParams()
  const { data: movement, isPending, isError } = useTransferMovement(storeId, noteId)
  return (
    <>
      <BackLink to={documentPaths.incoming}>Od innych sklepów</BackLink>
      {isError ? (
        <FullPageMessage
          title="Nie znaleziono MM"
          description="Sklep, który ją wydał, mógł ją w całości wycofać."
          inline
        />
      ) : isPending ? (
        <LoadingPanel className="h-64 rounded-xl" />
      ) : (
        <>
          <div className="mb-4 flex flex-wrap items-start justify-between gap-x-6 gap-y-3">
            <div className="grid gap-1">
              <p className="text-sm text-muted-foreground">MM od {movement.fromStore}</p>
              <h2 className="flex flex-wrap items-center gap-3 text-xl font-semibold tracking-tight tabular-nums">
                {movement.number}
                <MovementStatusPill movement={movement} />
              </h2>
              <p className="text-sm text-muted-foreground tabular-nums">
                {formatDocumentDate(movement.date)} · pozycji: {movement.lines.length}
              </p>
              <MovementFacts movement={movement} />
            </div>
            <MovementActions storeId={storeId} movement={movement} />
          </div>
          {movement.transferId && <IncomingProductionCards storeId={storeId} transferId={movement.transferId} />}
          <Card className="overflow-hidden py-0">
            <MovementLines storeId={storeId} movement={movement} />
          </Card>
        </>
      )}
    </>
  )
}

/** Ruch międzymagazynowy innego sklepu z liniami, do przepisania u siebie, i oznaczenie „wprowadzony”. */
export function IncomingTransferDetail({ storeId }: { storeId: string }) {
  const params = useParams()
  const id = params.transferId ?? ''
  const { data: transfer, isPending, isError } = useIncomingTransfer(storeId, id)
  const mark = useMarkTransferEntered(storeId, id)
  const canEdit = useCan('DOCUMENTS', 'EDIT')
  const [query, setQuery] = useState('')
  const deferredQuery = useDeferredValue(query)
  const [receiving, setReceiving] = useState(false)
  const incoming = useIncomingNotes(storeId).data
  const movement =
    incoming && [...incoming.waiting, ...incoming.underway, ...incoming.received].find((one) => one.transferId === id)

  const back = <BackLink to={documentPaths.incoming}>Od innych sklepów</BackLink>

  if (isError) {
    return (
      <>
        {back}
        <FullPageMessage
          title="Nie znaleziono dokumentu"
          description="Sklep wysyłający mógł cofnąć wskazanie tego sklepu."
          inline
        />
      </>
    )
  }
  if (isPending) {
    return (
      <>
        {back}
        <LoadingPanel className="h-64 rounded-xl" />
      </>
    )
  }

  const onError = (error: unknown) =>
    toast.error(error instanceof ApiError ? error.message : 'Nie udało się zapisać zmiany')
  const setEntered = (entered: boolean) =>
    mark.mutate(entered, {
      onSuccess: () =>
        entered
          ? toast.success('Oznaczono jako wprowadzony')
          : toast.success('Cofnięto oznaczenie', {
              action: { label: 'Przywróć', onClick: () => mark.mutate(true, { onError }) },
            }),
      onError,
    })

  const received = receivedQuantities(transfer)
  const lines = transfer.lines.filter((line) =>
    matchesSearch([line.name, line.brand, line.ean, line.itm8], deferredQuery),
  )

  return (
    <>
      {back}
      <div className="mb-4 flex flex-wrap items-start justify-between gap-x-6 gap-y-3">
        <div>
          <p className="text-sm text-muted-foreground">Ruch międzymagazynowy od {storeLabel(transfer.fromStore)}</p>
          <h2 className="text-xl font-semibold tracking-tight tabular-nums">
            {transfer.number}
            <CopyButton
              value={transfer.number}
              label={`Kopiuj numer ${transfer.number}`}
              className="ml-1 align-middle"
            />
          </h2>
          <p className="text-sm text-muted-foreground tabular-nums">
            {formatDocumentDate(transfer.documentDate)} · {countFormat.format(transfer.lineCount)} linii · zakup{' '}
            {formatMoney(Math.abs(transfer.purchaseValue))} zł · sprzedaż brutto {formatMoney(transfer.saleValueGross)}{' '}
            zł
          </p>
        </div>
      </div>

      {transfer.corrections.length > 0 && (
        <p className="mb-4 rounded-xl bg-violet-200 px-4 py-3 text-sm font-medium text-violet-950 dark:bg-violet-950/60 dark:text-violet-100">
          Sklep wysyłający poprawił ten dokument ({transfer.corrections.join(', ')}). Ilości, wartości, pliki i wydruk
          są już po poprawie.
        </p>
      )}
      <div
        className={cn(
          'mb-3 flex flex-wrap items-center gap-x-4 gap-y-3 rounded-xl border px-4 py-3',
          transfer.enteredAt
            ? 'border-emerald-300/70 bg-emerald-50/60 dark:border-emerald-500/30 dark:bg-emerald-500/5'
            : 'border-amber-300 bg-amber-50/60 dark:border-amber-500/40 dark:bg-amber-500/5',
        )}
      >
        {transfer.enteredAt ? (
          <CheckCircle2Icon aria-hidden className="size-5 shrink-0 text-emerald-700 dark:text-emerald-400" />
        ) : (
          <ArrowRightLeftIcon aria-hidden className="size-5 shrink-0 text-amber-700 dark:text-amber-400" />
        )}
        <div className="min-w-0 flex-1 text-sm">
          <p className="font-semibold">
            {transfer.enteredAt ? 'Wprowadzony w tym sklepie' : 'Przyjmij tę MM u siebie'}
          </p>
          <p className="text-muted-foreground tabular-nums">
            {transfer.enteredAt
              ? `${dateFormat.format(new Date(transfer.enteredAt))}${transfer.enteredBy ? ` · ${transfer.enteredBy}` : ''}`
              : `Wskazał(a) ${transfer.createdBy ?? 'sklep wysyłający'}, ${dateFormat.format(new Date(transfer.createdAt))}`}
          </p>
        </div>
        <div className="flex flex-wrap items-center gap-2">
          {canEdit &&
            (transfer.enteredAt ? (
              <>
                <Button variant="ghost" loading={mark.isPending} onClick={() => setEntered(false)}>
                  Cofnij
                </Button>
                <Button variant="outline" onClick={() => setReceiving(true)}>
                  <PencilIcon />
                  Popraw przyjęte ilości
                </Button>
              </>
            ) : (
              <Button variant={movement ? 'ghost' : 'default'} onClick={() => setReceiving(true)}>
                Przyjąłem ręcznie
              </Button>
            ))}
          {movement && <ReceiveMovementButton storeId={storeId} movement={movement} />}
          <DocumentPrintMenu
            path={(format) => incomingTransferPrintPath(storeId, transfer.id, format)}
            number={transfer.number}
            size="default"
          />
          <TransferDownloads storeId={storeId} transferId={transfer.id} />
        </div>
      </div>
      {canEdit && (
        <ReceiveTransferDialog storeId={storeId} transfer={transfer} open={receiving} onOpenChange={setReceiving} />
      )}
      <TransferReceiptSection storeId={storeId} transfer={transfer} />
      <IncomingProductionCards storeId={storeId} transferId={transfer.id} />

      <SearchInput
        className="mb-3 w-full sm:w-96"
        value={query}
        onChange={setQuery}
        placeholder="Szukaj: nazwa, marka, EAN, ITM8"
      />
      <Card className="overflow-hidden py-0">
        <div className="overflow-x-auto">
          <Table className="tabular-nums">
            <TableHeader>
              <TableRow className="hover:bg-transparent">
                <TableHead className="pl-4">Lp.</TableHead>
                <TableHead>Towar</TableHead>
                <TableHead>EAN</TableHead>
                <TableHead>ITM8</TableHead>
                <TableHead className="text-right">Ilość</TableHead>
                <TableHead className="text-right">Przyjęto</TableHead>
                <TableHead className="text-right">Cena zakupu</TableHead>
                <TableHead className="text-right">Wartość zakupu</TableHead>
                <TableHead className="pr-4 text-right">Cena sprzedaży</TableHead>
              </TableRow>
            </TableHeader>
            <TableBody>
              {lines.length === 0 ? (
                <TableRow className="hover:bg-transparent">
                  <TableCell colSpan={9} className="py-6 text-center text-muted-foreground">
                    Brak linii pasujących do wyszukiwania.
                  </TableCell>
                </TableRow>
              ) : (
                lines.map((line) => (
                  <TableRow key={line.id}>
                    <TableCell className="pl-4 text-muted-foreground">{line.lineNumber}</TableCell>
                    <TableCell className="max-w-80 whitespace-normal">
                      {line.name ?? '–'}
                      <ArticleStatsButton article={line} foreign className="ml-1" />
                      {line.brand && <span className="block text-xs text-muted-foreground">{line.brand}</span>}
                    </TableCell>
                    <TableCell>{line.ean ?? '–'}</TableCell>
                    <TableCell className="text-muted-foreground">{line.itm8}</TableCell>
                    <TableCell className="text-right">{formatQuantity(Math.abs(line.quantity))}</TableCell>
                    <ReceivedCell sent={Math.abs(line.quantity)} received={received.get(line.id)} />

                    <TableCell className="text-right">
                      {formatOptional(unsigned(line.purchasePrice), formatPrice)}
                    </TableCell>
                    <TableCell className="text-right">
                      {formatOptional(unsigned(line.purchaseValue), formatMoney)}
                    </TableCell>
                    <TableCell className="pr-4 text-right">
                      {formatOptional(line.salePriceDocument, formatPrice)}
                    </TableCell>
                  </TableRow>
                ))
              )}
            </TableBody>
          </Table>
        </div>
      </Card>
    </>
  )
}

/** Przyjęta ilość; różna od dokumentu na bursztynowo, z różnicą pod spodem. */
function ReceivedCell({ sent, received }: { sent: number; received: number | undefined }) {
  const value = received ?? sent
  const difference = value - sent
  return (
    <TableCell className={cn('text-right font-medium', difference !== 0 && 'bg-amber-50/70 dark:bg-amber-500/10')}>
      {formatQuantity(value)}
      {difference !== 0 && (
        <span className="block text-xs font-normal text-amber-800 dark:text-amber-300">
          {difference > 0 ? '+' : '−'}
          {formatQuantity(Math.abs(difference))}
        </span>
      )}
    </TableCell>
  )
}

const DOWNLOADS = [
  { format: 'proto', label: 'Protokół MM', hint: 'EAN z przyjętą ilością dla programu sklepu', icon: BarcodeIcon },
  { format: 'xlsx', label: 'Excel', hint: 'Ilość w dokumencie, przyjęta i różnica', icon: FileSpreadsheetIcon },
] as const

/** Pobranie pliku przyjęcia w przyjętych ilościach albo zapis PROTO6 w folderze programu sklepu. */
function TransferDownloads({ storeId, transferId }: { storeId: string; transferId: string }) {
  const protoFolder = useProtoFolder(storeId)
  const [pending, setPending] = useState(false)
  const folder = useSavedFolder(protoFolder.key)

  const run = async (action: () => Promise<void>) => {
    setPending(true)
    try {
      await action()
    } catch (error) {
      toast.error(error instanceof ApiError ? error.message : 'Nie udało się pobrać pliku')
    } finally {
      setPending(false)
    }
  }

  const download = (format: 'proto' | 'xlsx') =>
    run(() =>
      downloadFile(
        incomingTransferExportPath(storeId, transferId, format),
        format === 'proto' ? 'przyjecie.Traite0' : 'przyjecie.xlsx',
      ),
    )

  // Bez wybranego folderu najpierw okno wyboru (zapamiętane na kolejne razy), potem zapis.
  const saveToFolder = () =>
    run(async () => {
      if (!folder.name) {
        if (protoFolder.suggestedPath) navigator.clipboard?.writeText(protoFolder.suggestedPath).catch(() => {})
        if (!(await folder.pick())) return
      }
      const path = incomingTransferExportPath(storeId, transferId, 'proto')
      await saveApiFileToFolder(protoFolder.key, path, 'przyjecie.Traite0')
      toast.success('Zapisano protokół MM')
    })

  return (
    <DropdownMenu>
      <DropdownMenuTrigger render={<Button variant="outline" loading={pending} />}>
        <DownloadIcon />
        Pobierz
      </DropdownMenuTrigger>
      <DropdownMenuContent align="end" className="w-64">
        {DOWNLOADS.map(({ format, label, hint, icon: Icon }) => (
          <DropdownMenuItem key={format} onClick={() => download(format)} className="items-start gap-2.5 py-2">
            <Icon className="mt-0.5" />
            <span className="grid">
              <span>{label}</span>
              <span className="text-xs text-muted-foreground">{hint}</span>
            </span>
          </DropdownMenuItem>
        ))}
        {folderSavingSupported && (
          <>
            <DropdownMenuSeparator />
            <DropdownMenuItem onClick={saveToFolder} className="items-start gap-2.5 py-2">
              <FolderInputIcon className="mt-0.5" />
              <span className="grid">
                <span>{folder.name ? `Zapisz protokół MM w ${folder.name}` : 'Zapisz protokół MM w folderze…'}</span>
                <span className="text-xs text-muted-foreground">
                  {folder.name ? 'Folder zapamiętany w przeglądarce' : 'Wybierz folder raz (ścieżka jest w schowku)'}
                </span>
              </span>
            </DropdownMenuItem>
          </>
        )}
      </DropdownMenuContent>
    </DropdownMenu>
  )
}

const formatOptional = (value: number | null, format: (value: number) => string) =>
  value == null ? '–' : format(value)
