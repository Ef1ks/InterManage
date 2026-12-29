import { useState } from 'react'
import { ChevronRightIcon } from 'lucide-react'
import { useSearchParams } from 'react-router'

import { FullPageMessage } from '@/components/FullPageMessage'
import { LoadingPanel } from '@/components/LoadingPanel'
import { Card } from '@/components/ui/card'
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import { countFormat } from '@/features/documents/format'
import type { InventoryNomenclature } from '@/lib/types'
import { cn } from '@/lib/utils'

import { useInventoryNomenclatures } from './api'
import { differenceTone, signedMoney } from './difference'

/** Wynik całej inwentury według rejonów i rodzin; kliknięcie nazwy pokazuje jej artykuły w Różnicach. */
export function InventoryNomenclatures({ storeId, inventoryId }: { storeId: string; inventoryId: string }) {
  const results = useInventoryNomenclatures(storeId, inventoryId)
  const [, setParams] = useSearchParams()
  const [open, setOpen] = useState<ReadonlySet<string>>(new Set())

  const toggle = (code: string) =>
    setOpen((current) => {
      const next = new Set(current)
      if (!next.delete(code)) next.add(code)
      return next
    })
  const show = (code: string, uncounted = false) =>
    setParams(uncounted ? { widok: 'artykuly', nom: code, zakres: 'niepoliczone' } : { widok: 'artykuly', nom: code })

  if (results.isPending) return <LoadingPanel className="h-60 rounded-xl" />
  if (results.isError) {
    return (
      <FullPageMessage
        title="Nie udało się wczytać nomenklatur"
        action={{ label: 'Spróbuj ponownie', onClick: () => results.refetch() }}
        inline
      />
    )
  }
  if (results.data.length === 0) {
    return (
      <FullPageMessage
        title="Nie ma jeszcze czego porównać"
        description="Wynik pojawi się po wgraniu listy albo kartoteki."
        inline
      />
    )
  }
  return (
    <div className="grid gap-2">
      <p className="text-sm text-muted-foreground">
        Brak i nadwyżka są z policzonych artykułów, w cenach zakupu netto. Kliknij nazwę, żeby zobaczyć artykuły.
      </p>
      <Card className="gap-0 overflow-hidden p-0">
        <Table>
          <TableHeader>
            <TableRow>
              <TableHead>Nomenklatura</TableHead>
              <TableHead className="text-right max-sm:hidden">Policzone</TableHead>
              <TableHead className="text-right">Niepoliczone</TableHead>
              <TableHead className="text-right max-md:hidden">Brakuje, zł</TableHead>
              <TableHead className="text-right max-md:hidden">Nadwyżka, zł</TableHead>
              <TableHead className="text-right">Razem, zł</TableHead>
            </TableRow>
          </TableHeader>
          <TableBody>
            {results.data.flatMap((region) => {
              const expanded = region.code !== null && open.has(region.code)
              return [
                <Row
                  key={region.code ?? 'brak'}
                  result={region}
                  expanded={expanded}
                  onToggle={region.code ? () => toggle(region.code as string) : undefined}
                  onShow={show}
                />,
                ...(expanded
                  ? region.families.map((family) => (
                      <Row key={family.code ?? `${region.code}-brak`} result={family} family onShow={show} />
                    ))
                  : []),
              ]
            })}
          </TableBody>
        </Table>
      </Card>
    </div>
  )
}

const LINK =
  'cursor-pointer rounded-sm underline-offset-4 outline-none hover:underline focus-visible:ring-3 focus-visible:ring-ring/40'

function Row({
  result,
  family = false,
  expanded = false,
  onToggle,
  onShow,
}: {
  result: InventoryNomenclature
  family?: boolean
  expanded?: boolean
  onToggle?: () => void
  onShow: (code: string, uncounted?: boolean) => void
}) {
  const { code, name } = result
  return (
    <TableRow className={cn(!family && 'font-medium')}>
      <TableCell className="whitespace-normal">
        <span className={cn('flex items-center gap-1.5', family && 'pl-8')}>
          {!family && (
            <button
              type="button"
              disabled={!onToggle}
              aria-expanded={onToggle ? expanded : undefined}
              aria-label={expanded ? `Zwiń ${name}` : `Rozwiń ${name}`}
              onClick={onToggle}
              className="grid size-7 shrink-0 cursor-pointer place-items-center rounded-md outline-none hover:bg-muted focus-visible:ring-3 focus-visible:ring-ring/40 disabled:invisible"
            >
              <ChevronRightIcon
                aria-hidden
                className={cn('size-4 transition-transform duration-150 ease-snappy', expanded && 'rotate-90')}
              />
            </button>
          )}
          {code ? (
            <button type="button" className={cn(LINK, 'text-left')} onClick={() => onShow(code)}>
              <span className="text-muted-foreground tabular-nums">{code}</span> {name}
            </button>
          ) : (
            name
          )}
        </span>
      </TableCell>
      <TableCell className="text-right tabular-nums max-sm:hidden">{countFormat.format(result.counted)}</TableCell>
      <TableCell className="text-right tabular-nums">
        {code && result.uncounted > 0 ? (
          <button type="button" className={LINK} onClick={() => onShow(code, true)}>
            {countFormat.format(result.uncounted)}
          </button>
        ) : (
          countFormat.format(result.uncounted)
        )}
        {result.uncounted > 0 && (
          <span className="block text-xs font-normal text-muted-foreground">
            {signedMoney(result.uncountedValue)} zł
          </span>
        )}
      </TableCell>
      <Money value={result.shortValue} className="max-md:hidden" />
      <Money value={result.overValue} className="max-md:hidden" />
      <Money value={result.netValue} className="font-semibold" />
    </TableRow>
  )
}

function Money({ value, className }: { value: number; className?: string }) {
  return (
    <TableCell className={cn('text-right tabular-nums', differenceTone(value), className)}>
      {signedMoney(value)}
    </TableCell>
  )
}
