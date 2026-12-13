import { useState } from 'react'
import { CheckIcon, ClockIcon, PlusIcon, Trash2Icon } from 'lucide-react'
import { useForm } from 'react-hook-form'
import { toast } from 'sonner'

import { Form, FormActions, TextField } from '@/components/form'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import {
  useAddOfferSender,
  useDeleteOfferSender,
  useRestoreOfferSender,
  type OfferSender,
  type UnknownOfferSender,
} from '@/features/supplier-offers/api'
import { ApiError } from '@/lib/api'
import { applyServerErrors } from '@/lib/form-errors'

type SenderForm = { address: string; name: string }

const lastOffer = new Intl.DateTimeFormat('pl-PL', {
  day: 'numeric',
  month: 'short',
  hour: '2-digit',
  minute: '2-digit',
})

/**
 * Lista hurtowni, od których wczytujemy oferty: pełny adres nadawcy albo cała domena. Pod spodem nadawcy plików .txt
 * spoza listy z ostatnich 30 dni: „Dodaj” wpisuje ich do formularza, a po zapisie ich maile wczytują się same.
 */
export function OfferSendersDialog({
  storeId,
  open,
  onOpenChange,
  senders,
  unknownSenders,
  canEdit,
}: {
  storeId: string
  open: boolean
  onOpenChange: (open: boolean) => void
  senders: OfferSender[]
  unknownSenders: UnknownOfferSender[]
  canEdit: boolean
}) {
  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent className="gap-5 p-6 sm:max-w-2xl">
        <DialogHeader>
          <DialogTitle className="text-lg">Hurtownie z ofertami</DialogTitle>
          <DialogDescription>
            Oferty wczytujemy tylko z maili od tych adresów. Od 6:00 skrzynka jest sprawdzana co 20 minut, dopóki każda
            hurtownia nie przyśle dzisiejszej oferty.
          </DialogDescription>
        </DialogHeader>
        {open && (
          <SendersContent storeId={storeId} senders={senders} unknownSenders={unknownSenders} canEdit={canEdit} />
        )}
      </DialogContent>
    </Dialog>
  )
}

