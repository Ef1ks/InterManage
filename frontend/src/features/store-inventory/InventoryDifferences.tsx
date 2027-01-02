import { useState } from 'react'
import { DownloadIcon, PencilIcon, PrinterIcon } from 'lucide-react'
import { useSearchParams } from 'react-router'
import { toast } from 'sonner'

import { MultiComboboxField, NomenclatureTreeField, SegmentedField, SelectField, TextField } from '@/components/form'
import { FullPageMessage } from '@/components/FullPageMessage'
import { LoadingPanel } from '@/components/LoadingPanel'
import { SearchInput } from '@/components/SearchInput'
import { Button } from '@/components/ui/button'
import { Card } from '@/components/ui/card'
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import { useCan } from '@/features/auth/api'
import { countFormat, formatQuantity, parseAmount } from '@/features/documents/format'
import { useSalesNomenclatures } from '@/features/sales/api'
import { ArticleStatsButton } from '@/features/sales/ArticleStatsButton'
import { ApiError, downloadFile, printFile } from '@/lib/api'
import type { CollectorFile, InventoryArticles, StoreInventory } from '@/lib/types'
import { useSearchParamText } from '@/lib/use-search-param-text'
import { cn } from '@/lib/utils'

import { inventoryPdfPath, useInventoryArticles, useInventoryFilterOptions, useUndoCorrection } from './api'
import { differenceTone, signedMoney, signedQuantity } from './difference'
import { fileLabel, shortTime } from './files'
import { CorrectQuantityDialog } from './CorrectQuantityDialog'
import {
  type Difference,
  filterQuery,
  type InventoryFilters,
  type Measure,
  readFilters,
  type Scope,
  type Sort,
  writeFilters,
} from './filters'

const SCOPES: { value: Scope; label: string }[] = [
  { value: 'COUNTED', label: 'Policzone' },
  { value: 'UNCOUNTED', label: 'Niepoliczone' },
  { value: 'ALL', label: 'Wszystkie' },
]
const DIFFERENCES: { value: Difference; label: string }[] = [
  { value: 'ANY', label: 'Dowolna' },
  { value: 'DIFFERENT', label: 'Niezgodne' },
  { value: 'SHORT', label: 'Brakuje' },
  { value: 'OVER', label: 'Nadwyżka' },
  { value: 'EQUAL', label: 'Zgodne' },
]
const MEASURES: { value: Measure; label: string }[] = [
  { value: 'VALUE', label: 'zł' },
  { value: 'QUANTITY', label: 'ilość' },
]
const SORTS: { value: Sort; label: string }[] = [
  { value: 'VALUE', label: 'Największa różnica w zł' },
  { value: 'QUANTITY', label: 'Największa różnica w ilości' },
  { value: 'NAME', label: 'Nazwa' },
]

