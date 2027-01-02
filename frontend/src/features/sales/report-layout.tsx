import { type ReactNode, useContext, useState } from 'react'
import { SlidersHorizontalIcon } from 'lucide-react'

import { BackLink } from '@/components/BackLink'
import { usePageName } from '@/components/page-names'
import { Button } from '@/components/ui/button'
import { Card } from '@/components/ui/card'
import { Switch } from '@/components/ui/switch'
import { EmbeddedReportContext } from '@/features/sales/embedded-report'
import { salesPaths } from '@/features/sales/paths'
import { ApiError } from '@/lib/api'
import { cn } from '@/lib/utils'

/*
 * Wspólny układ strony raportu, żeby wszystkie raporty wyglądały tak samo:
 *
 *   ReportHeader    powrót, tytuł, aktualność danych, opis, przyciski po prawej
 *   ReportFilters   karta filtrów: rzędy ReportFilterRow / ReportFilterGrid, przełączniki ReportSwitches, podpowiedź
 *   (zakładki kategorii, jeśli raport je ma)
 *   ReportStats     kafelki sum (StatTile)
 *   ReportToolbar   szukajka po lewej, działania (Oznaczone, Zleć, PDF, Drukuj) po prawej
 *   tabela, ReportEmpty albo ReportError
 *
 * Każdy filtr stoi w FilterGroup z podpisem nad polem, a SegmentedField ma size="field", więc pola w rzędzie mają
 * równą wysokość. Raport wkłada w te miejsca swoje pola, układ pilnują klocki.
 */

/** Góra raportu: powrót do listy, tytuł z aktualnością danych i opis; {@code actions} stoją po prawej. */
export function ReportHeader({
  title,
  freshness,
  actions,
  back = { to: salesPaths.overview, label: 'Wszystkie raporty' },
  children,
}: {
  title: string
  /** Dokąd prowadzi powrót, gdy raport nie stoi w Raportach (np. Koszty garmażu w Produkcji). */
  back?: { to: string; label: string }
  /** Zwykle ReportFreshness z datą raportu, z którego liczono. */
  freshness?: ReactNode
  actions?: ReactNode
  /** Opis raportu: co liczy i skąd bierze dane. */
  children?: ReactNode
}) {
  const embedded = useContext(EmbeddedReportContext)
  const own = usePageName(title)
  const description = own?.description ?? children
  return (
    <>
      <span data-wide-page hidden />
      {!embedded && <BackLink to={back.to}>{back.label}</BackLink>}
      <header className="mb-4 flex flex-wrap items-start justify-between gap-x-6 gap-y-3">
        <div className="max-w-3xl min-w-0">
          <div className="mb-1 flex flex-wrap items-center gap-x-3 gap-y-1">
            <h2 className="text-xl font-semibold tracking-tight">{own?.label ?? title}</h2>
            {freshness}
          </div>
          {description && !embedded && <p className="text-sm text-pretty text-muted-foreground">{description}</p>}
        </div>
        {actions && <div className="flex flex-wrap gap-2">{actions}</div>}
      </header>
    </>
  )
}

/**
 * Karta filtrów raportu; {@code hint} to podpowiedź do wybranych filtrów pod nimi. W panelu obok rozmowy z asystentem
 * filtry są zwinięte: asystent już je ustawił, a osoba czeka na tabelę.
 */
