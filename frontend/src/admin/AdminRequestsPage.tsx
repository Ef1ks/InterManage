import { useDeferredValue, useMemo, useState } from 'react'
import { ChevronDownIcon } from 'lucide-react'

import { describeAgent, formatDateTime, formatMs, formatTime } from '@/admin/format'
import { type RequestLog, type RequestStatusFilter, useRequestLog } from '@/admin/monitor-api'
import { FilterChip, LinkButton } from '@/admin/log-parts'
import { byDay, statusClass } from '@/admin/log-utils'
import { useUrlFilter } from '@/admin/use-url-filter'
import { DateField, SegmentedField } from '@/components/form'
import { FullPageMessage } from '@/components/FullPageMessage'
import { LoadingPanel } from '@/components/LoadingPanel'
import { PageHeader } from '@/components/PageHeader'
import { SearchInput } from '@/components/SearchInput'
import { Card } from '@/components/ui/card'
import { useStores } from '@/features/settings/api'
import { formatLongDate } from '@/lib/dates'
import { useLoadMore } from '@/lib/use-load-more'
import { useSearchParamText } from '@/lib/use-search-param-text'
import { cn } from '@/lib/utils'

const STATUSES: { value: RequestStatusFilter; label: string }[] = [
  { value: 'ALL', label: 'Wszystkie' },
  { value: 'ERRORS', label: 'Odrzucone' },
  { value: 'DENIED', label: 'Bez dostępu' },
  { value: 'LIMITED', label: 'Limit' },
  { value: 'SERVER', label: 'Błędy serwera' },
  { value: 'SLOW', label: 'Wolne' },
]

/** Każde żądanie do API: kto, skąd (IP), co, z jakim wynikiem i jak długo. Filtry są w adresie strony. */
export function AdminRequestsPage() {
  const filter = useUrlFilter()
  const { text: query, setText: setQuery } = useSearchParamText('szukaj')
  const deferredQuery = useDeferredValue(query)
  const status = (STATUSES.find((s) => s.value === filter.get('status'))?.value ?? 'ALL') as RequestStatusFilter
  const ip = filter.get('ip')
  const userId = filter.get('konto')
  const storeId = filter.get('sklep')
  const { data: stores } = useStores()
  const storeNames = useMemo(() => new Map((stores ?? []).map((s) => [s.id, `${s.number} ${s.name}`])), [stores])

  const { data, isPending, isError, refetch, fetchNextPage, hasNextPage, isFetchingNextPage } = useRequestLog({
    query: deferredQuery,
    status,
    ip,
    userId,
    storeId,
    from: filter.get('od'),
    to: filter.get('do'),
  })
  const items = useMemo(() => data?.pages.flatMap((page) => page.items) ?? [], [data])
  const days = useMemo(() => byDay(items), [items])
  const loadMoreRef = useLoadMore<HTMLDivElement>(
    () => fetchNextPage(),
    Boolean(hasNextPage) && !isFetchingNextPage,
    items.length,
  )
  const userName = userId ? items.find((item) => item.userId === userId)?.username : null

  return (
    <>
      <PageHeader
        title="Żądania"
        description="Każde żądanie do API z adresem IP, kontem, wynikiem i czasem odpowiedzi."
      />
      <div className="mb-3 flex flex-wrap items-end gap-3">
        <SearchInput
          className="w-full sm:w-72"
          value={query}
          onChange={setQuery}
          placeholder="Szukaj w ścieżce, parametrach, treści, IP, loginie"
        />
        <SegmentedField
          label="Wynik"
          options={STATUSES}
          value={status}
          onChange={(value) => filter.set('status', value === 'ALL' ? null : value)}
        />
        <DateField
          className="w-40"
          label="Od"
          value={filter.get('od') ?? ''}
          onChange={(v) => filter.set('od', v || null)}
        />
        <DateField
          className="w-40"
          label="Do"
          value={filter.get('do') ?? ''}
          onChange={(v) => filter.set('do', v || null)}
        />
      </div>
      {(ip || userId || storeId) && (
        <div className="mb-3 flex flex-wrap gap-2">
          {ip && <FilterChip label={`IP ${ip}`} onClear={() => filter.set('ip', null)} />}
          {userId && <FilterChip label={`Konto ${userName ?? ''}`.trim()} onClear={() => filter.set('konto', null)} />}
          {storeId && (
            <FilterChip
              label={`Sklep ${storeNames.get(storeId) ?? ''}`.trim()}
              onClear={() => filter.set('sklep', null)}
            />
          )}
        </div>
      )}

      {isError ? (
        <FullPageMessage
          title="Nie udało się wczytać żądań"
          action={{ label: 'Spróbuj ponownie', onClick: () => refetch() }}
          inline
        />
      ) : isPending ? (
        <LoadingPanel className="h-96 rounded-xl" />
      ) : items.length === 0 ? (
        <Card className="items-center px-6 py-12 text-center">
          <p className="font-medium">Nic nie pasuje do filtrów</p>
          <p className="text-sm text-muted-foreground">Żądania zapisują się od wdrożenia tej wersji, przez 30 dni.</p>
        </Card>
      ) : (
        <div className="space-y-5">
          {days.map(([day, rows]) => (
            <section key={day}>
              <h2 className="mb-2 text-sm font-medium text-muted-foreground">{formatLongDate(day)}</h2>
              <Card className="gap-0 divide-y py-0">
                {rows.map((item) => (
                  <RequestRow
                    key={item.id}
                    item={item}
                    storeName={item.storeId ? storeNames.get(item.storeId) : undefined}
                    onIp={(value) => filter.set('ip', value)}
                    onUser={(value) => filter.set('konto', value)}
                    onStore={(value) => filter.set('sklep', value)}
                  />
                ))}
              </Card>
            </section>
          ))}
          <div ref={loadMoreRef} />
          {isFetchingNextPage && <LoadingPanel className="h-24 rounded-xl" />}
        </div>
      )}
    </>
  )
}

