import { useState } from 'react'
import { Controller, useForm } from 'react-hook-form'
import { toast } from 'sonner'

import { Form, FormActions, SwitchField, TextField } from '@/components/form'
import { GusButton } from '@/components/GusButton'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { useSaveStore } from '@/features/settings/api'
import { applyServerErrors } from '@/lib/form-errors'
import type { Store } from '@/lib/types'

const NIP_WEIGHTS = [6, 5, 7, 2, 3, 4, 5, 6, 7]

/** Pusty albo 10 cyfr z poprawną sumą kontrolną (myślniki i spacje pomijamy) - tak samo sprawdza serwer. */
function isValidNip(value: string) {
  const digits = value.replace(/[\s-]/g, '')
  if (digits === '') return true
  if (!/^\d{10}$/.test(digits)) return false
  const sum = NIP_WEIGHTS.reduce((total, weight, index) => total + weight * Number(digits[index]), 0)
  return sum % 11 === Number(digits[9])
}

type StoreForm = {
  number: string
  name: string
  address: string
  nip: string
  active: boolean
  testMode: boolean
}

type Props = {
  open: boolean
  onOpenChange: (open: boolean) => void
  /** Brak = nowy sklep. */
  store?: Store
}

export function StoreFormDialog({ open, onOpenChange, store }: Props) {
  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent className="gap-5 p-6 sm:max-w-md">
        {open && <StoreFormBody key={store?.id ?? 'new'} store={store} onDone={() => onOpenChange(false)} />}
      </DialogContent>
    </Dialog>
  )
}

function StoreFormBody({ store, onDone }: { store?: Store; onDone: () => void }) {
  const saveStore = useSaveStore()
  const [formError, setFormError] = useState<string | null>(null)
  const isNew = store === undefined

  const {
    register,
    control,
    handleSubmit,
    setError,
    setValue,
    watch,
    formState: { errors },
  } = useForm<StoreForm>({
    defaultValues: {
      number: store?.number ?? '',
      name: store?.name ?? '',
      address: store?.address ?? '',
      nip: store?.nip ?? '',
      active: store?.active ?? true,
      testMode: store?.testMode ?? false,
    },
  })

  const onSubmit = handleSubmit((values) => {
    setFormError(null)
    saveStore.mutate(
      { id: store?.id, request: { ...values, number: values.number.trim(), nip: values.nip.trim() } },
      {
        onSuccess: (saved) => {
          toast.success(isNew ? `Dodano sklep ${saved.number}` : 'Zapisano zmiany')
          onDone()
        },
        onError: (error) => setFormError(applyServerErrors(error, setError, ['number', 'name', 'address', 'nip'])),
      },
    )
  })

  return (
    <Form onSubmit={onSubmit} error={formError}>
      <DialogHeader>
        <DialogTitle className="text-lg">{isNew ? 'Nowy sklep' : `Sklep ${store.number}`}</DialogTitle>
        <DialogDescription>
          Numer musi się zgadzać z numerem punktu sprzedaży w raportach, inaczej import zostanie odrzucony.
        </DialogDescription>
      </DialogHeader>

      <TextField
        label="Numer punktu sprzedaży"
        inputMode="numeric"
        autoComplete="off"
        autoFocus={isNew}
        hint="Np. 10023 - jest w pierwszym wierszu raportu."
        error={errors.number?.message}
        {...register('number', {
          required: 'Podaj numer sklepu',
          pattern: { value: /^\s*\d{1,20}\s*$/, message: 'Numer sklepu to same cyfry, np. 10023' },
        })}
      />

      <TextField
        label="Nazwa"
        autoComplete="off"
        hint="Tak sklep będzie widoczny w przełączniku, np. Zielona Góra - Kisielińska."
        error={errors.name?.message}
        {...register('name', {
          required: 'Podaj nazwę sklepu',
          maxLength: { value: 100, message: 'Maksymalnie 100 znaków' },
        })}
      />

      <div className="flex items-start gap-2">
        <TextField
          label="NIP firmy (opcjonalnie)"
          inputMode="numeric"
          autoComplete="off"
          className="min-w-0 flex-1"
          hint="Sklepy z tym samym NIP-em dzielą połączenie z KSeF - certyfikat wgrywa się raz dla całej firmy."
          error={errors.nip?.message}
          {...register('nip', {
            validate: (value) => isValidNip(value) || 'Nieprawidłowy NIP',
          })}
        />
        {/* Nazwa sklepu to jego nazwa w przełączniku, nie nazwa firmy, więc GUS uzupełnia tylko adres. */}
        <GusButton
          nip={watch('nip')}
          onFound={(company) => {
            setValue('nip', company.nip, { shouldDirty: true, shouldValidate: true })
            setValue('address', company.address ?? '', { shouldDirty: true, shouldValidate: true })
          }}
        />
      </div>

      <TextField
        label="Adres (opcjonalnie)"
        autoComplete="off"
        error={errors.address?.message}
        {...register('address', { maxLength: { value: 255, message: 'Maksymalnie 255 znaków' } })}
      />

      {!isNew && (
        <Controller
          control={control}
          name="active"
          render={({ field }) => (
            <SwitchField
              label="Sklep aktywny"
              description="Wyłączony sklep znika pracownikom z wyboru. Dane i historia importów zostają."
              checked={field.value}
              onCheckedChange={field.onChange}
            />
          )}
        />
      )}

      <Controller
        control={control}
        name="testMode"
        render={({ field }) => (
          <SwitchField
            label="Tryb testowy"
            description="Automatyzacje w budowie działają tylko w tym sklepie, np. Przyjęcie dostaw z telefonu."
            checked={field.value}
            onCheckedChange={field.onChange}
          />
        )}
      />

      <FormActions>
        <Button type="button" variant="outline" size="lg" onClick={onDone}>
          Anuluj
        </Button>
        <Button type="submit" size="lg" loading={saveStore.isPending}>
          {isNew ? 'Dodaj sklep' : 'Zapisz zmiany'}
        </Button>
      </FormActions>
    </Form>
  )
}