/** Policzone obok stanu, z filtrami niezgodności; drukuje dokładnie to, co wybrane. */
export function InventoryDifferences({
  storeId,
  inventory,
  files,
}: {
  storeId: string
  inventory: StoreInventory
  files: CollectorFile[]
}) {
  const inventoryId = inventory.id
  const canEdit = useCan('INVENTORY_COUNT', 'EDIT') && !inventory.closedAt
  const [params, setParams] = useSearchParams()
  const filters = readFilters(params)
  const search = useSearchParamText('szukaj')
  const minimum = useSearchParamText('od')
  const query = filterQuery(filters, search.debounced, minimum.debounced)
  const articles = useInventoryArticles(storeId, inventoryId, query)
  const nomenclatures = useSalesNomenclatures(storeId)
  const options = useInventoryFilterOptions(storeId, inventoryId)
  const rows = articles.data?.pages.flatMap((page) => page.items) ?? []
  const first = articles.data?.pages[0]
  const amount = parseAmount(minimum.text)
  const filtered =
    filters.scope !== 'COUNTED' ||
    filters.difference !== 'ANY' ||
    filters.nomenclatures.length > 0 ||
    filters.brands.length > 0 ||
    filters.suppliers.length > 0 ||
    minimum.text !== '' ||
    search.text !== ''

  const update = (patch: Partial<InventoryFilters>) =>
    setParams((current) => writeFilters(current, { ...readFilters(current), ...patch }), { replace: true })
  const clear = () => {
    search.setText('')
    minimum.setText('')
    update({ scope: 'COUNTED', difference: 'ANY', nomenclatures: [], brands: [], suppliers: [] })
  }

  return (
    <div className="grid gap-4">
      <div className="grid gap-3">
        <div className="flex flex-wrap items-center gap-3">
          <SearchInput
            value={search.text}
            onChange={search.setText}
            placeholder="Szukaj po nazwie, EAN albo ITM8"
            className="w-full sm:w-80"
          />
          <SegmentedField
            label="Które artykuły"
            options={SCOPES}
            value={filters.scope}
            onChange={(scope) => update({ scope })}
            className="max-sm:w-full max-sm:[&>*]:flex-1 max-sm:[&>*]:justify-center"
          />
          <SegmentedField
            label="Różnica"
            options={DIFFERENCES}
            value={filters.difference}
            onChange={(difference) => update({ difference })}
            className="flex-wrap max-sm:w-full max-sm:[&>*]:flex-1 max-sm:[&>*]:justify-center"
          />
        </div>
        <div className="grid items-start gap-3 md:grid-cols-[auto_minmax(0,1fr)_minmax(0,16rem)]">
          <div className="flex items-start gap-2">
            <TextField
              label="Różnica co najmniej"
              inputMode="decimal"
              autoComplete="off"
              className="w-44"
              value={minimum.text}
              error={amount === undefined || (amount ?? 0) < 0 ? 'Wpisz liczbę, np. 50' : undefined}
              onChange={(event) => minimum.setText(event.target.value)}
            />
            <SegmentedField
              label="Różnica w złotych zakupu albo w ilości"
              size="field"
              options={MEASURES}
              value={filters.measure}
              onChange={(measure) => update({ measure })}
            />
          </div>
          <NomenclatureTreeField
            label="Nomenklatura"
            hideLabel
            options={nomenclatures.data}
            loading={nomenclatures.isPending}
            value={filters.nomenclatures}
            onChange={(codes) => update({ nomenclatures: codes })}
            placeholder="Nomenklatura: cały sklep"
          />
          <SelectField
            label="Kolejność"
            options={SORTS}
            value={filters.sort}
            onChange={(sort) => update({ sort: (sort || 'VALUE') as Sort })}
          />
        </div>
        <div className="grid items-start gap-3 md:grid-cols-2">
          <MultiComboboxField
            label="Ostatni dostawca"
            hideLabel
            options={toOptions(options.data?.suppliers)}
            value={filters.suppliers}
            onChange={(suppliers) => update({ suppliers })}
            commitDelay={500}
            placeholder="Ostatni dostawca: wszyscy"
          />
          <MultiComboboxField
            label="Marka"
            hideLabel
            options={toOptions(options.data?.brands)}
            value={filters.brands}
            onChange={(brands) => update({ brands })}
            commitDelay={500}
            placeholder="Marka: wszystkie"
          />
        </div>
      </div>

      {first && (
        <div className="flex flex-wrap items-end justify-between gap-3">
          <Summary total={first.total} summary={first.summary} />
          <div className="flex flex-wrap gap-2">
            {filtered && (
              <Button variant="ghost" onClick={clear}>
                Wyczyść filtry
              </Button>
            )}
            <PrintButtons
              path={inventoryPdfPath(storeId, inventoryId, query)}
              disabled={first.total === 0 || articles.isPlaceholderData}
            />
          </div>
        </div>
      )}

      {articles.isPending ? (
        <LoadingPanel className="h-60 rounded-xl" />
      ) : articles.isError ? (
        <FullPageMessage
          title="Nie udało się wczytać artykułów"
          action={{ label: 'Spróbuj ponownie', onClick: () => articles.refetch() }}
          inline
        />
      ) : rows.length === 0 ? (
        <FullPageMessage
          title={filtered ? 'Nic nie pasuje do filtrów' : 'Nie ma jeszcze policzonych artykułów'}
          description={
            filtered
              ? 'Artykuły niepoliczone ze stanem 0 pomijamy.'
              : 'Pokażą się po wgraniu listy. Niepoliczone zobaczysz w filtrze wyżej.'
          }
          action={filtered ? { label: 'Wyczyść filtry', onClick: clear } : undefined}
          inline
        />
      ) : (
        <Rows
          rows={rows}
          storeId={storeId}
          inventoryId={inventoryId}
          files={files}
          canEdit={canEdit}
          dimmed={articles.isPlaceholderData}
        />
      )}
      {articles.hasNextPage && (
        <Button
          variant="outline"
          className="justify-self-center"
          loading={articles.isFetchingNextPage}
          onClick={() => void articles.fetchNextPage()}
        >
          Pokaż więcej
        </Button>
      )}
    </div>
  )
}

