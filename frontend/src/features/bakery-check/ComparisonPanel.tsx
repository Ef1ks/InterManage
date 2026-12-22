import { useState } from 'react'
import { useQueryClient } from '@tanstack/react-query'
import { Link2Icon } from 'lucide-react'

import { Button } from '@/components/ui/button'
import { Table, TableBody, TableCell, TableFooter, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import { useBakeryComparison } from '@/features/bakery-check/api'
import { LinkArticleDialog, type LinkTarget } from '@/features/data-entry/LinkArticleDialog'
import { emptyRow } from '@/features/data-entry/rows'
import { formatMoney, formatPrice, formatQuantity } from '@/features/documents/format'
import { ArticleStatsButton } from '@/features/sales/ArticleStatsButton'
import type { BakeryComparison, BakeryComparisonRow, BakeryRowStatus } from '@/lib/types'
import { cn } from '@/lib/utils'
import { LoadingPanel } from '@/components/LoadingPanel'

const STATUS: Record<BakeryRowStatus, { label: string; className: string }> = {
  OK: { label: 'Zgodne', className: 'bg-emerald-200 text-emerald-950 dark:bg-emerald-900 dark:text-emerald-50' },
  WZ: { label: 'WZ inne niż bon', className: 'bg-red-200 text-red-950 dark:bg-red-900 dark:text-red-50' },
  RETURN: {
    label: 'Zwrot inny niż korekta',
    className: 'bg-orange-200 text-orange-950 dark:bg-orange-900 dark:text-orange-50',
  },
  BON: { label: 'Bon inny niż faktura', className: 'bg-amber-200 text-amber-950 dark:bg-amber-900 dark:text-amber-50' },
  NO_ARTICLE: { label: 'Bez artykułu', className: 'bg-amber-200 text-amber-950 dark:bg-amber-900 dark:text-amber-50' },
}

const quantity = (value: number | null) => (value === null ? '–' : formatQuantity(value))
const signed = (value: number | null) =>
  value === null ? '–' : value > 0 ? `+${formatQuantity(value)}` : formatQuantity(value)

/**
 * Na dole weryfikacji: zakup z WZ kontra bon (faktura wprowadzona do systemu sklepu, bez korekt) i zwrot dopisany na WZ
 * kontra korekta od dostawcy. Korekt nic nie odlicza, każda liczba stoi w swojej kolumnie. Dostawca, który rozlicza
 * zwroty na WZ albo na fakturze (ustawienie dla każdego dnia tygodnia), nie daje za nie korekty: wtedy zakup z WZ jest
 * po odliczeniu zwrotu, widać zwrot z poprzedniej faktury i ten, który odliczy następna, a z korektą porównuje się
 * tylko zwrot z WZ rozliczanych korektą.
 */
export function ComparisonPanel({ storeId, checkId }: { storeId: string; checkId: string }) {
  const { data, isPending, isError, refetch } = useBakeryComparison(storeId, checkId)
  const queryClient = useQueryClient()
  const [onlyDifferences, setOnlyDifferences] = useState(false)
  const [target, setTarget] = useState<LinkTarget | null>(null)

  if (isPending) return <LoadingPanel className="h-32 rounded-xl" />
  if (isError) {
    return (
      <p className="text-sm text-destructive">
        Nie udało się policzyć podsumowania.{' '}
        <Button variant="link" className="h-auto p-0" onClick={() => refetch()}>
          Spróbuj ponownie
        </Button>
      </p>
    )
  }

  const settled = data.settledReturns
  const correction = data.correctionReturns
  const columns = 9 + (settled ? 3 : 0) + (correction ? 3 : 0)
  const rows = onlyDifferences ? data.rows.filter((row) => row.status !== 'OK') : data.rows
  const entered = data.rows.some((row) => row.wzQuantity !== 0 || row.returnQuantity !== 0)
  const statusLabel = (status: BakeryRowStatus) =>
    status === 'WZ' && !data.hasBon ? 'WZ inne niż faktura' : STATUS[status].label

  const link = (row: BakeryComparisonRow) =>
    setTarget({
      row: {
        ...emptyRow(),
        ean: row.linkCode ?? row.name ?? '',
        invoiceName: row.name,
        name: row.name ?? '',
        unitNet: row.price,
        invoiceUnit: row.invoiceUnit,
      },
      sellerNip: data.sellerNip,
      sellerName: data.sellerName,
    })

  const refresh = () => {
    setTarget(null)
    void queryClient.invalidateQueries({ queryKey: ['stores', storeId, 'bakery-checks', 'check', checkId] })
  }

  return (
    <div className="grid gap-4">
      <Notices data={data} entered={entered} />

      <dl className="grid grid-cols-2 gap-x-6 gap-y-3 rounded-xl border bg-card px-4 py-3 lg:grid-cols-3 2xl:grid-cols-6">
        <Total
          label="Zakup z WZ"
          value={data.totals.wzValue}
          note={settled ? 'po odliczeniu zwrotu, w cenach z faktury' : 'w cenach z faktury'}
        />
        <Total
          label={data.hasBon ? 'Zakup z bonu' : 'Zakup z faktury'}
          value={data.hasBon ? data.totals.bonValue : data.totals.invoiceValue}
          note={data.hasBon ? `faktura KSeF ${formatMoney(data.totals.invoiceValue)} zł` : 'bonu jeszcze nie ma'}
        />
        <Total
          label={data.hasBon ? 'Różnica WZ i bonu' : 'Różnica WZ i faktury'}
          value={data.totals.differenceValue}
          note={`pozycji do sprawdzenia: ${data.totals.differences}`}
          alert={data.totals.differenceValue !== 0}
        />
        {settled && (
          <>
            <Total
              label="Zwrot odliczony"
              value={data.totals.settledReturnValue}
              note={
                data.totals.previousReturnValue !== 0
                  ? `w tym z poprzedniej faktury ${formatMoney(data.totals.previousReturnValue)} zł`
                  : 'na tej fakturze'
              }
            />
            <Total
              label="Zwrot na następną fakturę"
              value={data.totals.nextReturnValue}
              note="odliczy go następna faktura"
            />
          </>
        )}
        {correction && (
          <Total label="Zwrot do korekty" value={data.totals.returnValue} note="dopisany długopisem na WZ" />
        )}
        <Total label="Korekty od dostawcy" value={data.totals.correctionValue} />
        {correction && (
          <Total
            label="Zwrot bez korekty"
            value={data.totals.returnDifferenceValue}
            note="zwrot do korekty + korekty"
            alert={data.totals.returnDifferenceValue !== 0}
          />
        )}
      </dl>

      {data.rows.length > 0 && (
        <>
          <div className="flex justify-end">
            <Button
              variant={onlyDifferences ? 'secondary' : 'outline'}
              size="sm"
              onClick={() => setOnlyDifferences(!onlyDifferences)}
            >
              Tylko różnice
            </Button>
          </div>
          <div className="overflow-x-auto rounded-xl border bg-card">
            <Table>
              <TableHeader>
                <TableRow>
                  <TableHead>Artykuł</TableHead>
                  <TableHead>Status</TableHead>
                  <TableHead className="text-right">Zakup z WZ</TableHead>
                  {settled && (
                    <>
                      <TableHead className="text-right">Zwrot odliczony</TableHead>
                      <TableHead className="text-right">Po zwrocie</TableHead>
                    </>
                  )}
                  <TableHead className="text-right">Bon</TableHead>
                  <TableHead className="text-right">Faktura</TableHead>
                  <TableHead className="text-right">Różnica</TableHead>
                  {settled && <TableHead className="text-right">Zwrot na następną</TableHead>}
                  {correction && <TableHead className="text-right">Zwrot do korekty</TableHead>}
                  <TableHead className="text-right">Korekta</TableHead>
                  {correction && <TableHead className="text-right">Zwrot bez korekty</TableHead>}
                  <TableHead className="text-right">Cena netto</TableHead>
                  <TableHead className="text-right">Różnica zł</TableHead>
                  {correction && <TableHead className="text-right">Zwrot bez korekty zł</TableHead>}
                </TableRow>
              </TableHeader>
              <TableBody>
                {rows.map((row) => (
                  <TableRow key={row.key}>
                    <TableCell className="max-w-72">
                      <span className="flex items-center gap-1">
                        <span className="min-w-0 truncate font-medium" title={row.name ?? undefined}>
                          {row.name}
                        </span>
                        {row.itm8 && <ArticleStatsButton article={{ itm8: row.itm8, name: row.name, ean: row.ean }} />}
                      </span>
                      <span className="block truncate text-xs text-muted-foreground tabular-nums">
                        {row.ean ?? row.linkCode}
                      </span>
                    </TableCell>
                    <TableCell>
                      {row.status === 'NO_ARTICLE' ? (
                        <Button variant="outline" size="sm" onClick={() => link(row)}>
                          <Link2Icon />
                          Przypisz do artykułu
                        </Button>
                      ) : (
                        <span
                          className={cn(
                            'inline-block rounded-md px-2 py-0.5 text-xs font-medium whitespace-nowrap',
                            STATUS[row.status].className,
                          )}
                        >
                          {statusLabel(row.status)}
                        </span>
                      )}
                    </TableCell>
                    <TableCell className="text-right tabular-nums">{quantity(row.wzQuantity)}</TableCell>
                    {settled && (
                      <>
                        <TableCell className="text-right tabular-nums">
                          {row.settledReturn ? quantity(row.settledReturn) : ''}
                          {row.previousReturn ? (
                            <span className="block text-xs text-muted-foreground">
                              w tym z poprz. {quantity(row.previousReturn)}
                            </span>
                          ) : null}
                        </TableCell>
                        <TableCell className="text-right font-medium tabular-nums">
                          {quantity(row.wzPurchase)}
                        </TableCell>
                      </>
                    )}
                    <TableCell className="text-right tabular-nums">{quantity(row.bonQuantity)}</TableCell>
                    <TableCell className="text-right tabular-nums">{quantity(row.invoiceQuantity)}</TableCell>
                    <TableCell className="text-right font-medium tabular-nums">
                      {row.difference ? signed(row.difference) : ''}
                    </TableCell>
                    {settled && (
                      <TableCell className="text-right tabular-nums">
                        {row.nextReturn ? quantity(row.nextReturn) : ''}
                      </TableCell>
                    )}
                    {correction && (
                      <TableCell className="text-right tabular-nums">
                        {row.correctionReturn ? quantity(row.correctionReturn) : ''}
                      </TableCell>
                    )}
                    <TableCell className="text-right tabular-nums">
                      {row.correctionQuantity ? signed(row.correctionQuantity) : ''}
                    </TableCell>
                    {correction && (
                      <TableCell className="text-right font-medium tabular-nums">
                        {row.returnDifference ? signed(row.returnDifference) : ''}
                      </TableCell>
                    )}
                    <TableCell className="text-right tabular-nums">{formatPrice(row.price)}</TableCell>
                    <TableCell className="text-right font-medium tabular-nums">
                      {row.differenceValue ? formatMoney(row.differenceValue) : ''}
                    </TableCell>
                    {correction && (
                      <TableCell className="text-right font-medium tabular-nums">
                        {row.returnDifferenceValue ? formatMoney(row.returnDifferenceValue) : ''}
                      </TableCell>
                    )}
                  </TableRow>
                ))}
              </TableBody>
              <TableFooter>
                <TableRow>
                  <TableCell colSpan={columns - (correction ? 2 : 1)} className="font-medium">
                    Razem
                  </TableCell>
                  <TableCell className="text-right font-semibold tabular-nums">
                    {formatMoney(data.totals.differenceValue)}
                  </TableCell>
                  {correction && (
                    <TableCell className="text-right font-semibold tabular-nums">
                      {formatMoney(data.totals.returnDifferenceValue)}
                    </TableCell>
                  )}
                </TableRow>
              </TableFooter>
            </Table>
          </div>
        </>
      )}

      <LinkArticleDialog
        storeId={storeId}
        target={target}
        onClose={() => setTarget(null)}
        onLinked={refresh}
        onUnlinked={refresh}
        inTable={new Set()}
        lastSaleDate={null}
      />
    </div>
  )
}

function Total({ label, value, note, alert }: { label: string; value: number | null; note?: string; alert?: boolean }) {
  return (
    <div className="min-w-0">
      <dt className="text-xs text-muted-foreground">{label}</dt>
      <dd className={cn('text-lg font-semibold tabular-nums', alert && 'text-destructive')}>
        {value === null ? '–' : `${formatMoney(value)} zł`}
      </dd>
      {note && <dd className="truncate text-xs text-muted-foreground tabular-nums">{note}</dd>}
    </div>
  )
}

function Notices({ data, entered }: { data: BakeryComparison; entered: boolean }) {
  const notices = [
    !entered && 'Wpisz ilości i zwroty z dokumentów WZ, a podsumowanie pokaże różnice.',
    data.pendingCorrections > 0 &&
      `Korekty tego dostawcy bez odczytanego XML: ${data.pendingCorrections}. Mogą dotyczyć tej faktury, odczytają się same w ciągu kilkunastu minut.`,
    ...data.unavailable.map((item) => `Faktura ${item.invoiceNumber} nie weszła do podsumowania: ${item.reason}`),
  ].filter((notice) => notice !== false)
  if (notices.length === 0) return null
  return (
    <ul className="grid gap-1 rounded-xl bg-amber-200 px-4 py-3 text-sm text-amber-950 dark:bg-amber-900 dark:text-amber-50">
      {notices.map((notice) => (
        <li key={notice}>{notice}</li>
      ))}
    </ul>
  )
}
