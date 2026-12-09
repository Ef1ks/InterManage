import { useState } from 'react'
import { MoonIcon } from 'lucide-react'
import { toast } from 'sonner'

import { DateField, Form, FormActions, FormNote, SelectField } from '@/components/form'
import { LoadingPanel } from '@/components/LoadingPanel'
import { Button } from '@/components/ui/button'
import { Card } from '@/components/ui/card'
import { ApiError } from '@/lib/api'
import { addDays, formatShortDate, todayIso } from '@/lib/dates'

import { useCollectorNight, useDisableCollectorNight, useEnableCollectorNight } from './api'

/** Jak `CollectorNightSyncService.MAX_NIGHTS`. */
const MAX_NIGHTS = 14

const nightsLabel = (count: number) => {
  const tens = count % 100
  const ones = count % 10
  if (count === 1) return '1 noc'
  if (ones >= 2 && ones <= 4 && (tens < 12 || tens > 14)) return `${count} noce`
  return `${count} nocy`
}

const NIGHT_OPTIONS = Array.from({ length: MAX_NIGHTS }, (_, index) => ({
  value: String(index + 1),
  label: nightsLabel(index + 1),
}))

const errorMessage = (error: unknown, fallback: string) => (error instanceof ApiError ? error.message : fallback)

/**
 * Łączenie w nocy (Kolektory, Urządzenia): od 22:00 do 5:00 kolektory same nie łączą się z serwerem. Na nocną pracę
 * (np. inwenturę) sklep włącza łączenie na kilka nocy, najpóźniej dzień wcześniej, bo kolektor dowiaduje się o tym
 * na podstawce przed 22:00.
 */
export function CollectorNightSettings({ storeId }: { storeId: string }) {
  const night = useCollectorNight(storeId)
  const enable = useEnableCollectorNight(storeId)
  const disable = useDisableCollectorNight(storeId)
  const tomorrow = addDays(todayIso(), 1)
  const [firstNight, setFirstNight] = useState(tomorrow)
  const [count, setCount] = useState('1')

  if (night.isPending) return <LoadingPanel className="h-56 rounded-xl" />
  if (night.isError) {
    return (
      <p className="text-sm text-red-700 dark:text-red-300">
        {errorMessage(night.error, 'Nie udało się wczytać ustawień nocy.')}
      </p>
    )
  }
  const { firstNight: from, lastNight: to } = night.data
  const first = firstNight < tomorrow ? tomorrow : firstNight

  const submit = () =>
    enable.mutate(
      { firstNight: first, nights: Number(count) },
      {
        onSuccess: () => toast.success('Kolektory połączą się także w wybrane noce.'),
        onError: (error) => toast.error(errorMessage(error, 'Nie udało się włączyć łączenia w nocy.')),
      },
    )

  const turnOff = () =>
    disable.mutate(undefined, {
      onSuccess: () => toast.success('Kolektory znów nie łączą się od 22:00 do 5:00.'),
      onError: (error) => toast.error(errorMessage(error, 'Nie udało się wyłączyć łączenia w nocy.')),
    })

  return (
    <Card className="grid gap-3 p-4">
      <div className="grid max-w-prose gap-1">
        <h3 className="flex items-center gap-2 font-medium">
          <MoonIcon aria-hidden className="size-4 text-muted-foreground" />
          Łączenie w nocy
        </h3>
        <p className="text-sm text-muted-foreground">
          Od 22:00 do 5:00 kolektory same nie łączą się z serwerem. Działa tylko to, co zleci pracownik: „Pobierz dane
          teraz” i wysłanie listy. Na nocną pracę, np. inwenturę, włącz łączenie na wybrane noce.
        </p>
      </div>

      {from && to && (
        <div className="flex flex-wrap items-center justify-between gap-2 rounded-lg bg-sky-200 px-3 py-2 text-sm text-sky-950 dark:bg-sky-900/60 dark:text-sky-100">
          <span>
            Włączone od {formatShortDate(from)}, 22:00 do {formatShortDate(addDays(to, 1))}, 5:00
          </span>
          <Button variant="outline" size="sm" onClick={turnOff} loading={disable.isPending}>
            Wyłącz
          </Button>
        </div>
      )}

      <Form
        onSubmit={(event) => {
          event.preventDefault()
          submit()
        }}
      >
        <div className="grid gap-3 sm:grid-cols-2">
          <DateField
            label="Pierwsza noc (od 22:00)"
            value={first}
            onChange={setFirstNight}
            min={tomorrow}
            shortcuts={[
              { label: 'Jutro', value: tomorrow },
              { label: 'Pojutrze', value: addDays(tomorrow, 1) },
            ]}
          />
          <SelectField label="Ile nocy" options={NIGHT_OPTIONS} value={count} onChange={setCount} />
        </div>
        <FormNote>
          Najwcześniej od jutra: w nocy kolektor nie pyta serwera, więc o zmianie dowiaduje się na podstawce przed
          22:00. Ostatnia noc kończy się {formatShortDate(addDays(first, Number(count)))} o 5:00.
        </FormNote>
        <FormActions>
          <Button type="submit" loading={enable.isPending}>
            {from ? 'Zmień noce' : 'Włącz łączenie w nocy'}
          </Button>
        </FormActions>
      </Form>
    </Card>
  )
}