/** JSON z wcięciami, żeby dało się go czytać; inny tekst bez zmian. */
function prettyBody(body: string) {
  if (!body.startsWith('{') && !body.startsWith('[')) return body
  try {
    return JSON.stringify(JSON.parse(body), null, 2)
  } catch {
    return body
  }
}

function RequestRow({
  item,
  storeName,
  onIp,
  onUser,
  onStore,
}: {
  item: RequestLog
  storeName: string | undefined
  onIp: (ip: string) => void
  onUser: (userId: string) => void
  onStore: (storeId: string) => void
}) {
  const [open, setOpen] = useState(false)
  return (
    <div>
      <button
        type="button"
        onClick={() => setOpen((value) => !value)}
        aria-expanded={open}
        className="flex w-full items-center gap-3 px-4 py-2 text-left text-sm hover:bg-muted/50"
      >
        <span className="w-16 shrink-0 text-muted-foreground tabular-nums">{formatTime(item.occurredAt)}</span>
        <span
          className={cn(
            'w-11 shrink-0 rounded px-1.5 py-0.5 text-center text-xs font-medium tabular-nums',
            statusClass(item.status),
          )}
        >
          {item.status}
        </span>
        <span className="min-w-0 flex-1 truncate font-mono text-xs">
          <span className="text-muted-foreground">{item.method}</span> {item.path}
          {item.query && <span className="text-muted-foreground">?{item.query}</span>}
        </span>
        <span
          className={cn(
            'hidden w-16 shrink-0 text-right text-xs tabular-nums sm:block',
            item.durationMs >= 2000 ? 'font-medium text-foreground' : 'text-muted-foreground',
          )}
        >
          {formatMs(item.durationMs)}
        </span>
        <span className="hidden w-36 shrink-0 truncate text-right text-muted-foreground md:block">
          {item.username ?? 'bez logowania'}
        </span>
        <span className="hidden w-32 shrink-0 truncate text-right font-mono text-xs text-muted-foreground lg:block">
          {item.ip ?? '—'}
        </span>
        <ChevronDownIcon
          aria-hidden
          className={cn(
            'size-4 shrink-0 text-muted-foreground transition-transform duration-150',
            open && 'rotate-180',
          )}
        />
      </button>
      {open && (
        <dl className="grid grid-cols-[auto_1fr] gap-x-4 gap-y-1 border-t bg-muted/30 px-4 py-3 text-xs">
          <dt className="text-muted-foreground">Kiedy</dt>
          <dd>{formatDateTime(item.occurredAt)}</dd>
          <dt className="text-muted-foreground">Żądanie</dt>
          <dd className="font-mono break-all">
            {item.method} {item.path}
          </dd>
          {item.query && (
            <>
              <dt className="text-muted-foreground">Parametry</dt>
              <dd className="font-mono break-all">{item.query}</dd>
            </>
          )}
          {item.body && (
            <>
              <dt className="text-muted-foreground">Treść</dt>
              <dd className="min-w-0">
                <pre className="max-h-80 overflow-auto rounded-md border bg-background p-2 font-mono text-xs break-all whitespace-pre-wrap dark:bg-input/30">
                  {prettyBody(item.body)}
                </pre>
              </dd>
            </>
          )}
          <dt className="text-muted-foreground">Wynik</dt>
          <dd>
            {item.status} · {formatMs(item.durationMs)}
          </dd>
          <dt className="text-muted-foreground">Konto</dt>
          <dd>
            {item.userId ? (
              <LinkButton onClick={() => onUser(item.userId!)}>{item.username}</LinkButton>
            ) : (
              'bez logowania'
            )}
          </dd>
          {item.storeId && (
            <>
              <dt className="text-muted-foreground">Sklep</dt>
              <dd>
                <LinkButton onClick={() => onStore(item.storeId!)}>{storeName ?? item.storeId}</LinkButton>
              </dd>
            </>
          )}
          <dt className="text-muted-foreground">Adres IP</dt>
          <dd className="font-mono">
            {item.ip ? <LinkButton onClick={() => onIp(item.ip!)}>{item.ip}</LinkButton> : '—'}
          </dd>
          <dt className="text-muted-foreground">Przeglądarka</dt>
          <dd title={item.userAgent ?? undefined}>{describeAgent(item.userAgent)}</dd>
        </dl>
      )}
    </div>
  )
}
