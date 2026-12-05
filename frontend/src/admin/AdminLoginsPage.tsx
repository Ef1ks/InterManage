import { useDeferredValue, useMemo } from 'react'

import { describeAgent, formatTime } from '@/admin/format'
import { FilterChip } from '@/admin/log-parts'
import { byDay } from '@/admin/log-utils'
import {
  type LoginChannel,
  type LoginLog,
  type LoginResult,
  type LoginResultFilter,
  useLoginLog,
} from '@/admin/monitor-api'
import { useUrlFilter } from '@/admin/use-url-filter'
import { DateField, SegmentedField } from '@/components/form'
import { FullPageMessage } from '@/components/FullPageMessage'
import { LoadingPanel } from '@/components/LoadingPanel'
import { PageHeader } from '@/components/PageHeader'
import { SearchInput } from '@/components/SearchInput'
import { Card } from '@/components/ui/card'
import { formatLongDate } from '@/lib/dates'
import { useLoadMore } from '@/lib/use-load-more'
import { useSearchParamText } from '@/lib/use-search-param-text'
import { cn } from '@/lib/utils'

const RESULTS: { value: LoginResultFilter; label: string }[] = [
  { value: 'ALL', label: 'Wszystkie' },
  { value: 'FAILED', label: 'Nieudane' },
  { value: 'SUCCESS', label: 'Udane' },
]

const RESULT_LABEL: Record<LoginResult, string> = {
  SUCCESS: 'Zalogowano',
  BAD_CREDENTIALS: 'Złe hasło lub login',
  BLOCKED: 'Za dużo prób',
  NO_STORE: 'Bez sklepu',
  NOT_OWNER: 'Nie właściciel',
  BAD_CODE: 'Błędny kod',
  CODE_BLOCKED: 'Za dużo kodów',
}

const CHANNEL_LABEL: Record<LoginChannel, string> = {
  WEB: 'Aplikacja sklepu',
  MOBILE: 'Aplikacja mobilna',
  SWITCH: 'Przełączanie kont',
  ADMIN: 'Panel: hasło',
  ADMIN_CODE: 'Panel: kod',
  OTHER: 'Inne',
}

function resultClass(result: LoginResult) {
  if (result === 'SUCCESS') return 'bg-emerald-200 text-emerald-950 dark:bg-emerald-950/70 dark:text-emerald-100'
  if (result === 'BLOCKED' || result === 'CODE_BLOCKED' || result === 'NOT_OWNER')
    return 'bg-red-200 text-red-950 dark:bg-red-950/70 dark:text-red-100'
  return 'bg-amber-200 text-amber-950 dark:bg-amber-900/70 dark:text-amber-100'
}

/** Każda próba logowania (sklep, aplikacja mobilna, przełączanie kont, panel) z wynikiem i adresem IP. */
export function AdminLoginsPage() {
  const filter = useUrlFilter()
  const { text: query, setText: setQuery } = useSearchParamText('szukaj')
  const deferredQuery = useDeferredValue(query)
  const result = (RESULTS.find((r) => r.value === filter.get('wynik'))?.value ?? 'ALL') as LoginResultFilter
  const ip = filter.get('ip')

  const { data, isPending, isError, refetch, fetchNextPage, hasNextPage, isFetchingNextPage } = useLoginLog({
    query: deferredQuery,
    result,
    ip,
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

  return (
    <>
      <PageHeader
        title="Logowania"
        description="Udane i nieudane logowania: login, wynik, skąd i z jakiego urządzenia."
      />
      <div className="mb-3 flex flex-wrap items-end gap-3">
        <SearchInput className="w-full sm:w-72" value={query} onChange={setQuery} placeholder="Szukaj loginu albo IP" />
        <SegmentedField
          label="Wynik"
          options={RESULTS}
          value={result}
          onChange={(value) => filter.set('wynik', value === 'ALL' ? null : value)}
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
      {ip && (
        <div className="mb-3">
          <FilterChip label={`IP ${ip}`} onClear={() => filter.set('ip', null)} />
        </div>
      )}

      {isError ? (
        <FullPageMessage
          title="Nie udało się wczytać logowań"
          action={{ label: 'Spróbuj ponownie', onClick: () => refetch() }}
          inline
        />
      ) : isPending ? (
        <LoadingPanel className="h-96 rounded-xl" />
      ) : items.length === 0 ? (
        <Card className="items-center px-6 py-12 text-center">
          <p className="font-medium">Nic nie pasuje do filtrów</p>
          <p className="text-sm text-muted-foreground">Logowania zapisują się od wdrożenia tej wersji, przez rok.</p>
        </Card>
      ) : (
        <div className="space-y-5">
          {days.map(([day, rows]) => (
            <section key={day}>
              <h2 className="mb-2 text-sm font-medium text-muted-foreground">{formatLongDate(day)}</h2>
              <Card className="gap-0 divide-y py-0">
                {rows.map((item) => (
                  <LoginRow key={item.id} item={item} onIp={(value) => filter.set('ip', value)} />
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

function LoginRow({ item, onIp }: { item: LoginLog; onIp: (ip: string) => void }) {
  return (
    <div className="flex items-center gap-3 px-4 py-2 text-sm">
      <span className="w-16 shrink-0 text-muted-foreground tabular-nums">{formatTime(item.occurredAt)}</span>
      <span
        className={cn('w-40 shrink-0 rounded px-2 py-0.5 text-center text-xs font-medium', resultClass(item.result))}
      >
        {RESULT_LABEL[item.result]}
      </span>
      <span className="min-w-0 flex-1 truncate font-medium">{item.username}</span>
      <span className="hidden w-36 shrink-0 truncate text-muted-foreground md:block">
        {CHANNEL_LABEL[item.channel]}
      </span>
      <span
        className="hidden w-36 shrink-0 truncate text-muted-foreground lg:block"
        title={item.userAgent ?? undefined}
      >
        {describeAgent(item.userAgent)}
      </span>
      {item.ip ? (
        <button
          type="button"
          onClick={() => onIp(item.ip!)}
          title="Pokaż tylko logowania z tego adresu"
          className="w-32 shrink-0 truncate text-right font-mono text-xs text-muted-foreground hover:text-foreground hover:underline"
        >
          {item.ip}
        </button>
      ) : (
        <span className="w-32 shrink-0 text-right text-muted-foreground">—</span>
      )}
    </div>
  )
}