const toOptions = (options: { value: string; label: string; count: number }[] = []) =>
  options.map((option) => ({ value: option.value, label: option.label, hint: countFormat.format(option.count) }))

function Summary({ total, summary }: { total: number; summary: InventoryArticles['summary'] }) {
  return (
    <dl className="flex flex-wrap gap-x-8 gap-y-2 tabular-nums">
      <Sum label="Artykułów" value={countFormat.format(total)} />
      <Sum
        label={`Brakuje (${countFormat.format(summary.shortCount)})`}
        value={`${signedMoney(summary.shortValue)} zł`}
        className={differenceTone(summary.shortValue)}
      />
      <Sum
        label={`Nadwyżka (${countFormat.format(summary.overCount)})`}
        value={`${signedMoney(summary.overValue)} zł`}
        className={differenceTone(summary.overValue)}
      />
      <Sum
        label="Razem, zakup netto"
        value={`${signedMoney(summary.netValue)} zł`}
        className={differenceTone(summary.netValue)}
      />
    </dl>
  )
}

function Sum({ label, value, className }: { label: string; value: string; className?: string }) {
  return (
    <div>
      <dt className="text-xs text-muted-foreground">{label}</dt>
      <dd className={cn('text-lg font-semibold tracking-tight', className)}>{value}</dd>
    </div>
  )
}

function PrintButtons({ path, disabled }: { path: string; disabled: boolean }) {
  const [pending, setPending] = useState<'print' | 'pdf' | null>(null)
  const run = async (action: 'print' | 'pdf') => {
    setPending(action)
    try {
      if (action === 'print') await printFile(path)
      else await downloadFile(path, 'roznice-inwentaryzacji.pdf')
    } catch (error) {
      toast.error(error instanceof ApiError ? error.message : 'Nie udało się przygotować wydruku')
    } finally {
      setPending(null)
    }
  }
  return (
    <>
      <Button
        variant="outline"
        disabled={disabled || pending !== null}
        loading={pending === 'pdf'}
        onClick={() => run('pdf')}
      >
        <DownloadIcon />
        PDF
      </Button>
      <Button disabled={disabled || pending !== null} loading={pending === 'print'} onClick={() => run('print')}>
        <PrinterIcon />
        Drukuj
      </Button>
    </>
  )
}

