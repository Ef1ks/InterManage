import { useState } from 'react'
import { ChevronRightIcon, PencilIcon } from 'lucide-react'
import { Link, Route, Routes, useParams, useSearchParams } from 'react-router'
import { toast } from 'sonner'

import { BackLink } from '@/components/BackLink'
import { FullPageMessage } from '@/components/FullPageMessage'
import { HowTo } from '@/components/HowTo'
import { LoadingPanel } from '@/components/LoadingPanel'
import { PageHeader } from '@/components/PageHeader'
import { SearchInput } from '@/components/SearchInput'
import { Button } from '@/components/ui/button'
import { Card } from '@/components/ui/card'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import { useCan } from '@/features/auth/api'
import { countFormat, formatQuantity } from '@/features/documents/format'
import { ArticleStatsButton } from '@/features/sales/ArticleStatsButton'
import { storeLabel, useCurrentStore } from '@/features/stores/current-store'
import { ApiError } from '@/lib/api'
import type { CollectorFile, StoreInventory, StoreSummary } from '@/lib/types'
import { useSearchParamText } from '@/lib/use-search-param-text'
import { cn } from '@/lib/utils'

import { useCloseInventory, useInventories, useInventoryArticles, useInventoryDetails } from './api'
import { InventoryFileState, LoadInventoryButton } from './InventoryFileState'
import { InventoryForm } from './InventoryForm'
import { inventoryPath } from './paths'

const dateTime = new Intl.DateTimeFormat('pl-PL', { dateStyle: 'medium', timeStyle: 'short' })
const shortTime = new Intl.DateTimeFormat('pl-PL', {
  day: 'numeric',
  month: '2-digit',
  hour: '2-digit',
  minute: '2-digit',
})
const when = (value: string) => dateTime.format(new Date(value))

const SOURCES: Record<CollectorFile['source'], string> = {
  COLLECTOR: 'Lista z kolektora',
  TABLE: 'Tabela',
  PRODUCE_RECOUNT: 'Przeliczenie warzyw',
}
/** Nazwa pliku dla człowieka: listy z kolektora, z których powstał, albo skąd jest. */
const fileLabel = (file: CollectorFile) => (file.lists.length > 0 ? file.lists.join(', ') : SOURCES[file.source])

/** Inwentura prowadzona w Mercalys: numer dla makr, pliki wgrane od początku liczenia i policzone artykuły. */
export function StoreInventoryPage() {
  const store = useCurrentStore()
  if (!store) {
    return (
      <>
        <PageHeader title="Inwentaryzacja" />
        <FullPageMessage title="Brak sklepu" description="Inwentury są osobne dla każdego sklepu." inline />
      </>
    )
  }
  return (
    <Routes key={store.id}>
      <Route index element={<Current store={store} />} />
      <Route path=":id" element={<Closed store={store} />} />
    </Routes>
  )
}

