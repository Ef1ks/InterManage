import type { CollectorFile } from '@/lib/types'

export const shortTime = new Intl.DateTimeFormat('pl-PL', {
  day: 'numeric',
  month: '2-digit',
  hour: '2-digit',
  minute: '2-digit',
})

export const FILE_SOURCES: Record<CollectorFile['source'], string> = {
  COLLECTOR: 'Lista z kolektora',
  TABLE: 'Tabela',
  PRODUCE_RECOUNT: 'Przeliczenie warzyw',
}

/** Nazwa pliku dla człowieka: listy z kolektora, z których powstał, albo skąd jest. */
export const fileLabel = (file: CollectorFile) =>
  file.lists.length > 0 ? file.lists.join(', ') : FILE_SOURCES[file.source]
