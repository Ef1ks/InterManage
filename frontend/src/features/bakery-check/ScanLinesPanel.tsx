import { useState } from 'react'
import { ArrowRightIcon, ChevronDownIcon, LibraryIcon } from 'lucide-react'

import { SearchInput } from '@/components/SearchInput'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { CatalogListDialog } from '@/features/data-entry/CatalogListDialog'
import { formatQuantity } from '@/features/documents/format'
import { matchesSearch } from '@/lib/search'
import type { BakeryArticle, BakeryScanLine, BakeryScanMatch } from '@/lib/types'
import { cn } from '@/lib/utils'

/** Wybrany artykuł z listy WZ, z kartoteki (po ITM8, kafelek go pobiera) albo `null` = bez artykułu. */
export type ScanPick = BakeryArticle | { itm8: string } | null

const sourceLabel: Record<BakeryScanMatch, string> = {
  AI: 'automat',
  REMEMBERED: 'zapamiętane',
  MANUAL: 'wybrane ręcznie',
}

/**
 * Pozycje odczytane ze skanu WZ z artykułem, do którego trafiła ich ilość. Pozycję bez artykułu albo przypiętą
 * błędnie pracownik przypina tu sam; nazwa z WZ zostaje zapamiętana dla dostawcy.
 */
export function ScanLinesPanel({
  storeId,
  lines,
  articles,
  pending,
  onAssign,
}: {
  storeId: string
  lines: BakeryScanLine[]
  articles: BakeryArticle[]
  pending: string | null
  onAssign: (line: BakeryScanLine, pick: ScanPick) => void
}) {
  const unmatched = lines.filter((line) => line.article === null).length
  const [open, setOpen] = useState(unmatched > 0)
  const [picking, setPicking] = useState<BakeryScanLine | null>(null)

  return (
    <section className="mt-3 rounded-lg border">
      <button
        type="button"
        className="flex min-h-10 w-full items-center gap-2 rounded-lg px-3 py-2 text-left text-sm focus-visible:ring-3 focus-visible:ring-ring/30 focus-visible:outline-none"
        aria-expanded={open}
        onClick={() => setOpen((current) => !current)}
      >
        <ChevronDownIcon
          aria-hidden
          className={cn(
            'size-4 shrink-0 text-muted-foreground transition-transform duration-150 motion-reduce:transition-none',
            !open && '-rotate-90',
          )}
        />
        <span className="font-medium">Pozycje ze skanu</span>
        <span className="text-muted-foreground tabular-nums">{lines.length}</span>
        {unmatched > 0 && (
          <span className="rounded-md bg-amber-200 px-1.5 py-0.5 text-xs font-medium text-amber-950 tabular-nums dark:bg-amber-900 dark:text-amber-50">
            bez artykułu: {unmatched}
          </span>
        )}
      </button>
      {open && (
        <ul className="border-t">
          {lines.map((line) => (
            <li
              key={line.id}
              className="grid items-center gap-x-3 gap-y-1 border-b px-3 py-1.5 last:border-b-0 sm:grid-cols-[minmax(0,1fr)_auto_minmax(0,1fr)_auto]"
            >
              <span className="min-w-0">
                <span className="block truncate text-sm" title={line.name}>
                  {line.name}
                </span>
                {line.note && (
                  <span className="block truncate text-xs text-muted-foreground" title={line.note}>
                    {line.note}
                  </span>
                )}
              </span>
              <span className="flex items-center gap-2 text-sm tabular-nums">
                {line.quantity !== null ? formatQuantity(line.quantity) : '–'}
                {line.returnQuantity !== null && (
                  <span className="text-xs text-muted-foreground">zwrot {formatQuantity(line.returnQuantity)}</span>
                )}
                <ArrowRightIcon aria-hidden className="size-3.5 text-muted-foreground" />
              </span>
              <span className="min-w-0">
                {line.article ? (
                  <>
                    <span className="block truncate text-sm" title={line.article.name ?? undefined}>
                      {line.article.name ?? line.article.ean}
                    </span>
                    <span className="block truncate text-xs text-muted-foreground tabular-nums">
                      {[line.article.ean, sourceLabel[line.source]].join(' · ')}
                    </span>
                  </>
                ) : (
                  <span className="inline-block rounded-md bg-amber-200 px-1.5 py-0.5 text-sm text-amber-950 dark:bg-amber-900 dark:text-amber-50">
                    Bez artykułu{line.source !== 'AI' && ` · ${sourceLabel[line.source]}`}
                  </span>
                )}
              </span>
              <Button
                variant="outline"
                size="sm"
                loading={pending === line.id}
                onClick={() => setPicking(line)}
                aria-label={`Zmień artykuł: ${line.name}`}
              >
                {line.article ? 'Zmień' : 'Przypisz'}
              </Button>
            </li>
          ))}
        </ul>
      )}

      {picking && (
        <ArticlePicker
          storeId={storeId}
          line={picking}
          articles={articles}
          onPick={(pick) => {
            setPicking(null)
            onAssign(picking, pick)
          }}
          onClose={() => setPicking(null)}
        />
      )}
    </section>
  )
}

