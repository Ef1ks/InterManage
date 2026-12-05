import { useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react'
import { PauseIcon, PlayIcon, Trash2Icon } from 'lucide-react'

import { formatTime } from '@/admin/format'
import { fetchLogTail, type LogEntry } from '@/admin/monitor-api'
import { SegmentedField } from '@/components/form'
import { PageHeader } from '@/components/PageHeader'
import { SearchInput } from '@/components/SearchInput'
import { Button } from '@/components/ui/button'
import { Card } from '@/components/ui/card'
import { cn } from '@/lib/utils'

const POLL_MS = 2_000
const MAX_ENTRIES = 3_000

type LevelFilter = 'all' | 'warn' | 'error'

const LEVELS: { value: LevelFilter; label: string }[] = [
  { value: 'all', label: 'Wszystko' },
  { value: 'warn', label: 'Ostrzeżenia i błędy' },
  { value: 'error', label: 'Błędy' },
]

const LEVEL_CLASS: Record<string, string> = {
  ERROR: 'text-red-700 dark:text-red-400',
  WARN: 'text-amber-700 dark:text-amber-400',
  INFO: 'text-muted-foreground',
}

/**
 * Log backendu na żywo: ostatnie wpisy z pamięci serwera (od INFO), dopisywane co 2 s. Lista trzyma się dołu, dopóki
 * nie przewiniesz wyżej. Po restarcie backendu zaczyna się od nowa.
 */
export function AdminLogsPage() {
  const [entries, setEntries] = useState<LogEntry[]>([])
  const [paused, setPaused] = useState(false)
  const [failed, setFailed] = useState(false)
  const [level, setLevel] = useState<LevelFilter>('all')
  const [query, setQuery] = useState('')
  const afterRef = useRef(0)
  const startedRef = useRef<string | null>(null)
  const scrollRef = useRef<HTMLDivElement>(null)
  const stickRef = useRef(true)

  useEffect(() => {
    if (paused) return
    let cancelled = false
    let timer: ReturnType<typeof setTimeout> | undefined
    const poll = async () => {
      try {
        const tail = await fetchLogTail(afterRef.current)
        if (cancelled) return
        const restarted = startedRef.current !== null && startedRef.current !== tail.startedAt
        startedRef.current = tail.startedAt
        afterRef.current = tail.nextId - 1
        setFailed(false)
        if (restarted || tail.entries.length > 0) {
          setEntries((current) => {
            const next = restarted ? tail.entries : [...current, ...tail.entries]
            return next.length > MAX_ENTRIES ? next.slice(next.length - MAX_ENTRIES) : next
          })
        }
      } catch {
        if (!cancelled) setFailed(true)
      }
      if (!cancelled) timer = setTimeout(poll, POLL_MS)
    }
    void poll()
    return () => {
      cancelled = true
      clearTimeout(timer)
    }
  }, [paused])

  const shown = useMemo(() => {
    const words = query.trim().toLowerCase().split(/\s+/).filter(Boolean)
    return entries.filter((entry) => {
      if (level === 'warn' && entry.level !== 'WARN' && entry.level !== 'ERROR') return false
      if (level === 'error' && entry.level !== 'ERROR') return false
      if (words.length === 0) return true
      const text = `${entry.message} ${entry.logger} ${entry.thread}`.toLowerCase()
      return words.every((word) => text.includes(word))
    })
  }, [entries, level, query])

  // Nowe wpisy przewijają na dół, tylko gdy lista już była przy dole.
  useLayoutEffect(() => {
    const element = scrollRef.current
    if (element && stickRef.current) element.scrollTop = element.scrollHeight
  }, [shown])

  return (
    <>
      <PageHeader
        title="Log na żywo"
        description="Wpisy logu backendu z ostatnich chwil (do 3000), odświeżane co 2 sekundy."
        actions={
          <div className="flex gap-2">
            <Button variant="outline" onClick={() => setPaused((value) => !value)}>
              {paused ? <PlayIcon aria-hidden /> : <PauseIcon aria-hidden />}
              {paused ? 'Wznów' : 'Wstrzymaj'}
            </Button>
            <Button variant="outline" onClick={() => setEntries([])}>
              <Trash2Icon aria-hidden />
              Wyczyść widok
            </Button>
          </div>
        }
      />
      <div className="mb-3 flex flex-wrap items-end gap-3">
        <SearchInput
          className="w-full sm:w-80"
          value={query}
          onChange={setQuery}
          placeholder="Szukaj w treści, loggerze, wątku"
        />
        <SegmentedField label="Poziom" options={LEVELS} value={level} onChange={setLevel} />
        <span className="ml-auto flex items-center gap-2 text-sm text-muted-foreground" aria-live="polite">
          <span
            aria-hidden
            className={cn(
              'size-2 rounded-full',
              failed ? 'bg-red-600' : paused ? 'bg-muted-foreground' : 'bg-emerald-500',
            )}
          />
          {failed ? 'Brak połączenia, ponawiam…' : paused ? 'Wstrzymane' : 'Na żywo'}
        </span>
      </div>
      <Card className="gap-0 overflow-hidden py-0">
        <div
          ref={scrollRef}
          onScroll={(event) => {
            const element = event.currentTarget
            stickRef.current = element.scrollHeight - element.scrollTop - element.clientHeight < 40
          }}
          className="h-[calc(100dvh-16rem)] min-h-80 overflow-auto font-mono text-xs"
        >
          {shown.length === 0 ? (
            <p className="p-6 text-center font-sans text-sm text-muted-foreground">
              {entries.length === 0 ? 'Czekam na wpisy…' : 'Żaden wpis nie pasuje do filtrów.'}
            </p>
          ) : (
            shown.map((entry) => <LogLine key={entry.id} entry={entry} />)
          )}
        </div>
      </Card>
    </>
  )
}

function LogLine({ entry }: { entry: LogEntry }) {
  const [open, setOpen] = useState(false)
  const logger = entry.logger.split('.').at(-1)
  const expandable = Boolean(entry.stack) || entry.message.includes('\n')
  return (
    <div
      className={cn('border-b border-border/50 px-3 py-1', entry.level === 'ERROR' && 'bg-red-50 dark:bg-red-950/30')}
    >
      <button
        type="button"
        onClick={() => setOpen((value) => !value)}
        className="flex w-full gap-3 text-left"
        aria-expanded={expandable ? open : undefined}
      >
        <span className="shrink-0 text-muted-foreground tabular-nums">{formatTime(entry.at)}</span>
        <span className={cn('w-10 shrink-0 font-semibold', LEVEL_CLASS[entry.level])}>{entry.level}</span>
        <span className="w-40 shrink-0 truncate text-muted-foreground" title={entry.logger}>
          {logger}
        </span>
        <span className={cn('min-w-0 flex-1 break-words', !open && 'line-clamp-2')}>{entry.message}</span>
      </button>
      {open && (
        <div className="my-1 space-y-1 pl-6 text-muted-foreground">
          <div>
            {entry.logger} · wątek {entry.thread}
            {entry.storeId && ` · sklep ${entry.storeId}`}
            {entry.userId && ` · konto ${entry.userId}`}
          </div>
          {entry.stack && (
            <pre className="max-h-96 overflow-auto whitespace-pre-wrap text-foreground">{entry.stack}</pre>
          )}
        </div>
      )}
    </div>
  )
}
