import { PrinterIcon } from 'lucide-react'
import { useState } from 'react'
import { toast } from 'sonner'

import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select'
import { type OrderPrintVariant, orderSectionsPrintPath, useOrderPrintSections } from '@/features/deli-order/api'
import { ApiError, printFile } from '@/lib/api'
import { cn } from '@/lib/utils'
import { LoadingPanel } from '@/components/LoadingPanel'

const VARIANTS: { variant: OrderPrintVariant; label: string; hint: string; form: boolean }[] = [
  { variant: 'ORDER', label: 'Zamówienie', hint: 'Zamówione pozycje z ilościami', form: false },
  { variant: 'ORDER_BLANK', label: 'Zamówienie in blanco', hint: 'Zamówione pozycje, bez ilości', form: false },
  {
    variant: 'FORM_BLANK',
    label: 'Cały formularz in blanco',
    hint: 'Wszystkie pozycje formularza, bez ilości',
    form: true,
  },
  {
    variant: 'FORM_WITH_QUANTITIES',
    label: 'Cały formularz z ilościami',
    hint: 'Wszystkie pozycje, zamówione ilości wpisane, reszta do dopisania',
    form: true,
  },
]

/** Wybrany wariant każdego działu (po nazwie), zapamiętany w przeglądarce: rzeźnia zwykle zamówienie, garmaż formularz. */
const STORAGE_KEY = 'intermanage.orderPrintVariants'

function rememberedVariants(): Record<string, OrderPrintVariant> {
  try {
    const value: unknown = JSON.parse(localStorage.getItem(STORAGE_KEY) ?? '{}')
    return value && typeof value === 'object' ? (value as Record<string, OrderPrintVariant>) : {}
  } catch {
    return {}
  }
}

function rememberVariants(variants: Record<string, OrderPrintVariant>) {
  try {
    localStorage.setItem(STORAGE_KEY, JSON.stringify({ ...rememberedVariants(), ...variants }))
  } catch {
    // Bez localStorage wybór obowiązuje do zamknięcia okna.
  }
}

/** Działy odznaczone przy ostatnim wydruku (po nazwie): kolejny wydruk startuje z tym samym wyborem. */
const SKIPPED_KEY = 'intermanage.orderPrintSkipped'

function rememberedSkipped(): string[] {
  try {
    const value: unknown = JSON.parse(localStorage.getItem(SKIPPED_KEY) ?? '[]')
    return Array.isArray(value) ? value.filter((item): item is string => typeof item === 'string') : []
  } catch {
    return []
  }
}

/** Działy tego wydruku zastępują swój wpis; odznaczone działy innych zamówień zostają. */
function rememberSkipped(all: string[], skipped: string[]) {
  try {
    const kept = rememberedSkipped().filter((section) => !all.includes(section))
    localStorage.setItem(SKIPPED_KEY, JSON.stringify([...kept, ...skipped]))
  } catch {
    // Bez localStorage wybór obowiązuje do zamknięcia okna.
  }
}

type Props = { storeId: string; orderId: string }

/**
 * Wydruk zamówienia: każdy dział na osobnej kartce i w swoim wariancie (np. rzeźnia samo zamówienie, garmaż cały
 * formularz z ilościami), bo kartki trafiają do różnych osób, a pracownicy dopisują długopisem towar ponad zamówienie.
 */
export function OrderPrintMenu({ storeId, orderId }: Props) {
  const [open, setOpen] = useState(false)
  return (
    <>
      <Button variant="outline" size="xl" onClick={() => setOpen(true)}>
        <PrinterIcon />
        Drukuj
      </Button>
      <Dialog open={open} onOpenChange={setOpen}>
        <DialogContent className="gap-5 p-6 sm:max-w-2xl">
          {open && <PrintForm storeId={storeId} orderId={orderId} onDone={() => setOpen(false)} />}
        </DialogContent>
      </Dialog>
    </>
  )
}