function Current({ store }: { store: StoreSummary }) {
  const inventories = useInventories(store.id)
  const canEdit = useCan('INVENTORY', 'EDIT')
  const open = inventories.data?.find((inventory) => !inventory.closedAt)
  const closed = inventories.data?.filter((inventory) => inventory.closedAt) ?? []

  return (
    <div className="grid gap-6" data-wide-page>
      <div>
        <PageHeader title="Inwentaryzacja" description={storeLabel(store)} />
        <HowTo
          id="inventory"
          title="Jak to działa?"
          steps={[
            'Wpisz numer inwentury założonej w Mercalys i chwilę, od której liczycie.',
            'Na kolektorze włącz tryb inwentaryzacji (Menu). Każda policzona lista po odstawieniu na podstawkę wczytuje się do Mercalys sama.',
            'Listy z różnych kolektorów sumują się w Mercalys. Złą ilość popraw w Mercalys, bo listy nie da się wczytać drugi raz.',
            'Po inwenturze kliknij Zakończ.',
          ]}
        />
      </div>
      {inventories.isPending ? (
        <LoadingPanel className="h-72 rounded-xl" />
      ) : inventories.isError ? (
        <FullPageMessage
          title="Nie udało się wczytać inwentury"
          action={{ label: 'Spróbuj ponownie', onClick: () => inventories.refetch() }}
          inline
        />
      ) : open ? (
        <InventoryView storeId={store.id} inventory={open} />
      ) : canEdit ? (
        <Card className="max-w-2xl gap-4 p-5">
          <div>
            <h2 className="text-lg font-semibold tracking-tight">Rozpocznij inwenturę</h2>
            <p className="mt-1 text-sm text-muted-foreground">
              Pod ten numer pójdą wszystkie listy. W sklepie trwa jedna inwentura naraz.
            </p>
          </div>
          <InventoryForm storeId={store.id} />
        </Card>
      ) : (
        <FullPageMessage
          title="Żadna inwentura nie trwa"
          description="Numer inwentury wpisuje kierownik. Listy z kolektorów czekają do tego czasu w Kolektory, Inwentaryzacje."
          inline
        />
      )}
      {closed.length > 0 && (
        <section className="grid gap-2">
          <h2 className="font-semibold">Zakończone</h2>
          <Card className="gap-0 divide-y overflow-hidden p-0">
            {closed.map((inventory) => (
              <Link
                key={inventory.id}
                to={`${inventoryPath}/${inventory.id}`}
                className="flex items-center gap-4 px-4 py-3 transition-colors duration-150 hover:bg-muted/50"
              >
                <span className="w-16 shrink-0 font-semibold tabular-nums">{inventory.number}</span>
                <span className="min-w-0 flex-1 truncate">{inventory.name ?? 'Bez nazwy'}</span>
                <span className="text-sm text-muted-foreground tabular-nums max-sm:hidden">
                  {when(inventory.startedAt)}
                </span>
                <ChevronRightIcon aria-hidden className="size-4 text-muted-foreground" />
              </Link>
            ))}
          </Card>
        </section>
      )}
    </div>
  )
}

function Closed({ store }: { store: StoreSummary }) {
  const { id = '' } = useParams()
  const details = useInventoryDetails(store.id, id)
  return (
    <div className="grid gap-4" data-wide-page>
      <div>
        <BackLink to={inventoryPath}>Inwentaryzacja</BackLink>
        <PageHeader title="Inwentaryzacja" description={storeLabel(store)} />
      </div>
      {details.isPending ? (
        <LoadingPanel className="h-72 rounded-xl" />
      ) : details.isError ? (
        <FullPageMessage title="Nie znaleziono inwentury" inline />
      ) : (
        <InventoryView storeId={store.id} inventory={details.data.inventory} />
      )}
    </div>
  )
}

type View = 'pliki' | 'artykuly'

