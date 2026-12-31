/** Rozmiar w bajtach po polsku: 1,2 GB. */
export function formatBytes(bytes: number | null | undefined): string {
  if (bytes == null || bytes < 0) return '—'
  const units = ['B', 'KB', 'MB', 'GB', 'TB']
  let value = bytes
  let unit = 0
  while (value >= 1024 && unit < units.length - 1) {
    value /= 1024
    unit++
  }
  return `${value.toLocaleString('pl-PL', { maximumFractionDigits: value < 10 && unit > 0 ? 1 : 0 })} ${units[unit]}`
}

/** Czas trwania w sekundach: „3 dni 4 h”, „12 min”, „45 s”. */
export function formatSeconds(seconds: number): string {
  if (seconds < 60) return `${Math.round(seconds)} s`
  const minutes = Math.floor(seconds / 60)
  if (minutes < 60) return `${minutes} min`
  const hours = Math.floor(minutes / 60)
  if (hours < 24) return `${hours} h ${minutes % 60} min`
  const days = Math.floor(hours / 24)
  return `${days} ${days === 1 ? 'dzień' : 'dni'} ${hours % 24} h`
}

/** Milisekundy: „850 ms”, „2,4 s”. */
export function formatMs(ms: number | null | undefined): string {
  if (ms == null) return '—'
  if (ms < 1000) return `${ms} ms`
  return `${(ms / 1000).toLocaleString('pl-PL', { maximumFractionDigits: 1 })} s`
}

export function formatPercent(fraction: number | null | undefined): string {
  if (fraction == null) return '—'
  return `${(fraction * 100).toLocaleString('pl-PL', { maximumFractionDigits: 0 })}%`
}

/** Względnie do teraz: „przed chwilą”, „5 min temu”, „za 3 h”. */
export function formatRelative(iso: string | null | undefined, now = Date.now()): string {
  if (!iso) return '—'
  const diff = Math.round((new Date(iso).getTime() - now) / 1000)
  const past = diff < 0
  const abs = Math.abs(diff)
  if (abs < 10) return past ? 'przed chwilą' : 'za chwilę'
  const text = formatSeconds(abs)
  return past ? `${text} temu` : `za ${text}`
}

export function formatDateTime(iso: string): string {
  return new Date(iso).toLocaleString('pl-PL')
}

export function formatTime(iso: string): string {
  return new Date(iso).toLocaleTimeString('pl-PL')
}

/** Krótki opis przeglądarki z nagłówka User-Agent. */
export function describeAgent(agent: string | null): string {
  if (!agent) return '—'
  if (agent.startsWith('okhttp') || agent.includes('Expo') || agent.includes('CFNetwork')) return 'Aplikacja mobilna'
  // Programy sklepu przedstawiają się dawną nazwą (IntermanageAgent/1.20.0, IntermanageKolektor/1.16.0).
  if (agent.includes('Intermanage'))
    return agent.split(' ')[0].replace('IntermanageAgent', 'ARetilo').replace('Intermanage', '')
  const browser = agent.includes('Edg/')
    ? 'Edge'
    : agent.includes('OPR/')
      ? 'Opera'
      : agent.includes('Firefox/')
        ? 'Firefox'
        : agent.includes('Chrome/')
          ? 'Chrome'
          : agent.includes('Safari/')
            ? 'Safari'
            : null
  const system = agent.includes('Windows')
    ? 'Windows'
    : agent.includes('Android')
      ? 'Android'
      : agent.includes('iPhone') || agent.includes('iPad')
        ? 'iOS'
        : agent.includes('Mac OS')
          ? 'macOS'
          : agent.includes('Linux')
            ? 'Linux'
            : null
  if (!browser && !system) return agent.length > 40 ? `${agent.slice(0, 40)}…` : agent
  return [browser, system].filter(Boolean).join(' · ')
}
