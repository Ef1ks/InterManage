import { useState } from 'react'
import { toast } from 'sonner'

import { DateField, Form, FormActions, TextField, TimeField } from '@/components/form'
import { Button } from '@/components/ui/button'
import { ApiError } from '@/lib/api'
import { toIsoDate, todayIso } from '@/lib/dates'
import type { StoreInventory } from '@/lib/types'

import { useSaveInventory } from './api'

const timeOf = (date: Date) =>
  `${String(date.getHours()).padStart(2, '0')}:${String(date.getMinutes()).padStart(2, '0')}`

/** Numer inwentury z Mercalys, nazwa i początek liczenia (od niego liczą się wgrane pliki). */
export function InventoryForm({
  storeId,
  inventory,
  onDone,
}: {
  storeId: string
  /** Zmiana trwającej; bez niej nowa. */
  inventory?: StoreInventory
  onDone?: () => void
}) {
  const save = useSaveInventory(storeId, inventory?.id)
  const [start] = useState(() => (inventory ? new Date(inventory.startedAt) : new Date()))
  const [number, setNumber] = useState(inventory ? String(inventory.number) : '')
  const [name, setName] = useState(inventory?.name ?? '')
  const [date, setDate] = useState(toIsoDate(start))
  const [time, setTime] = useState(timeOf(start))
  const [checked, setChecked] = useState(false)

  const startedAt = date && time ? new Date(`${date}T${time}`) : null
  const numberError = !/^\d{1,8}$/.test(number) || Number(number) < 1 ? 'Wpisz numer z Mercalys, same cyfry' : undefined
  const startError = !startedAt ? 'Wybierz dzień i godzinę' : undefined

  const submit = () => {
    setChecked(true)
    if (numberError || !startedAt) return
    save.mutate(
      { number: Number(number), name, startedAt: startedAt.toISOString() },
      {
        onSuccess: (saved) => {
          toast.success(inventory ? 'Zapisano zmiany' : `Inwentura ${saved.number} trwa`, {
            description: inventory ? undefined : 'Pliki z kolektorów wczytają się pod ten numer.',
          })
          onDone?.()
        },
      },
    )
  }

  return (
    <Form
      error={save.error ? (save.error instanceof ApiError ? save.error.message : 'Brak połączenia z serwerem') : null}
      onSubmit={(event) => {
        event.preventDefault()
        submit()
      }}
    >
      <div className="grid gap-4 sm:grid-cols-2">
        <TextField
          label="Nr inwentury z Mercalys"
          inputMode="numeric"
          autoComplete="off"
          maxLength={8}
          value={number}
          error={checked ? numberError : undefined}
          onChange={(event) => setNumber(event.target.value.replace(/\D/g, ''))}
        />
        <TextField
          label="Nazwa (niekonieczna)"
          autoComplete="off"
          maxLength={100}
          value={name}
          onChange={(event) => setName(event.target.value)}
        />
        <DateField
          label="Początek liczenia"
          value={date}
          max={todayIso()}
          shortcuts={[{ label: 'Dzisiaj', value: todayIso() }]}
          error={checked ? startError : undefined}
          onChange={setDate}
        />
        <TimeField label="Godzina" value={time} onChange={setTime} />
      </div>
      <FormActions>
        <Button type="submit" size="lg" loading={save.isPending}>
          {inventory ? 'Zapisz' : 'Rozpocznij inwenturę'}
        </Button>
      </FormActions>
    </Form>
  )
}
