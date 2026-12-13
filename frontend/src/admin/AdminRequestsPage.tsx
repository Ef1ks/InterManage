import { type ReactNode, useDeferredValue, useMemo, useState } from 'react'
import { ChevronDownIcon, CircleHelpIcon, RefreshCwIcon, UserRoundIcon } from 'lucide-react'

import { describeAgent, formatDateTime, formatMs, formatTime } from '@/admin/format'
import {
  type RequestLog,
  type RequestOrigin,
  type RequestOriginFilter,
  type RequestStatusFilter,
  useRequestLog,
} from '@/admin/monitor-api'
import { FilterChip, LinkButton } from '@/admin/log-parts'
import { byDay, countLabel, statusClass } from '@/admin/log-utils'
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

/** Filtr „Kto”: wartość w adresie strony (`?kto=`) i w API. */
const ORIGINS: { value: RequestOriginFilter; param: string | null; label: string }[] = [
  { value: 'ALL', param: null, label: 'Wszyscy' },
  { value: 'USER', param: 'osoba', label: 'Osoba' },
  { value: 'AUTO', param: 'automat', label: 'Automat' },
  { value: 'UNKNOWN', param: 'nieznane', label: 'Nie wiadomo' },
]

const ORIGIN_LABELS: Record<RequestOrigin, string> = {
  USER: 'Osoba: otworzyła stronę, kliknęła albo wróciła do karty',
  AUTO: 'Automat: odświeżanie w tle, licznik w menu albo program w sklepie',
}
const UNKNOWN_ORIGIN = 'Nie wiadomo: program nie podaje, kto wywołał żądanie'

/**
 * Każde żądanie do API: kto, skąd (IP), co (opis zamiast ścieżki), z jakim wynikiem i jak długo, a także to, czy
 * wywołała je osoba, czy automat (odświeżanie w tle, liczniki, programy w sklepie). Filtry są w adresie strony.
 */
