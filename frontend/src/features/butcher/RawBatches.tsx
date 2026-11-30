import { useMemo, useState } from 'react'
import { Link } from 'react-router'
import { toast } from 'sonner'

import { SearchInput } from '@/components/SearchInput'
import { TableSkeletonRows } from '@/components/TableSkeleton'
import { Button } from '@/components/ui/button'
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import { useCan } from '@/features/auth/api'
import { useRawBatches, useSetSupplierNumber, useSupplierNumbers } from '@/features/butcher/api'
import { recipePaths } from '@/features/deli-recipes/api'
import { matchesText } from '@/features/deli-recipes/format'
import { meatPaths } from '@/features/meat/api'
import { ApiError } from '@/lib/api'
import { formatShortDate } from '@/lib/dates'
import type { MeatSupplierNumber, StoreSummary } from '@/lib/types'

/**
 * Bieżące partie surowca: każdy składnik receptur z partią najnowszego przyjęcia (Zakup mięsa) do dziś, nowsza
 * dostawa zastępuje starszą. Pod spodem własne numery dostawców w numerze partii.
 */
export function RawBatches({ store }: { store: StoreSummary }) {
  const { data, isPending, isError, refetch } = useRawBatches(store.id)
  const [query, setQuery] = useState('')
  const batches = useMemo(() => data ?? [], [data])
  const visible = batches.filter((batch) =>
    matchesText(`${batch.name} ${batch.productName ?? ''} ${batch.batchNumber ?? ''}`, query),
  )
  const missing = batches.filter((batch) => !batch.batchNumber).length

  return (
    <div className="space-y-8">
      <section className="space-y-3">
        <div className="flex flex-wrap items-end justify-between gap-3">
          <div>
            <h2 className="text-base font-semibold">
              Składniki receptur{' '}
              <span className="font-normal text-muted-foreground tabular-nums">{batches.length}</span>
            </h2>
            <p className="mt-0.5 max-w-2xl text-sm text-muted-foreground">
              Partia to najnowsze przyjęcie artykułu w{' '}
              <Link to={meatPaths.deliveries} className="underline underline-offset-2">
                Zakupie mięsa
              </Link>
              : data/numer dostawcy, a przy kolejnej dostawie tego dnia data/numer dostawcy/numer dostawy. Składnik bez
              artykułu przypnij w{' '}
              <Link to={recipePaths.ingredients} className="underline underline-offset-2">
                Recepturach
              </Link>
              .
            </p>
          </div>
          <SearchInput value={query} onChange={setQuery} placeholder="Szukaj składnika" className="w-full sm:w-72" />
        </div>
        {missing > 0 && (
          <p className="rounded-lg bg-amber-200 px-3.5 py-2.5 text-sm text-amber-950 dark:bg-amber-900 dark:text-amber-50">
            {missing} składników nie ma jeszcze partii: na karcie będą jako „brak partii”.
          </p>
        )}
        <div className="overflow-x-auto rounded-xl border bg-card">
          <Table>
            <TableHeader>
              <TableRow>
                <TableHead>Składnik</TableHead>
                <TableHead>Artykuł</TableHead>
                <TableHead>Partia</TableHead>
                <TableHead>Przyjęcie</TableHead>
                <TableHead className="text-right">W wyrobach</TableHead>
              </TableRow>
            </TableHeader>
            <TableBody>
              {isPending && <TableSkeletonRows columns={5} />}
              {isError && (
                <TableRow>
                  <TableCell colSpan={5} className="py-8 text-center text-sm text-muted-foreground">
                    Nie udało się wczytać partii.{' '}
                    <Button variant="link" className="h-auto p-0" onClick={() => refetch()}>
                      Spróbuj ponownie
                    </Button>
                  </TableCell>
                </TableRow>
              )}
              {!isPending && visible.length === 0 && (
                <TableRow>
                  <TableCell colSpan={5} className="py-10 text-center text-sm text-muted-foreground">
                    {batches.length === 0 ? 'Receptury nie mają jeszcze składników.' : 'Nic nie pasuje.'}
                  </TableCell>
                </TableRow>
              )}
              {visible.map((batch) => (
                <TableRow key={batch.nameKey}>
                  <TableCell className="font-medium">
                    {batch.name}
                    {batch.meat && <span className="ml-2 text-xs font-normal text-muted-foreground">mięso</span>}
                  </TableCell>
                  <TableCell className="text-sm">
                    {batch.productName ?? (
                      <span className="rounded-md bg-amber-200 px-1.5 py-0.5 text-xs font-medium text-amber-950 dark:bg-amber-900 dark:text-amber-50">
                        bez artykułu
                      </span>
                    )}
                  </TableCell>
                  <TableCell className="font-medium tabular-nums">
                    {batch.batchNumber ?? (
                      <span className="rounded-md bg-red-200 px-1.5 py-0.5 text-xs font-medium text-red-950 dark:bg-red-900 dark:text-red-50">
                        brak partii
                      </span>
                    )}
                  </TableCell>
                  <TableCell className="text-sm text-muted-foreground">
                    {batch.deliveryId ? (
                      <Link to={meatPaths.delivery(batch.deliveryId)} className="hover:underline">
                        {formatShortDate(batch.deliveryDate!)} · {batch.supplierName} · {batch.documentNumber}
                      </Link>
                    ) : (
                      '–'
                    )}
                  </TableCell>
                  <TableCell className="text-right tabular-nums">{batch.recipeCount}</TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </div>
      </section>

      <SupplierNumbers storeId={store.id} />
    </div>
  )
}

function SupplierNumbers({ storeId }: { storeId: string }) {
  const canEdit = useCan('BUTCHER_PRODUCTION', 'EDIT')
  const { data, isPending } = useSupplierNumbers(storeId)
  return (
    <section className="space-y-3">
      <div>
        <h2 className="text-base font-semibold">Numery dostawców w partii</h2>
        <p className="mt-0.5 max-w-2xl text-sm text-muted-foreground">
          Dostawca dostaje kolejny numer przy pierwszym przyjęciu. Zmiana numeru dotyczy kolejnych przyjęć, zapisane
          partie zostają (są już na wydrukowanych kartach).
        </p>
      </div>
      <div className="overflow-hidden rounded-xl border bg-card sm:max-w-xl">
        <Table>
          <TableHeader>
            <TableRow>
              <TableHead className="w-28">Numer</TableHead>
              <TableHead>Dostawca</TableHead>
            </TableRow>
          </TableHeader>
          <TableBody>
            {isPending && <TableSkeletonRows columns={2} />}
            {data?.length === 0 && (
              <TableRow>
                <TableCell colSpan={2} className="py-8 text-center text-sm text-muted-foreground">
                  Numery pojawią się przy pierwszych przyjęciach.
                </TableCell>
              </TableRow>
            )}
            {data?.map((number) => (
              <NumberRow key={number.supplierId} storeId={storeId} number={number} canEdit={canEdit} />
            ))}
          </TableBody>
        </Table>
      </div>
    </section>
  )
}

function NumberRow({ storeId, number, canEdit }: { storeId: string; number: MeatSupplierNumber; canEdit: boolean }) {
  const setNumber = useSetSupplierNumber(storeId)
  const [value, setValue] = useState(String(number.number))

  const commit = () => {
    const parsed = Number(value)
    if (!Number.isInteger(parsed) || parsed < 1 || parsed > 9999) {
      setValue(String(number.number))
      toast.error('Numer od 1 do 9999')
      return
    }
    if (parsed === number.number) return
    const previous = number.number
    setNumber.mutate(
      { supplierId: number.supplierId, number: parsed },
      {
        onSuccess: () =>
          toast.success(`${number.supplierName}: numer ${parsed}`, {
            action: {
              label: 'Cofnij',
              onClick: () => setNumber.mutate({ supplierId: number.supplierId, number: previous }),
            },
          }),
        onError: (error) => {
          setValue(String(previous))
          toast.error(error instanceof ApiError ? error.message : 'Nie udało się zmienić numeru')
        },
      },
    )
  }

  return (
    <TableRow>
      <TableCell>
        <input
          inputMode="numeric"
          aria-label={`Numer dostawcy ${number.supplierName}`}
          value={value}
          disabled={!canEdit || setNumber.isPending}
          onChange={(event) => setValue(event.target.value)}
          onBlur={commit}
          onKeyDown={(event) => event.key === 'Enter' && event.currentTarget.blur()}
          className="h-9 w-20 rounded-md border border-input bg-background px-2.5 text-right font-medium tabular-nums outline-none focus-visible:border-ring focus-visible:ring-3 focus-visible:ring-ring/30 disabled:opacity-60 dark:bg-input/30"
        />
      </TableCell>
      <TableCell>
        {number.supplierName}
        {number.supplierCode && (
          <span className="ml-2 text-xs text-muted-foreground tabular-nums">kod {number.supplierCode}</span>
        )}
      </TableCell>
    </TableRow>
  )
}