function Rows({
  rows,
  storeId,
  inventoryId,
  files,
  canEdit,
  dimmed,
}: {
  rows: InventoryArticles['items']
  storeId: string
  inventoryId: string
  files: CollectorFile[]
  canEdit: boolean
  dimmed: boolean
}) {
  const byId = new Map(files.map((file) => [file.id, file]))
  const [editing, setEditing] = useState<InventoryArticles['items'][number] | null>(null)
  const counts = (article: InventoryArticles['items'][number]) => (
    <Counts article={article} files={byId} storeId={storeId} inventoryId={inventoryId} canEdit={canEdit} />
  )
  const pencil = (article: InventoryArticles['items'][number]) =>
    canEdit && (
      <Button
        size="icon-sm"
        variant="ghost"
        aria-label={`Zmień ilość: ${article.name}`}
        title="Zmień ilość"
        onClick={() => setEditing(article)}
      >
        <PencilIcon />
      </Button>
    )
  return (
    <Card className={cn('gap-0 overflow-hidden p-0 transition-opacity duration-150', dimmed && 'opacity-60')}>
      <Table>
        <TableHeader>
          <TableRow>
            <TableHead>Artykuł</TableHead>
            <TableHead className="text-right max-sm:hidden">Stan</TableHead>
            <TableHead className="text-right max-sm:hidden">Policzono</TableHead>
            <TableHead className="text-right">Różnica</TableHead>
            <TableHead className="text-right max-sm:hidden">Zakup netto, zł</TableHead>
            <TableHead className="max-lg:hidden">Na listach</TableHead>
          </TableRow>
        </TableHeader>
        <TableBody>
          {rows.map((article) => (
            <TableRow key={article.code}>
              <TableCell className="whitespace-normal sm:min-w-52">
                <span className="flex items-center gap-1">
                  <span className="font-medium">{article.name}</span>
                  {article.itm8 && (
                    <ArticleStatsButton
                      article={{ itm8: article.itm8, name: article.name, ean: article.ean }}
                      storeId={storeId}
                    />
                  )}
                </span>
                <span className="block text-xs text-muted-foreground tabular-nums">{article.ean}</span>
                <span className="mt-1 flex items-center gap-1 text-sm tabular-nums sm:hidden">
                  Stan {formatQuantity(article.stock)},{' '}
                  {article.counted === null ? 'nie policzono' : `policzono ${formatQuantity(article.counted)}`}
                  {pencil(article)}
                </span>
                <div className="mt-1 text-xs lg:hidden">{counts(article)}</div>
              </TableCell>
              <TableCell className="text-right tabular-nums max-sm:hidden">{formatQuantity(article.stock)}</TableCell>
              <TableCell className="text-right tabular-nums max-sm:hidden">
                <span className="inline-flex items-center justify-end gap-1">
                  {article.counted === null ? (
                    <span className="rounded-md bg-amber-200 px-1.5 py-0.5 text-xs font-medium text-amber-950 dark:bg-amber-900/70 dark:text-amber-100">
                      Nie policzono
                    </span>
                  ) : (
                    <span className="font-semibold">{formatQuantity(article.counted)}</span>
                  )}
                  {pencil(article)}
                </span>
              </TableCell>
              <TableCell
                className={cn('text-right text-base font-semibold tabular-nums', differenceTone(article.difference))}
              >
                {signedQuantity(article.difference)}
                <span className="block text-xs font-normal sm:hidden">
                  {article.differenceValue === null ? 'brak ceny' : `${signedMoney(article.differenceValue)} zł`}
                </span>
              </TableCell>
              <TableCell className={cn('text-right tabular-nums max-sm:hidden', differenceTone(article.difference))}>
                {article.differenceValue === null ? (
                  <span className="text-muted-foreground">brak ceny</span>
                ) : (
                  signedMoney(article.differenceValue)
                )}
              </TableCell>
              <TableCell className="whitespace-normal max-lg:hidden">{counts(article)}</TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
      <CorrectQuantityDialog
        storeId={storeId}
        inventoryId={inventoryId}
        article={editing}
        onClose={() => setEditing(null)}
      />
    </Card>
  )
}

/** Ile policzono na której liście i co zmieniono ręcznie; cofnąć da się ostatnią zmianę. */
function Counts({
  article,
  files,
  storeId,
  inventoryId,
  canEdit,
}: {
  article: InventoryArticles['items'][number]
  files: Map<string, CollectorFile>
  storeId: string
  inventoryId: string
  canEdit: boolean
}) {
  const undo = useUndoCorrection(storeId, inventoryId)
  const { parts, corrections } = article
  if (parts.length + corrections.length === 0) return null
  return (
    <ul className="grid gap-0.5">
      {parts.map((part) => {
        const file = files.get(part.fileId)
        return (
          <li key={part.fileId} className="flex gap-2">
            <span className="min-w-10 shrink-0 text-right font-medium tabular-nums">
              {formatQuantity(part.quantity)}
            </span>
            <span className="text-muted-foreground">
              {file ? `${fileLabel(file)}, ${shortTime.format(new Date(file.loadedAt ?? file.createdAt))}` : 'lista'}
            </span>
          </li>
        )
      })}
      {corrections.map((correction, index) => (
        <li key={correction.id} className="flex gap-2">
          <span className="min-w-10 shrink-0 text-right font-medium tabular-nums">
            {signedQuantity(correction.change)}
          </span>
          <span className="text-muted-foreground">
            Zmiana ręczna: {correction.before === null ? 'nie policzono' : formatQuantity(correction.before)} →{' '}
            {formatQuantity(correction.after)}, {correction.createdBy},{' '}
            {shortTime.format(new Date(correction.createdAt))}
            {canEdit && index === corrections.length - 1 && (
              <Button
                size="xs"
                variant="link"
                className="ml-1 h-auto px-1"
                loading={undo.isPending}
                onClick={() =>
                  undo.mutate(correction.id, {
                    onSuccess: () => toast.success(`Cofnięto zmianę ilości: ${article.name}`),
                    onError: (error) =>
                      toast.error(error instanceof ApiError ? error.message : 'Brak połączenia z serwerem'),
                  })
                }
              >
                Cofnij
              </Button>
            )}
          </span>
        </li>
      ))}
    </ul>
  )
}