export function ReportFilters({
  hint,
  className,
  children,
}: {
  hint?: ReactNode
  className?: string
  children: ReactNode
}) {
  const embedded = useContext(EmbeddedReportContext)
  const [open, setOpen] = useState(false)
  if (embedded && !open) {
    return (
      <div className="mb-4 flex flex-wrap items-center gap-x-3 gap-y-2">
        <Button variant="outline" aria-expanded={false} onClick={() => setOpen(true)}>
          <SlidersHorizontalIcon data-icon="inline-start" />
          Zmień filtry
        </Button>
        {hint && <div className="min-w-0 flex-1 text-sm text-pretty text-muted-foreground">{hint}</div>}
      </div>
    )
  }
  return (
    <Card className={cn('mb-4 gap-4 p-4', className)}>
      {embedded && (
        <Button variant="outline" className="self-start" aria-expanded onClick={() => setOpen(false)}>
          <SlidersHorizontalIcon data-icon="inline-start" />
          Zwiń filtry
        </Button>
      )}
      {children}
      {hint && <div className="text-sm text-pretty text-muted-foreground">{hint}</div>}
    </Card>
  )
}

/** Rząd krótkich filtrów (okres, tryby, progi) obok siebie, zawijany na wąskim ekranie. */
export function ReportFilterRow({ children }: { children: ReactNode }) {
  return <div className="flex flex-wrap items-start gap-x-6 gap-y-4">{children}</div>
}

/** Szerokie filtry (nomenklatura, dostawca) w równych kolumnach. */
export function ReportFilterGrid({ children, className }: { children: ReactNode; className?: string }) {
  return <div className={cn('grid gap-x-6 gap-y-4 lg:grid-cols-2', className)}>{children}</div>
}

/** Przełączniki raportu w kolumnach pod resztą filtrów. */
export function ReportSwitches({ children }: { children: ReactNode }) {
  return <div className="grid gap-x-6 gap-y-3 border-t pt-4 sm:grid-cols-2 xl:grid-cols-3">{children}</div>
}

/** Przełącznik filtra: zwarty, bez ramki, opis drobnym drukiem pod nazwą. */
export function FilterSwitch({
  label,
  description,
  checked,
  onCheckedChange,
}: {
  label: string
  description?: ReactNode
  checked: boolean
  onCheckedChange: (checked: boolean) => void
}) {
  return (
    <label className="flex cursor-pointer items-start gap-3">
      <Switch checked={checked} onCheckedChange={onCheckedChange} className="mt-0.5" />
      <span className="grid gap-0.5">
        <span className="text-sm font-medium">{label}</span>
        {description && <span className="text-xs text-pretty text-muted-foreground">{description}</span>}
      </span>
    </label>
  )
}

/** Kafelki sum nad tabelą; kolumny dopasowują się do liczby kafelków. */
export function ReportStats({
  children,
  className,
  'aria-busy': busy,
}: {
  children: ReactNode
  className?: string
  'aria-busy'?: boolean
}) {
  return (
    <div aria-busy={busy} className={cn('mb-4 grid grid-cols-[repeat(auto-fit,minmax(14rem,1fr))] gap-3', className)}>
      {children}
    </div>
  )
}

/** Pasek nad tabelą: szukajka po lewej, działania na całej liście po prawej. */
export function ReportToolbar({ search, children }: { search?: ReactNode; children?: ReactNode }) {
  return (
    <div className="mb-3 flex flex-wrap items-center gap-2">
      {search && <div className="max-w-md min-w-56 flex-1">{search}</div>}
      {children && <div className="ml-auto flex flex-wrap justify-end gap-2">{children}</div>}
    </div>
  )
}

/** Pusty wynik w miejscu tabeli. */
export function ReportEmpty({ children = 'Żaden artykuł nie spełnia tych filtrów.' }: { children?: ReactNode }) {
  return (
    <p className="rounded-lg border border-dashed px-4 py-8 text-center text-sm text-muted-foreground">{children}</p>
  )
}

/** Błąd liczenia raportu z ponowieniem. */
export function ReportError({ onRetry, error }: { onRetry: () => void; error?: unknown }) {
  return (
    <Card className="items-center px-6 py-10 text-center">
      <p className="font-medium">{error instanceof ApiError ? error.message : 'Nie udało się policzyć raportu'}</p>
      <Button variant="outline" onClick={onRetry}>
        Spróbuj ponownie
      </Button>
    </Card>
  )
}