export function AdminRequestsPage() {
  const filter = useUrlFilter()
  const { text: query, setText: setQuery } = useSearchParamText('szukaj')
  const deferredQuery = useDeferredValue(query)
  const status = (STATUSES.find((s) => s.value === filter.get('status'))?.value ?? 'ALL') as RequestStatusFilter
  const origin = ORIGINS.find((o) => o.param === filter.get('kto'))?.value ?? 'ALL'
  const ip = filter.get('ip')
  const userId = filter.get('konto')
  const storeId = filter.get('sklep')
  const { data: stores } = useStores()
  const storeNames = useMemo(() => new Map((stores ?? []).map((s) => [s.id, `${s.number} ${s.name}`])), [stores])

  const { data, isPending, isError, refetch, fetchNextPage, hasNextPage, isFetchingNextPage } = useRequestLog({
    query: deferredQuery,
    status,
    origin,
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

  const row = (item: RequestLog) => (
    <RequestRow
      key={item.id}
      item={item}
      storeName={item.storeId ? storeNames.get(item.storeId) : undefined}
      onIp={(value) => filter.set('ip', value)}
      onUser={(value) => filter.set('konto', value)}
      onStore={(value) => filter.set('sklep', value)}
    />
  )

  return (
    <>
      <PageHeader
        title="Żądania"
        description="Każde żądanie do API z adresem IP, kontem, wynikiem i czasem odpowiedzi. Osobno to, co ktoś otworzył albo zrobił, i to, co aplikacja pobrała sama w tle."
      />
      <div className="mb-3 flex flex-wrap items-end gap-3">
        <SearchInput
          className="w-full sm:w-72"
          value={query}
          onChange={setQuery}
          placeholder="Szukaj w opisie, ścieżce, treści, IP, loginie"
        />
        <SegmentedField
          label="Kto"
          options={ORIGINS}
          value={origin}
          onChange={(value) => filter.set('kto', ORIGINS.find((o) => o.value === value)?.param ?? null)}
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
                {groupAutomatic(rows, origin === 'ALL').map((group) =>
                  group.length === 1 ? (
                    row(group[0])
                  ) : (
                    <AutomaticGroup key={group[0].id} items={group} renderRow={row} />
                  ),
                )}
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

/**
 * Kolejne automatyczne żądania (bez żądania osoby pomiędzy) w jedną grupę, żeby odświeżanie w tle nie zasłaniało
 * tego, co ktoś robił. Bez zwijania (`collapse = false`, np. przy filtrze „Automat”) każde żądanie osobno.
 */
function groupAutomatic(items: RequestLog[], collapse: boolean): RequestLog[][] {
  const groups: RequestLog[][] = []
  for (const item of items) {
    const last = groups.at(-1)
    if (collapse && item.origin === 'AUTO' && last?.[0].origin === 'AUTO') last.push(item)
    else groups.push([item])
  }
  return groups
}

function actionOf(item: RequestLog) {
  return item.description?.action ?? `${item.method} ${item.path}`
}

/** Zwinięta seria automatycznych żądań: ile, w jakich godzinach i czego dotyczyły; po rozwinięciu każde osobno. */
function AutomaticGroup({ items, renderRow }: { items: RequestLog[]; renderRow: (item: RequestLog) => ReactNode }) {
  const [open, setOpen] = useState(false)
  const actions = [...new Set(items.map(actionOf))]
  const rejected = items.filter((item) => item.status >= 400).length
  return (
    <div>
      <button
        type="button"
        onClick={() => setOpen((value) => !value)}
        aria-expanded={open}
        className="flex w-full items-center gap-3 px-4 py-2 text-left text-sm text-muted-foreground hover:bg-muted/50"
      >
        <span className="w-16 shrink-0 tabular-nums" title={`od ${formatTime(items.at(-1)!.occurredAt)}`}>
          {formatTime(items[0].occurredAt)}
        </span>
        <span className="w-11 shrink-0" />
        <OriginIcon origin="AUTO" />
        <span className="min-w-0 flex-1 truncate">
          <span className="font-medium">
            W tle: {countLabel(items.length, ['żądanie', 'żądania', 'żądań'])}, od{' '}
            {formatTime(items.at(-1)!.occurredAt)}
          </span>
          {rejected > 0 && (
            <span className="text-foreground">
              {' '}
              · {countLabel(rejected, ['odrzucone', 'odrzucone', 'odrzuconych'])}
            </span>
          )}
          <span>
            {' '}
            · {actions.slice(0, 4).join(', ')}
            {actions.length > 4 && ` i ${actions.length - 4} innych`}
          </span>
        </span>
        <ChevronDownIcon
          aria-hidden
          className={cn('size-4 shrink-0 transition-transform duration-150', open && 'rotate-180')}
        />
      </button>
      {open && <div className="divide-y border-t bg-muted/30">{items.map(renderRow)}</div>}
    </div>
  )
}

/** Kto wywołał żądanie: osoba, automat albo znak zapytania (aplikacja mobilna, programy, starsze wpisy). */
function OriginIcon({ origin }: { origin: RequestOrigin | null }) {
  const label = origin ? ORIGIN_LABELS[origin] : UNKNOWN_ORIGIN
  const Icon = origin === 'USER' ? UserRoundIcon : origin === 'AUTO' ? RefreshCwIcon : CircleHelpIcon
  return (
    <span title={label} className="flex size-5 shrink-0 items-center justify-center">
      <Icon aria-hidden className={cn('size-4', origin === 'USER' ? 'text-foreground' : 'text-faint-foreground')} />
      <span className="sr-only">{label}</span>
    </span>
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
  const automatic = item.origin === 'AUTO'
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
        <OriginIcon origin={item.origin} />
        {item.description ? (
          <span className="min-w-0 flex-1 truncate" title={`${item.method} ${item.path}`}>
            <span className={automatic ? 'text-muted-foreground' : 'font-medium'}>{item.description.action}</span>
            <span className="text-muted-foreground"> · {item.description.area}</span>
          </span>
        ) : (
          <span className="min-w-0 flex-1 truncate font-mono text-xs">
            <span className="text-muted-foreground">{item.method}</span> {item.path}
            {item.query && <span className="text-muted-foreground">?{item.query}</span>}
          </span>
        )}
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
          {item.description && (
            <>
              <dt className="text-muted-foreground">Co</dt>
              <dd>
                {item.description.action} · {item.description.area}
              </dd>
            </>
          )}
          <dt className="text-muted-foreground">Kto wywołał</dt>
          <dd>{item.origin ? ORIGIN_LABELS[item.origin] : UNKNOWN_ORIGIN}</dd>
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
