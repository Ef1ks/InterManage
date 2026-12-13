import { useInfiniteQuery, useQuery } from '@tanstack/react-query'

import { api } from '@/lib/api'

export type AdminLogPage<T> = { items: T[]; hasMore: boolean }

export type RequestLog = {
  id: string
  occurredAt: string
  method: string
  path: string
  status: number
  durationMs: number
  ip: string | null
  userId: string | null
  username: string | null
  storeId: string | null
  userAgent: string | null
  /** Parametry z adresu po „?”, bez sekretów. */
  query: string | null
  /** Treść żądania zmieniającego dane: hasła, PIN-y i tokeny jako ***, długie napisy skrócone. */
  body: string | null
  /** Obszar i czynność zamiast ścieżki; null, gdy ścieżki nie ma w opisach. */
  description: { area: string; action: string } | null
  /** Osoba albo automat; null, gdy program tego nie podał (aplikacja mobilna, starsze wpisy). */
  origin: RequestOrigin | null
}

export type RequestOrigin = 'USER' | 'AUTO'

export type LoginChannel = 'WEB' | 'MOBILE' | 'SWITCH' | 'ADMIN' | 'ADMIN_CODE' | 'OTHER'
export type LoginResult =
  'SUCCESS' | 'BAD_CREDENTIALS' | 'BLOCKED' | 'NO_STORE' | 'NOT_OWNER' | 'BAD_CODE' | 'CODE_BLOCKED'

export type LoginLog = {
  id: string
  occurredAt: string
  channel: LoginChannel
  result: LoginResult
  username: string
  userId: string | null
  ip: string | null
  userAgent: string | null
}

export type LogEntry = {
  id: number
  at: string
  level: 'TRACE' | 'DEBUG' | 'INFO' | 'WARN' | 'ERROR'
  logger: string
  thread: string
  message: string
  stack: string | null
  storeId: string | null
  userId: string | null
}

export type LogTail = { entries: LogEntry[]; nextId: number; startedAt: string }

export type BackgroundJob = {
  key: string
  module: string
  method: string
  className: string
  schedule: string
  nextRunAt: string | null
  lastRunAt: string | null
  lastStatus: 'NONE' | 'STARTED' | 'SUCCESS' | 'ERROR'
  lastStatusError: string | null
  runs: number
  failures: number
  lastDurationMs: number | null
  maxDurationMs: number | null
  lastFailureAt: string | null
  lastError: string | null
}

export type ServerStatus = {
  app: { version: string; startedAt: string; uptimeSeconds: number; javaVersion: string; hostname: string | null }
  jvm: {
    processors: number
    processCpu: number | null
    systemCpu: number | null
    systemLoad: number | null
    heapUsed: number
    heapCommitted: number
    heapMax: number
    nonHeapUsed: number
    threads: number
    peakThreads: number
    gcCount: number
    gcTimeMs: number
    systemMemoryTotal: number | null
    systemMemoryFree: number | null
  }
  disk: { path: string; total: number; free: number }
  pool: { active: number | null; idle: number | null; total: number | null; waiting: number | null; max: number | null }
  database: {
    version: string
    sizeBytes: number
    connections: { state: string; count: number }[]
    longQueries: { pid: number; state: string; seconds: number; application: string; query: string }[]
    tables: { name: string; totalBytes: number; rows: number }[]
  }
  logs: { dropped: number; tailNextId: number }
}

export type RequestStatusFilter = 'ALL' | 'ERRORS' | 'DENIED' | 'LIMITED' | 'SERVER' | 'SLOW'
export type RequestOriginFilter = 'ALL' | 'USER' | 'AUTO' | 'UNKNOWN'
export type LoginResultFilter = 'ALL' | 'FAILED' | 'SUCCESS'

export type RequestLogQuery = {
  query: string
  status: RequestStatusFilter
  origin: RequestOriginFilter
  ip: string | null
  userId: string | null
  storeId: string | null
  from: string | null
  to: string | null
}

export type LoginLogQuery = {
  query: string
  result: LoginResultFilter
  ip: string | null
  from: string | null
  to: string | null
}

type Cursor = { at: string; id: string } | null

function pageParams(cursor: Cursor, filters: Record<string, string | null>) {
  const params = new URLSearchParams()
  if (cursor) {
    params.set('beforeAt', cursor.at)
    params.set('beforeId', cursor.id)
  }
  for (const [key, value] of Object.entries(filters)) {
    if (value && value.trim()) params.set(key, value.trim())
  }
  return params.toString()
}

function nextCursor<T extends { id: string; occurredAt: string }>(last: AdminLogPage<T>): Cursor {
  const item = last.items.at(-1)
  return last.hasMore && item ? { at: item.occurredAt, id: item.id } : null
}

export function useRequestLog(query: RequestLogQuery) {
  return useInfiniteQuery({
    queryKey: ['admin', 'requests', query],
    queryFn: ({ pageParam }) =>
      api<AdminLogPage<RequestLog>>(
        `/admin/requests?${pageParams(pageParam, {
          query: query.query,
          status: query.status === 'ALL' ? null : query.status,
          origin: query.origin === 'ALL' ? null : query.origin,
          ip: query.ip,
          userId: query.userId,
          storeId: query.storeId,
          from: query.from,
          to: query.to,
        })}`,
      ),
    initialPageParam: null as Cursor,
    getNextPageParam: nextCursor,
    refetchInterval: 30_000,
  })
}

export function useLoginLog(query: LoginLogQuery) {
  return useInfiniteQuery({
    queryKey: ['admin', 'logins', query],
    queryFn: ({ pageParam }) =>
      api<AdminLogPage<LoginLog>>(
        `/admin/logins?${pageParams(pageParam, {
          query: query.query,
          result: query.result === 'ALL' ? null : query.result,
          ip: query.ip,
          from: query.from,
          to: query.to,
        })}`,
      ),
    initialPageParam: null as Cursor,
    getNextPageParam: nextCursor,
    refetchInterval: 30_000,
  })
}

/** Nowe wpisy logu backendu po {@code after} (pobierane ręcznie, strona sama je dokleja). */
export function fetchLogTail(after: number) {
  return api<LogTail>(`/admin/logs?after=${after}`)
}

export function useBackgroundJobs() {
  return useQuery({
    queryKey: ['admin', 'jobs'],
    queryFn: () => api<BackgroundJob[]>('/admin/jobs'),
    refetchInterval: 10_000,
  })
}

export function useServerStatus() {
  return useQuery({
    queryKey: ['admin', 'server'],
    queryFn: () => api<ServerStatus>('/admin/server'),
    refetchInterval: 10_000,
  })
}