/** Wybór artykułu dla pozycji skanu: z listy WZ, z kartoteki albo „bez artykułu”. */
function ArticlePicker({
  storeId,
  line,
  articles,
  onPick,
  onClose,
}: {
  storeId: string
  line: BakeryScanLine
  articles: BakeryArticle[]
  onPick: (pick: ScanPick) => void
  onClose: () => void
}) {
  const [filter, setFilter] = useState('')
  const [catalogOpen, setCatalogOpen] = useState(false)
  const visible = articles.filter((article) =>
    matchesSearch([article.name, article.brand, article.ean, article.itm8], filter),
  )

  return (
    <>
      <Dialog open={!catalogOpen} onOpenChange={(open) => !open && onClose()}>
        <DialogContent className="gap-4 p-6 sm:max-w-xl">
          <DialogHeader>
            <DialogTitle>Artykuł dla pozycji ze skanu</DialogTitle>
            <DialogDescription>
              Na WZ: <span className="font-medium text-foreground">{line.name}</span>
              {line.quantity !== null && `, ilość ${formatQuantity(line.quantity)}`}. Wybór zostanie zapamiętany dla
              tego dostawcy.
            </DialogDescription>
          </DialogHeader>
          <SearchInput
            value={filter}
            onChange={setFilter}
            placeholder="Szukaj artykułu"
            autoFocus
            onEnter={() => visible.length === 1 && onPick(visible[0])}
          />
          <ul className="-mx-2 max-h-[50vh] overflow-y-auto">
            {visible.map((article) => (
              <li key={article.productId}>
                <button
                  type="button"
                  className={cn(
                    'flex w-full flex-col rounded-md px-2 py-1.5 text-left hover:bg-muted focus-visible:bg-muted focus-visible:outline-none',
                    line.article?.productId === article.productId &&
                      'bg-sky-200 text-sky-950 dark:bg-sky-900 dark:text-sky-50',
                  )}
                  onClick={() => onPick(article)}
                >
                  <span className="truncate text-sm">{article.name ?? article.ean}</span>
                  <span className="truncate text-xs text-muted-foreground tabular-nums">{article.ean}</span>
                </button>
              </li>
            ))}
            {visible.length === 0 && (
              <li className="px-2 py-4 text-center text-sm text-muted-foreground">
                Nic nie pasuje. Poszukaj w kartotece.
              </li>
            )}
          </ul>
          <div className="flex flex-wrap justify-between gap-2">
            <Button
              variant="outline"
              onClick={() => onPick(null)}
              disabled={line.article === null && line.source === 'MANUAL'}
            >
              Bez artykułu
            </Button>
            <Button variant="outline" onClick={() => setCatalogOpen(true)}>
              <LibraryIcon />
              Szukaj w kartotece
            </Button>
          </div>
        </DialogContent>
      </Dialog>
      {catalogOpen && (
        <CatalogListDialog
          storeId={storeId}
          open
          onOpenChange={(open) => {
            if (!open) onClose()
          }}
          inTable={new Set(articles.map((article) => article.ean.replace(/^0+/, '')))}
          title="Artykuł dla pozycji ze skanu"
          onPick={(item) => onPick({ itm8: item.itm8 })}
          lastSaleDate={null}
        />
      )}
    </>
  )
}
