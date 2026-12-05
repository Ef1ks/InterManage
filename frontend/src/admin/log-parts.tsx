import type { ReactNode } from 'react'
import { XIcon } from 'lucide-react'

/** Aktywny filtr listy logów; kliknięcie go usuwa. */
export function FilterChip({ label, onClear }: { label: string; onClear: () => void }) {
  return (
    <button
      type="button"
      onClick={onClear}
      className="inline-flex items-center gap-1.5 rounded-full border bg-card px-3 py-1 text-sm transition-colors hover:bg-muted"
    >
      {label}
      <XIcon aria-hidden className="size-3.5 text-muted-foreground" />
      <span className="sr-only">Usuń filtr</span>
    </button>
  )
}

/** Wartość w szczegółach wpisu, która zawęża listę do takich wpisów. */
export function LinkButton({ onClick, children }: { onClick: () => void; children: ReactNode }) {
  return (
    <button
      type="button"
      onClick={onClick}
      className="underline decoration-muted-foreground/40 underline-offset-2 hover:decoration-foreground"
      title="Pokaż tylko te wpisy"
    >
      {children}
    </button>
  )
}