function InventoryView({ storeId, inventory }: { storeId: string; inventory: StoreInventory }) {
  const canEdit = useCan('INVENTORY', 'EDIT')
  const details = useInventoryDetails(storeId, inventory.id)
  const close = useCloseInventory(storeId)
  const [editing, setEditing] = useState(false)
  const [params, setParams] = useSearchParams()
  const view: View = params.get('widok') === 'artykuly' ? 'artykuly' : 'pliki'
  const files = details.data?.files ?? []
  const waiting = files.filter((file) => file.status === 'WAITING').length

  const show = (next: View) =>
    setParams(
      (current) => {
        const query = new URLSearchParams(current)
        if (next === 'pliki') query.delete('widok')
        else query.set('widok', next)
        return query
      },
      { replace: true },
    )
  const change = (action: 'close' | 'reopen') =>
    close.mutate(
      { id: inventory.id, action },
      {
        onSuccess: () => {
          if (action === 'reopen') {
            toast.success(`Inwentura ${inventory.number} znów trwa`)
            return
          }
          toast.success(`Inwentura ${inventory.number} zakończona`, {
            description: waiting > 0 ? `Niewgranych list: ${waiting}. Czekają na następną inwenturę.` : undefined,
            action: { label: 'Cofnij', onClick: () => change('reopen') },
          })
        },
        onError: (error) => toast.error(error instanceof ApiError ? error.message : 'Brak połączenia z serwerem'),
      },
    )

  return (
    <div className="grid gap-4">
      <div className="flex flex-wrap items-start justify-between gap-4">
        <div className="min-w-0">
          <h2 className="text-xl font-semibold tracking-tight">
            Nr <span className="tabular-nums">{inventory.number}</span>
            {inventory.name && <span className="font-normal"> {inventory.name}</span>}
          </h2>
          <p className="mt-1 text-sm text-muted-foreground tabular-nums">
            {inventory.closedAt
              ? `${when(inventory.startedAt)} do ${when(inventory.closedAt)}${inventory.closedBy ? `, zakończenie: ${inventory.closedBy}` : ''}`
              : `Trwa, liczenie od ${when(inventory.startedAt)}`}
          </p>
        </div>
        {canEdit && (
          <div className="flex gap-2">
            {inventory.closedAt ? (
              <Button variant="outline" loading={close.isPending} onClick={() => change('reopen')}>
                Otwórz ponownie
              </Button>
            ) : (
              <>
                <Button variant="outline" onClick={() => setEditing(true)}>
                  <PencilIcon />
                  Zmień
                </Button>
                <Button variant="outline" loading={close.isPending} onClick={() => change('close')}>
                  Zakończ
                </Button>
              </>
            )}
          </div>
        )}
      </div>

      <div className="flex flex-wrap gap-1.5">
        <Button size="sm" variant={view === 'pliki' ? 'default' : 'outline'} onClick={() => show('pliki')}>
          Listy
          {details.data && <span className="tabular-nums opacity-70">{files.length}</span>}
        </Button>
        <Button size="sm" variant={view === 'artykuly' ? 'default' : 'outline'} onClick={() => show('artykuly')}>
          Artykuły
        </Button>
      </div>

      {details.isPending ? (
        <LoadingPanel className="h-60 rounded-xl" />
      ) : details.isError ? (
        <FullPageMessage
          title="Nie udało się wczytać list"
          action={{ label: 'Spróbuj ponownie', onClick: () => details.refetch() }}
          inline
        />
      ) : view === 'pliki' ? (
        <Files storeId={storeId} files={files} closed={inventory.closedAt !== null} />
      ) : (
        <Articles storeId={storeId} inventoryId={inventory.id} files={files} />
      )}

      <Dialog open={editing} onOpenChange={setEditing}>
        <DialogContent className="sm:max-w-lg">
          <DialogHeader>
            <DialogTitle>Zmień inwenturę</DialogTitle>
            <DialogDescription>
              Nowy numer działa od następnej wczytanej listy. Wcześniejszych list w Mercalys nie przeniesie.
            </DialogDescription>
          </DialogHeader>
          <InventoryForm storeId={storeId} inventory={inventory} onDone={() => setEditing(false)} />
        </DialogContent>
      </Dialog>
    </div>
  )
}

