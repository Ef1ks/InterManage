import { useState } from 'react'
import { PlusIcon } from 'lucide-react'
import { Link } from 'react-router'

import { DateField } from '@/components/form'
import { HowTo } from '@/components/HowTo'
import { TableSkeletonRows } from '@/components/TableSkeleton'
import { Button } from '@/components/ui/button'
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import { useCan } from '@/features/auth/api'
import { butcherPaths, formPdfPath, registerPdfPath, useButcherCards } from '@/features/butcher/api'
import { FormRecipesButton } from '@/features/butcher/FormRecipesButton'
import { PdfButtons } from '@/features/deli-production/PdfButtons'
import { formatNumber } from '@/features/deli-recipes/format'
import { addDays, formatShortDate, todayIso } from '@/lib/dates'
import type { StoreSummary } from '@/lib/types'

const dateTime = new Intl.DateTimeFormat('pl-PL', { dateStyle: 'short', timeStyle: 'short' })

/** Karty sklepu z okresu, od najnowszej; nad nimi formularz do wydruku i nowa karta. */
export function ButcherCardsList({ store }: { store: StoreSummary }) {
  const canEdit = useCan('BUTCHER_PRODUCTION', 'EDIT')
  const [from, setFrom] = useState(() => addDays(todayIso(), -30))
  const [to, setTo] = useState(todayIso)
  const { data: cards, isPending, isError, refetch } = useButcherCards(store.id, from, to)

  return (
    <div className="space-y-5">
      <HowTo
        id="butcher-cards"
        title="Jak zrobić kartę HACCP"
        steps={[
          'W „Wyroby na formularzu” zaznacz, co teraz robicie, i wydrukuj formularz: wyroby alfabetycznie, z kodami do zeskanowania.',
          'Przy produkcji wpisuj długopisem datę i ilość gotowego wyrobu (kg).',
          'Kliknij „Nowa karta”, zeskanuj kody zaznaczonych wyrobów i wpisz ilości: liczba, Enter, liczba, Enter.',
          'Po zapisie karta sama liczy z receptury, ile mięsa i przypraw zeszło, z numerami partii z przyjęć.',
          'Wydrukuj rejestr produkcji i protokoły przekazania do działu wędlin.',
        ]}
      />
      <section className="flex flex-wrap items-center justify-between gap-x-6 gap-y-4 rounded-xl border bg-card p-5">
        <div className="min-w-0">
          <h2 className="text-base font-semibold">Formularz do uzupełnienia</h2>
          <p className="mt-0.5 text-sm text-muted-foreground">
            Kartka A4 z zaznaczonymi wyrobami z receptur: nazwa, puste pole na ilość gotowego wyrobu i kod kreskowy.
            Wyrobów, których teraz nie robicie, nie trzeba drukować.
          </p>
        </div>
        <div className="flex flex-wrap items-center gap-2">
          <FormRecipesButton storeId={store.id} canEdit={canEdit} />
          <PdfButtons path={formPdfPath(store.id)} fileName="formularz-karty-haccp.pdf" printLabel="Drukuj formularz" />
          {canEdit && (
            <Button size="xl" nativeButton={false} render={<Link to={butcherPaths.create} />}>
              <PlusIcon />
              Nowa karta
            </Button>
          )}
        </div>
      </section>

      <section className="space-y-3">
        <div className="flex flex-wrap items-end justify-between gap-3">
          <h2 className="text-base font-semibold">
            Zapisane karty{' '}
            {cards && <span className="font-normal text-muted-foreground tabular-nums">{cards.length}</span>}
          </h2>
          <div className="grid w-full gap-2 sm:flex sm:w-auto">
            <DateField label="Od" value={from} onChange={setFrom} max={to} className="sm:w-64" />
            <DateField label="Do" value={to} onChange={setTo} min={from} className="sm:w-64" />
          </div>
        </div>

        <div className="overflow-hidden rounded-xl border bg-card">
          <Table>
            <TableHeader>
              <TableRow>
                <TableHead className="w-36">Data produkcji</TableHead>
                <TableHead className="text-right">Wyroby</TableHead>
                <TableHead className="text-right">Gotowy wyrób</TableHead>
                <TableHead>Partie</TableHead>
                <TableHead>Zapisał(a)</TableHead>
                <TableHead className="w-24">
                  <span className="sr-only">Wydruk</span>
                </TableHead>
              </TableRow>
            </TableHeader>
            <TableBody>
              {isPending && <TableSkeletonRows columns={6} />}
              {isError && (
                <TableRow>
                  <TableCell colSpan={6} className="py-8 text-center text-sm text-muted-foreground">
                    Nie udało się wczytać kart.{' '}
                    <Button variant="link" className="h-auto p-0" onClick={() => refetch()}>
                      Spróbuj ponownie
                    </Button>
                  </TableCell>
                </TableRow>
              )}
              {cards?.length === 0 && (
                <TableRow>
                  <TableCell colSpan={6} className="py-10 text-center text-sm text-muted-foreground">
                    W tym okresie nie zapisano kart HACCP.
                  </TableCell>
                </TableRow>
              )}
              {cards?.map((card) => (
                <TableRow key={card.id} className="relative cursor-pointer hover:bg-muted/50">
                  <TableCell className="font-medium tabular-nums">
                    <Link
                      to={butcherPaths.card(card.id)}
                      className="outline-none after:absolute after:inset-0 focus-visible:underline"
                    >
                      {formatShortDate(card.productionDate)}
                    </Link>
                  </TableCell>
                  <TableCell className="text-right tabular-nums">{card.lineCount}</TableCell>
                  <TableCell className="text-right tabular-nums">{formatNumber(card.productQuantity)} kg</TableCell>
                  <TableCell>
                    {card.missingBatches > 0 ? (
                      <span className="rounded-md bg-red-200 px-1.5 py-0.5 text-xs font-medium text-red-950 dark:bg-red-900 dark:text-red-50">
                        bez partii: {card.missingBatches}
                      </span>
                    ) : (
                      <span className="text-xs text-muted-foreground">komplet</span>
                    )}
                  </TableCell>
                  <TableCell className="text-sm text-muted-foreground">
                    {card.createdBy ?? '–'}
                    <span className="ml-1.5 tabular-nums">{dateTime.format(new Date(card.createdAt))}</span>
                  </TableCell>
                  <TableCell>
                    <PdfButtons
                      compact
                      path={registerPdfPath(store.id, card.id)}
                      fileName={`rejestr-produkcji-${card.productionDate}.pdf`}
                    />
                  </TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </div>
      </section>
    </div>
  )
}
