import { useState } from 'react'
import { useForm } from 'react-hook-form'
import { toast } from 'sonner'

import { Form, FormActions, TextField } from '@/components/form'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { useSaveOfferSettings, type OfferSettings } from '@/features/supplier-offers/api'
import { applyServerErrors } from '@/lib/form-errors'

/** Progi zamawiacza dla całego sklepu: kiedy towar z bazy zostaje na liście i co uznajemy za przecenę. */
export function OfferSettingsDialog({
  storeId,
  open,
  onOpenChange,
  settings,
}: {
  storeId: string
  open: boolean
  onOpenChange: (open: boolean) => void
  settings: OfferSettings
}) {
  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent className="gap-5 p-6 sm:max-w-md">
        <DialogHeader>
          <DialogTitle className="text-lg">Ustawienia zamawiacza</DialogTitle>
          <DialogDescription>Obowiązują wszystkich w tym sklepie.</DialogDescription>
        </DialogHeader>
        {open && <SettingsForm storeId={storeId} settings={settings} onSaved={() => onOpenChange(false)} />}
      </DialogContent>
    </Dialog>
  )
}

function SettingsForm({
  storeId,
  settings,
  onSaved,
}: {
  storeId: string
  settings: OfferSettings
  onSaved: () => void
}) {
  const save = useSaveOfferSettings(storeId)
  const [formError, setFormError] = useState<string | null>(null)
  const {
    register,
    handleSubmit,
    setError,
    formState: { errors },
  } = useForm<OfferSettings>({ defaultValues: settings })
  const percent = {
    valueAsNumber: true,
    validate: (value: number) => (value >= 1 && value <= 60) || 'Wpisz od 1 do 60%',
  }

  return (
    <Form
      error={formError}
      onSubmit={handleSubmit((values) => {
        setFormError(null)
        save.mutate(values, {
          onSuccess: () => {
            toast.success('Zapisano ustawienia zamawiacza')
            onSaved()
          },
          onError: (error) => setFormError(applyServerErrors(error, setError, ['baseDiscountPercent', 'dealPercent'])),
        })
      })}
    >
      <TextField
        label="Taniej od bazy o co najmniej (%)"
        type="number"
        step="any"
        hint="Towar z cadencier jest ukryty, chyba że hurtownia ma go o tyle taniej niż baza."
        error={errors.baseDiscountPercent?.message}
        {...register('baseDiscountPercent', percent)}
      />
      <TextField
        label="Na przecenie od (%)"
        type="number"
        step="any"
        hint="O tyle taniej niż w naszej ostatniej dostawie od dowolnego dostawcy, także z bazy."
        error={errors.dealPercent?.message}
        {...register('dealPercent', percent)}
      />
      <FormActions>
        <Button type="submit" size="xl" loading={save.isPending}>
          Zapisz
        </Button>
      </FormActions>
    </Form>
  )
}
