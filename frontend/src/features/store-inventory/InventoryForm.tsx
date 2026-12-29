import { useState } from 'react'
import { toast } from 'sonner'

import { DateField, Form, FormActions, FormNote, TextField, TimeField } from '@/components/form'
import { Button } from '@/components/ui/button'
import { ApiError } from '@/lib/api'
import { addDays, toIsoDate, todayIso } from '@/lib/dates'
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
  const [stockDate, setStockDate] = useState(inventory?.stockDate ?? todayIso())
  const [checked, setChecked] = useState(false)

  const startedAt = date && time ? new Date(`${date}T${time}`) : null
  const numberError = !/^\d{1,8}$/.test(number) || Number(number) < 1 ? 'Wpisz numer z Mercalys, same cyfry' : undefined
  const stockError = !stockDate ? 'Wybierz dzień' : undefined
  /** Zmiana dnia zdejmuje zatrzymane stany; mówi o tym też przycisk, więc zapis jest potwierdzeniem. */
  const releases = Boolean(inventory?.stockFrozenAt) && stockDate !== '' && stockDate !== inventory?.stockDate
  const startError = !startedAt ? 'Wybierz dzień i godzinę' : undefined

  const submit = () => {
    setChecked(true)
    if (numberError || !startedAt || !stockDate) return
    save.mutate(
      { number: Number(number), name, startedAt: startedAt.toISOString(), stockDate },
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
        <DateField
          className="sm:col-span-2"
          label="Dzień zatrzymania stanów"
          value={stockDate}
          max={addDays(todayIso(), 60)}
          shortcuts={[
            { label: 'Dzisiaj', value: todayIso() },
            { label: 'Jutro', value: addDays(todayIso(), 1) },
          ]}
          error={checked ? stockError : undefined}
          hint="Policzone porównujemy ze stanem z pierwszego raportu tego dnia. Liczycie wieczorem po zamknięciu? Wybierz jutro: poranny raport ma już całą sprzedaż."
          onChange={setStockDate}
        />
      </div>
      {releases && (
        <FormNote>
          Stany są już zatrzymane. Po zmianie dnia różnice policzą się od nowa. Powrót do poprzedniego dnia przywróci
          obecne stany.
        </FormNote>
      )}
      <FormActions>
        <Button type="submit" size="lg" loading={save.isPending}>
          {releases ? 'Zapisz i zmień stany' : inventory ? 'Zapisz' : 'Rozpocznij inwenturę'}
        </Button>
      </FormActions>
    </Form>
  )
}