function SendersContent({
  storeId,
  senders,
  unknownSenders,
  canEdit,
}: {
  storeId: string
  senders: OfferSender[]
  unknownSenders: UnknownOfferSender[]
  canEdit: boolean
}) {
  const add = useAddOfferSender(storeId)
  const remove = useDeleteOfferSender(storeId)
  const restore = useRestoreOfferSender(storeId)
  const [formError, setFormError] = useState<string | null>(null)
  const {
    register,
    handleSubmit,
    setError,
    setValue,
    reset,
    setFocus,
    formState: { errors },
  } = useForm<SenderForm>({ defaultValues: { address: '', name: '' } })

  const onSubmit = handleSubmit((values) => {
    setFormError(null)
    add.mutate(values, {
      onSuccess: (sender) => {
        reset()
        toast.success(
          sender.receivedToday
            ? `Dodano ${sender.name}. Dzisiejsza oferta już się wczytała.`
            : `Dodano ${sender.name}. Oferta wczyta się po przyjściu maila.`,
        )
      },
      onError: (error) => setFormError(applyServerErrors(error, setError, ['address', 'name'])),
    })
  })

  const deleteSender = (sender: OfferSender) =>
    remove.mutate(sender.id, {
      onSuccess: () =>
        toast.success(`Usunięto ${sender.name} z listy hurtowni`, {
          action: {
            label: 'Przywróć',
            onClick: () =>
              restore.mutate(sender.id, {
                onError: (error) =>
                  toast.error(error instanceof ApiError ? error.message : 'Nie udało się przywrócić hurtowni.'),
              }),
          },
        }),
      onError: (error) => toast.error(error instanceof ApiError ? error.message : 'Nie udało się usunąć hurtowni.'),
    })

  const prefill = (unknown: UnknownOfferSender) => {
    setValue('address', unknown.address)
    setValue('name', unknown.name ?? unknown.address.split('@')[1] ?? '')
    setFocus('name')
  }

  return (
    <>
      {senders.length === 0 ? (
        <p className="rounded-lg border border-dashed px-4 py-6 text-center text-sm text-muted-foreground">
          Lista jest pusta, więc żadna oferta się nie wczyta. Dodaj adres hurtowni poniżej.
        </p>
      ) : (
        <ul className="divide-y rounded-lg border">
          {senders.map((sender) => (
            <li key={sender.id} className="flex items-center gap-3 px-4 py-2.5">
              <div className="min-w-0 flex-1">
                <div className="truncate font-medium">{sender.name}</div>
                <div className="truncate text-xs text-muted-foreground">
                  {sender.address.startsWith('@') ? `cała domena ${sender.address}` : sender.address}
                </div>
              </div>
              <SenderStatus sender={sender} />
              {canEdit && (
                <Button
                  variant="ghost"
                  size="icon"
                  aria-label={`Usuń ${sender.name}`}
                  title="Usuń z listy"
                  onClick={() => deleteSender(sender)}
                >
                  <Trash2Icon />
                </Button>
              )}
            </li>
          ))}
        </ul>
      )}

      {canEdit && unknownSenders.length > 0 && (
        <section className="flex flex-col gap-2">
          <h3 className="text-sm font-medium">Pliki .txt od nadawców spoza listy</h3>
          <ul className="divide-y rounded-lg border">
            {unknownSenders.map((unknown) => (
              <li key={unknown.address} className="flex items-center gap-3 px-4 py-2.5">
                <div className="min-w-0 flex-1">
                  <div className="truncate font-medium">{unknown.name ?? unknown.address}</div>
                  <div className="truncate text-xs text-muted-foreground">
                    {unknown.address} · {unknown.mails === 1 ? '1 mail' : `maile: ${unknown.mails}`}
                    {unknown.lastSubject && ` · „${unknown.lastSubject}”`}
                  </div>
                </div>
                <Button variant="outline" size="sm" onClick={() => prefill(unknown)}>
                  <PlusIcon />
                  Dodaj
                </Button>
              </li>
            ))}
          </ul>
        </section>
      )}

      {canEdit && (
        <Form onSubmit={onSubmit} error={formError}>
          <div className="grid gap-4 sm:grid-cols-2">
            <TextField
              label="Adres e-mail albo @domena"
              autoComplete="off"
              hint="Np. handlowiec@hurtownia.pl albo @hurtownia.pl dla wszystkich adresów."
              error={errors.address?.message}
              {...register('address', {
                validate: (value) => value.trim() !== '' || 'Wpisz adres e-mail albo domenę hurtowni',
              })}
            />
            <TextField
              label="Nazwa hurtowni"
              autoComplete="off"
              error={errors.name?.message}
              {...register('name', {
                validate: (value) => value.trim() !== '' || 'Wpisz nazwę hurtowni',
                maxLength: { value: 200, message: 'Maksymalnie 200 znaków' },
              })}
            />
          </div>
          <FormActions>
            <Button type="submit" loading={add.isPending}>
              <PlusIcon />
              Dodaj hurtownię
            </Button>
          </FormActions>
        </Form>
      )}
    </>
  )
}

function SenderStatus({ sender }: { sender: OfferSender }) {
  if (sender.receivedToday && sender.lastOfferAt) {
    return (
      <span className="flex shrink-0 items-center gap-1 text-xs font-medium text-success">
        <CheckIcon className="size-3.5" aria-hidden />
        Dziś {lastOffer.format(new Date(sender.lastOfferAt)).split(', ').pop()}
      </span>
    )
  }
  return (
    <span className="flex shrink-0 items-center gap-1 text-xs text-muted-foreground">
      <ClockIcon className="size-3.5" aria-hidden />
      {sender.lastOfferAt ? `Czekamy · ostatnia ${lastOffer.format(new Date(sender.lastOfferAt))}` : 'Czekamy'}
    </span>
  )
}
