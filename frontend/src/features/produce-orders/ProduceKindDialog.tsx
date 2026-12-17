import { useState } from 'react'
import { Trash2Icon } from 'lucide-react'
import { Controller, useForm } from 'react-hook-form'
import { toast } from 'sonner'

import {
  Form,
  FormActions,
  SearchableSelectField,
  SelectField,
  SwitchField,
  TextareaField,
  TextField,
} from '@/components/form'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import {
  restoreProduceKind,
  useDeleteProduceKind,
  useMoveProduceName,
  useUpdateProduceKind,
} from '@/features/produce-orders/api'
import { CATEGORIES, CATEGORY_LABELS, errorText, MONTHS } from '@/features/produce-orders/format'
import { applyServerErrors } from '@/lib/form-errors'
import type { ProduceArticleName, ProduceCategory, ProduceKind } from '@/lib/types'

const CATEGORY_OPTIONS = CATEGORIES.map((value) => ({ value, label: CATEGORY_LABELS[value] }))
const ORIGIN_OPTIONS = [
  { value: 'P', label: 'Polskie' },
  { value: 'I', label: 'Z importu' },
  { value: '-', label: 'Brak' },
]
const NOT_PRODUCE = 'none'

type Values = {
  name: string
  category: ProduceCategory
  core: boolean
  shelfLifeDays: string
  note: string
  months: { demand: string; origin: string }[]
}

const isWhole = (value: string, min: number, max: number) =>
  /^\d+$/.test(value.trim()) && Number(value) >= min && Number(value) <= max

/** Poprawianie rodzaju w kalendarzu: sezon, trwałość i artykuły, które do niego należą. */
export function ProduceKindDialog({
  storeId,
  kind,
  kinds,
  onClose,
}: {
  storeId: string
  kind: ProduceKind
  kinds: ProduceKind[]
  onClose: () => void
}) {
  const save = useUpdateProduceKind(storeId, kind.id)
  const remove = useDeleteProduceKind(storeId, kind.id)
  const [formError, setFormError] = useState<string | null>(null)
  const {
    register,
    control,
    handleSubmit,
    setError,
    formState: { errors },
  } = useForm<Values>({
    defaultValues: {
      name: kind.name,
      category: kind.category,
      core: kind.core,
      shelfLifeDays: kind.shelfLifeDays?.toString() ?? '',
      note: kind.note ?? '',
      months: MONTHS.map((_, index) => ({
        demand: kind.monthDemand?.[index]?.toString() ?? '',
        origin: kind.monthOrigins?.[index] ?? 'P',
      })),
    },
  })

  const onSubmit = handleSubmit((values) => {
    setFormError(null)
    save.mutate(
      {
        name: values.name,
        category: values.category,
        core: values.core,
        shelfLifeDays: Number(values.shelfLifeDays),
        note: values.note,
        monthDemand: values.months.map((month) => Number(month.demand)),
        monthOrigins: values.months.map((month) => month.origin).join(''),
      },
      {
        onSuccess: () => {
          toast.success(`Zapisano: ${values.name}`)
          onClose()
        },
        onError: (error) => setFormError(applyServerErrors(error, setError, ['name', 'shelfLifeDays', 'note'])),
      },
    )
  })

  const onDelete = () =>
    remove.mutate(undefined, {
      onSuccess: () => {
        onClose()
        toast.success(`Usunięto z kalendarza: ${kind.name}`, {
          action: {
            label: 'Przywróć',
            onClick: () =>
              void restoreProduceKind(storeId, kind.id).catch((error: unknown) =>
                toast.error(errorText(error, 'Nie udało się przywrócić rodzaju')),
              ),
          },
        })
      },
      onError: (error) => toast.error(errorText(error, 'Nie udało się usunąć rodzaju')),
    })

  return (
    <Dialog open onOpenChange={(open) => !open && onClose()}>
      <DialogContent className="sm:max-w-3xl">
        <DialogHeader>
          <DialogTitle>{kind.name}</DialogTitle>
          <DialogDescription>Zmiana działa w propozycjach wszystkich sklepów.</DialogDescription>
        </DialogHeader>
        <Form onSubmit={onSubmit} error={formError}>
          <div className="grid gap-4 sm:grid-cols-[2fr_1fr_1fr]">
            <TextField
              label="Nazwa"
              error={errors.name?.message}
              {...register('name', { validate: (value) => value.trim() !== '' || 'Podaj nazwę' })}
            />
            <Controller
              control={control}
              name="category"
              render={({ field }) => (
                <SelectField label="Dział" options={CATEGORY_OPTIONS} value={field.value} onChange={field.onChange} />
              )}
            />
            <TextField
              label="Trwałość (dni)"
              inputMode="numeric"
              error={errors.shelfLifeDays?.message}
              {...register('shelfLifeDays', { validate: (value) => isWhole(value, 1, 180) || 'Od 1 do 180' })}
            />
          </div>
          <Controller
            control={control}
            name="core"
            render={({ field }) => (
              <SwitchField
                label="Podstawowy asortyment"
                description="Powinien być w sklepie zawsze, gdy ma sezon. Propozycja przypomni, jeśli go brakuje."
                checked={field.value}
                onCheckedChange={field.onChange}
              />
            )}
          />
          <fieldset>
            <legend className="mb-2 text-sm font-medium">
              Popyt w miesiącach <span className="font-normal text-muted-foreground">(0-100, 100 = szczyt)</span>
            </legend>
            <div className="grid gap-x-6 gap-y-3 sm:grid-cols-2">
              {MONTHS.map((month, index) => (
                <div key={month} className="grid grid-cols-2 gap-2">
                  <TextField
                    label={month}
                    inputMode="numeric"
                    error={errors.months?.[index]?.demand?.message}
                    {...register(`months.${index}.demand`, {
                      validate: (value) => isWhole(value, 0, 100) || 'Od 0 do 100',
                    })}
                  />
                  <Controller
                    control={control}
                    name={`months.${index}.origin`}
                    render={({ field }) => (
                      <SelectField
                        label="Pochodzenie"
                        options={ORIGIN_OPTIONS}
                        value={field.value}
                        onChange={field.onChange}
                      />
                    )}
                  />
                </div>
              ))}
            </div>
          </fieldset>
          <TextareaField label="Uwagi" rows={2} maxLength={300} error={errors.note?.message} {...register('note')} />
          <FormActions>
            <Button
              type="button"
              variant="ghost"
              size="lg"
              loading={remove.isPending}
              onClick={onDelete}
              className="text-destructive hover:text-destructive sm:mr-auto"
            >
              <Trash2Icon />
              Usuń rodzaj
            </Button>
            <Button type="button" variant="outline" size="lg" onClick={onClose}>
              Anuluj
            </Button>
            <Button type="submit" size="lg" loading={save.isPending}>
              Zapisz
            </Button>
          </FormActions>
        </Form>
        <section className="border-t pt-4">
          <h3 className="mb-1 text-sm font-medium">Artykuły tego rodzaju ({kind.articles.length})</h3>
          <ArticleNames storeId={storeId} names={kind.articles} kinds={kinds} kindId={kind.id} canEdit />
        </section>
      </DialogContent>
    </Dialog>
  )
}