function PrintForm({ storeId, orderId, onDone }: Props & { onDone: () => void }) {
  const sections = useOrderPrintSections(storeId, orderId, true)
  const [chosen, setChosen] = useState<Record<string, OrderPrintVariant>>(rememberedVariants)
  const [skipped, setSkipped] = useState<string[]>(rememberedSkipped)
  const [printing, setPrinting] = useState(false)

  const ordered = sections.data?.order ?? []
  const form = sections.data?.form ?? []
  // Działy formularza, a po nich działy zamówienia spoza formularza.
  const all = [...form, ...ordered.filter((section) => !form.includes(section))]
  const optionsOf = (section: string) =>
    VARIANTS.filter((item) => (item.form ? form.includes(section) : ordered.includes(section)))
  const variantOf = (section: string): OrderPrintVariant | null => {
    const options = optionsOf(section)
    const wanted = chosen[section]
    if (wanted && options.some((option) => option.variant === wanted)) return wanted
    return options[0]?.variant ?? null
  }
  const printed = all.filter((section) => !skipped.includes(section) && variantOf(section) !== null)

  const setAll = (variant: OrderPrintVariant) =>
    setChosen((current) => {
      const next = { ...current }
      all.forEach((section) => {
        if (optionsOf(section).some((option) => option.variant === variant)) next[section] = variant
      })
      return next
    })
  const toggle = (section: string) =>
    setSkipped((current) =>
      current.includes(section) ? current.filter((item) => item !== section) : [...current, section],
    )

  const print = async () => {
    const variants = printed.map((section) => [section, variantOf(section)!] as [string, OrderPrintVariant])
    rememberVariants(Object.fromEntries(variants))
    rememberSkipped(
      all,
      skipped.filter((section) => all.includes(section)),
    )
    setPrinting(true)
    try {
      await printFile(orderSectionsPrintPath(storeId, orderId, variants))
      onDone()
    } catch (error) {
      toast.error(error instanceof ApiError ? error.message : 'Nie udało się przygotować wydruku')
    } finally {
      setPrinting(false)
    }
  }

  return (
    <>
      <DialogHeader>
        <DialogTitle>Drukuj zamówienie</DialogTitle>
        <DialogDescription>
          Każdy dział drukuje się na osobnej kartce, w swoim wariancie. Wybór działów i wariantów zapamiętujemy na
          następne wydruki.
        </DialogDescription>
      </DialogHeader>

      {sections.isError ? (
        <p className="text-sm text-destructive">Nie udało się wczytać działów.</p>
      ) : sections.isPending ? (
        <LoadingPanel className="h-24 rounded-lg" label="Wczytuję działy…" />
      ) : all.length === 0 ? (
        <p className="text-sm text-muted-foreground">Brak działów do wydruku.</p>
      ) : (
        <>
          {all.length > 1 && (
            <div className="flex flex-wrap items-center gap-1.5 text-sm">
              <span className="mr-1 text-muted-foreground">Wszystkie działy:</span>
              {VARIANTS.filter((item) => !item.form || form.length > 0).map((item) => (
                <Button key={item.variant} variant="outline" size="sm" onClick={() => setAll(item.variant)}>
                  {item.label}
                </Button>
              ))}
            </div>
          )}

          <ul className="divide-y rounded-xl border">
            {all.map((section) => {
              const options = optionsOf(section)
              const variant = variantOf(section)
              const off = skipped.includes(section)
              return (
                <li key={section} className="flex flex-wrap items-center gap-x-3 gap-y-2 px-3 py-2.5">
                  <label className="flex min-w-0 flex-1 cursor-pointer items-center gap-3 text-sm">
                    <input
                      type="checkbox"
                      checked={!off}
                      onChange={() => toggle(section)}
                      className="size-4 shrink-0 accent-foreground"
                    />
                    <span className={cn('min-w-0 truncate font-medium', off && 'text-muted-foreground')}>
                      {section}
                    </span>
                    {!ordered.includes(section) && (
                      <span className="shrink-0 text-xs text-muted-foreground">nic nie zamówiono</span>
                    )}
                  </label>
                  {variant && (
                    <Select
                      items={options.map((option) => ({ value: option.variant, label: option.label }))}
                      value={variant}
                      onValueChange={(value) =>
                        value && setChosen((current) => ({ ...current, [section]: value as OrderPrintVariant }))
                      }
                      disabled={off}
                    >
                      <SelectTrigger aria-label={`Wariant wydruku: ${section}`} className="h-9 w-64">
                        <SelectValue />
                      </SelectTrigger>
                      <SelectContent>
                        {options.map((option) => (
                          <SelectItem key={option.variant} value={option.variant}>
                            <span className="grid">
                              <span>{option.label}</span>
                              <span className="text-xs text-muted-foreground">{option.hint}</span>
                            </span>
                          </SelectItem>
                        ))}
                      </SelectContent>
                    </Select>
                  )}
                </li>
              )
            })}
          </ul>
          {form.length === 0 && (
            <p className="text-xs text-muted-foreground">
              Cały formularz nie jest dostępny: nie masz już dostępu do formularza dostawcy.
            </p>
          )}
        </>
      )}

      <Button size="xl" loading={printing} disabled={printed.length === 0} onClick={print}>
        <PrinterIcon />
        {printed.length === all.length ? 'Drukuj' : `Drukuj działy: ${printed.length}`}
      </Button>
    </>
  )
}