function Files({ storeId, files, closed }: { storeId: string; files: CollectorFile[]; closed: boolean }) {
  const canLoad = useCan('DATA_ENTRY', 'VIEW')
  if (files.length === 0) {
    return (
      <FullPageMessage
        title="Nie ma jeszcze list"
        description={
          closed
            ? 'W tym czasie nie wgrano żadnej inwentaryzacji.'
            : 'Pojawią się tu same, gdy ktoś odstawi kolektor z policzoną listą albo wgra inwentaryzację z tabeli.'
        }
        inline
      />
    )
  }
  return (
    <Card className="gap-0 overflow-hidden p-0">
      <Table>
        <TableHeader>
          <TableRow>
            <TableHead>Lista</TableHead>
            <TableHead className="max-sm:hidden">Wgrano</TableHead>
            <TableHead className="text-right max-sm:hidden">Artykułów</TableHead>
            <TableHead>Stan</TableHead>
          </TableRow>
        </TableHeader>
        <TableBody>
          {files.map((file) => (
            <TableRow key={file.id} className={cn(file.status === 'WAITING' && 'bg-amber-100/60 dark:bg-amber-950/30')}>
              <TableCell className="align-top whitespace-normal sm:min-w-40">
                <span className="font-medium">{fileLabel(file)}</span>
                <span className="block text-xs text-muted-foreground tabular-nums sm:hidden">
                  {shortTime.format(new Date(file.loadedAt ?? file.createdAt))}, artykułów:{' '}
                  {countFormat.format(file.lineCount)}
                </span>
                <span className="block text-xs text-muted-foreground">
                  {[file.lists.length > 0 ? SOURCES[file.source] : null, file.note].filter(Boolean).join(' · ')}
                </span>
              </TableCell>
              <TableCell className="align-top tabular-nums max-sm:hidden">
                {shortTime.format(new Date(file.loadedAt ?? file.createdAt))}
                <span className="block text-xs text-muted-foreground">
                  {(file.loadedAt ? file.loadedBy : file.createdBy) ?? 'z kolektora'}
                </span>
              </TableCell>
              <TableCell className="text-right align-top tabular-nums max-sm:hidden">
                {countFormat.format(file.lineCount)}
              </TableCell>
              <TableCell className="align-top whitespace-normal">
                <div className="flex flex-wrap items-start justify-between gap-2">
                  <InventoryFileState file={file} />
                  {canLoad && !closed && <LoadInventoryButton storeId={storeId} file={file} />}
                </div>
              </TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
    </Card>
  )
}

function Articles({ storeId, inventoryId, files }: { storeId: string; inventoryId: string; files: CollectorFile[] }) {
  const { text, setText, debounced: search } = useSearchParamText('szukaj')
  const articles = useInventoryArticles(storeId, inventoryId, search)
  const byId = new Map(files.map((file) => [file.id, file]))
  const rows = articles.data?.pages.flatMap((page) => page.items) ?? []
  const total = articles.data?.pages[0]?.total ?? 0

  return (
    <div className="grid gap-3">
      <div className="flex flex-wrap items-center gap-3">
        <SearchInput
          value={text}
          onChange={setText}
          placeholder="Szukaj po nazwie, EAN albo ITM8"
          className="w-full sm:w-80"
        />
        {articles.data && (
          <p className="text-sm text-muted-foreground tabular-nums">Artykułów: {countFormat.format(total)}</p>
        )}
      </div>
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
          title={search ? 'Tego artykułu nie policzono' : 'Nie ma jeszcze policzonych artykułów'}
          description={search ? 'Nie ma go na żadnej wgranej liście.' : 'Pokazują się po wgraniu listy.'}
          inline
        />
      ) : (
        <Card className="gap-0 overflow-hidden p-0">
          <Table>
            <TableHeader>
              <TableRow>
                <TableHead>Artykuł</TableHead>
                <TableHead className="text-right">Policzono</TableHead>
                <TableHead className="max-sm:hidden">Na listach</TableHead>
              </TableRow>
            </TableHeader>
            <TableBody>
              {rows.map((article) => (
                <TableRow key={article.ean}>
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
                    <Parts parts={article.parts} files={byId} className="mt-1 text-xs sm:hidden" />
                  </TableCell>
                  <TableCell className="text-right text-base font-semibold tabular-nums">
                    {formatQuantity(article.quantity)}
                  </TableCell>
                  <TableCell className="whitespace-normal max-sm:hidden">
                    <Parts parts={article.parts} files={byId} className="text-sm" />
                  </TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </Card>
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

/** Ile policzono na której liście. */
function Parts({
  parts,
  files,
  className,
}: {
  parts: { fileId: string; quantity: number }[]
  files: Map<string, CollectorFile>
  className?: string
}) {
  return (
    <ul className={cn('grid gap-0.5', className)}>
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
    </ul>
  )
}