/** Nazwy artykułów z przenoszeniem do innego rodzaju; {@code kindId} null = lista pominiętych. */
export function ArticleNames({
  storeId,
  names,
  kinds,
  kindId,
  canEdit,
}: {
  storeId: string
  names: ProduceArticleName[]
  kinds: ProduceKind[]
  kindId: string | null
  canEdit: boolean
}) {
  const move = useMoveProduceName(storeId)
  const [moving, setMoving] = useState<string | null>(null)
  const onError = (error: unknown) => toast.error(errorText(error, 'Nie udało się przenieść artykułu'))
  const options = [
    ...(kindId ? [{ value: NOT_PRODUCE, label: 'To nie warzywo ani owoc' }] : []),
    ...kinds.filter((kind) => kind.id !== kindId).map((kind) => ({ value: kind.id, label: kind.name })),
  ]

  const onMove = (name: ProduceArticleName, target: string) => {
    if (!target) return
    move.mutate(
      { nameKey: name.nameKey, kindId: target === NOT_PRODUCE ? null : target },
      {
        onSuccess: () => {
          setMoving(null)
          toast.success(`Przeniesiono: ${name.name}`)
        },
        onError,
      },
    )
  }

  if (names.length === 0) return <p className="text-sm text-muted-foreground">Żaden sklep nie ma takiego artykułu.</p>
  return (
    <ul className="divide-y text-sm">
      {names.map((name) => (
        <li key={name.nameKey} className="flex flex-wrap items-center justify-between gap-x-4 gap-y-2 py-1.5">
          <span className="min-w-0 break-words">{name.name}</span>
          {canEdit &&
            (moving === name.nameKey ? (
              <div className="flex w-full items-center gap-2 sm:w-auto">
                <SearchableSelectField
                  label="Przenieś do"
                  options={options}
                  value=""
                  onChange={(target) => onMove(name, target)}
                  className="min-w-0 flex-1 sm:w-64"
                />
                <Button variant="ghost" size="sm" onClick={() => setMoving(null)}>
                  Anuluj
                </Button>
              </div>
            ) : (
              <Button variant="ghost" size="sm" onClick={() => setMoving(name.nameKey)}>
                Przenieś
              </Button>
            ))}
        </li>
      ))}
    </ul>
  )
}
