import { useState } from 'react'
import { useMutation, useQuery } from '@tanstack/react-query'
import { InfoIcon, TriangleAlertIcon } from 'lucide-react'
import { useForm, useWatch } from 'react-hook-form'
import { toast } from 'sonner'

import { Form, FormActions, FormNote, TextField } from '@/components/form'
import { LoadingPanel } from '@/components/LoadingPanel'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { parseNumber } from '@/features/data-entry/grid-values'
import { formatPercent, formatPrice } from '@/features/documents/format'
import { ArticleStatsButton } from '@/features/sales/ArticleStatsButton'
import { ApiError, api } from '@/lib/api'
import { applyServerErrors } from '@/lib/form-errors'
import { marginOf } from '@/lib/margin'

import type { ProductCodeLink } from './code-links'

/** Dane do założenia artykułu, którego karty w Mercalys nie było (`GET …/product-code-links/{id}/article`). */
type ArticleDraft = {
  itm8: string
  ean: string
  name: string
  brand: string | null
  vatPercent: number | null
  lastPurchasePrice: number | null
  lastSalePrice: number | null
  /** Dostawca pliku CADBEZP; puste, gdy sklep nie ma go na liście dostawców. */
  supplierCode: string | null
  supplierName: string | null
  siblings: { itm8: string; name: string; purchasePrice: number | null; salePrice: number | null }[]
}

type Values = { purchasePrice: string; salePrice: string }

const FIELDS = ['purchasePrice', 'salePrice'] as const

const inputNumber = (value: number | null) => (value === null ? '' : String(value).replace('.', ','))
const positive = (text: string) => {
  const value = parseNumber(text)
  return value != null && value > 0 ? value : null
}

/**
 * Karta artykułu w Mercalys była pusta: pracownik podaje ceny, a serwer zakłada artykuł plikiem CADBEZP na dostawcę
 * 539. Po wczytaniu pliku komputer sklepu sam dopina kod jeszcze raz.
 */
export function CodeLinkArticleDialog({
  storeId,
  link,
  open,
  onOpenChange,
}: {
  storeId: string
  link: ProductCodeLink
  open: boolean
  onOpenChange: (open: boolean) => void
}) {
  const draft = useQuery({
    queryKey: ['stores', storeId, 'product-code-links', link.id, 'article'],
    queryFn: () => api<ArticleDraft>(`/stores/${storeId}/product-code-links/${link.id}/article`),
    enabled: open,
  })

  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent className="sm:max-w-2xl">
        <DialogHeader>
          <DialogTitle>Załóż artykuł w Mercalys</DialogTitle>
          <DialogDescription>
            Karta tego artykułu w Mercalys jest pusta. Podaj ceny, a komputer sklepu założy artykuł i od razu dopnie kod{' '}
            {link.ean}.
          </DialogDescription>
        </DialogHeader>
        {draft.isError ? (
          <div className="flex flex-col items-center gap-3 py-8 text-center">
            <p className="max-w-md">
              {draft.error instanceof ApiError ? draft.error.message : 'Nie udało się wczytać danych artykułu.'}
            </p>
            <Button variant="outline" onClick={() => draft.refetch()}>
              Spróbuj ponownie
            </Button>
          </div>
        ) : draft.data ? (
          <ArticleForm storeId={storeId} link={link} draft={draft.data} onClose={() => onOpenChange(false)} />
        ) : (
          <LoadingPanel className="h-96 rounded-xl" />
        )}
      </DialogContent>
    </Dialog>
  )
}

function ArticleForm({
  storeId,
  link,
  draft,
  onClose,
}: {
  storeId: string
  link: ProductCodeLink
  draft: ArticleDraft
  onClose: () => void
}) {
  const [formError, setFormError] = useState<string | null>(null)
  const { register, control, handleSubmit, setValue, setError, formState } = useForm<Values>({
    defaultValues: { purchasePrice: '', salePrice: '' },
  })
  const { errors } = formState
  const values = useWatch({ control })
  const create = useMutation({
    mutationFn: (body: { purchasePrice: number; salePrice: number }) =>
      api<ProductCodeLink>(`/stores/${storeId}/product-code-links/${link.id}/article`, { method: 'POST', json: body }),
  })

  const purchase = positive(values.purchasePrice ?? '')
  const sale = positive(values.salePrice ?? '')
  const margin = purchase && sale && draft.vatPercent ? marginOf(sale, draft.vatPercent, purchase) : null
  const fill = (purchasePrice: number | null, salePrice: number | null) => {
    const options = { shouldDirty: true, shouldValidate: true }
    if (purchasePrice !== null) setValue('purchasePrice', inputNumber(purchasePrice), options)
    if (salePrice !== null) setValue('salePrice', inputNumber(salePrice), options)
  }
  const number = (message: string) => (text: string) => positive(text) !== null || message

  const submit = handleSubmit(async (form) => {
    setFormError(null)
    try {
      await create.mutateAsync({ purchasePrice: positive(form.purchasePrice)!, salePrice: positive(form.salePrice)! })
      toast.success('Artykuł w trakcie zakładania', {
        description: `${draft.name}: po wczytaniu komputer sklepu dopnie kod ${link.ean}`,
      })
      onClose()
    } catch (error) {
      setFormError(applyServerErrors(error, setError, FIELDS))
    }
  })

  return (
    <Form onSubmit={submit} error={formError}>
      <div className="rounded-xl border bg-background p-4 dark:bg-input/20">
        <p className="flex items-center gap-1 font-medium">
          <span className="min-w-0 break-words">
            {draft.name}
            {draft.brand && <> - {draft.brand}</>}
          </span>
          <ArticleStatsButton article={draft} />
        </p>
        <p className="mt-0.5 flex flex-wrap gap-x-3 text-sm text-muted-foreground tabular-nums">
          <span>EAN {draft.ean}</span>
          <span>ITM8 {draft.itm8}</span>
          {draft.vatPercent !== null && <span>VAT {draft.vatPercent}%</span>}
        </p>
        {(draft.lastPurchasePrice !== null || draft.lastSalePrice !== null) && (
          <p className="mt-2 flex flex-wrap items-center gap-x-3 gap-y-1 text-sm">
            <span className="text-muted-foreground">Ostatnio w kartotece:</span>
            <span className="tabular-nums">zakup {formatPrice(draft.lastPurchasePrice)} zł</span>
            <span className="tabular-nums">sprzedaż {formatPrice(draft.lastSalePrice)} zł</span>
            <Button
              type="button"
              variant="outline"
              size="sm"
              onClick={() => fill(draft.lastPurchasePrice, draft.lastSalePrice)}
            >
              Wstaw
            </Button>
          </p>
        )}
      </div>

      {draft.supplierCode ? (
        <FormNote icon={<InfoIcon aria-hidden />}>
          Artykuł trafi na dostawcę {draft.supplierCode} ({draft.supplierName}). Mercalys założy go jako nieaktywny.
        </FormNote>
      ) : (
        <FormNote icon={<TriangleAlertIcon aria-hidden />}>
          Na liście dostawców sklepu nie ma dostawcy 538, więc pliku nie da się przygotować. Wgraj listę dostawców.
        </FormNote>
      )}

      <div className="grid gap-4 sm:grid-cols-2">
        <TextField
          label="Cena zakupu netto"
          inputMode="decimal"
          hint="Za sztukę"
          error={errors.purchasePrice?.message}
          {...register('purchasePrice', { validate: number('Podaj cenę zakupu netto') })}
        />
        <TextField
          label="Cena sprzedaży"
          inputMode="decimal"
          hint={margin === null ? 'Brutto' : `Marża ${formatPercent(margin)}`}
          error={errors.salePrice?.message}
          {...register('salePrice', { validate: number('Podaj cenę sprzedaży') })}
        />
      </div>

      {draft.siblings.length > 0 && (
        <section aria-label="Inne artykuły tej marki">
          <h3 className="mb-1.5 text-sm font-medium">Inne artykuły marki {draft.brand}</h3>
          <ul className="divide-y rounded-xl border">
            {draft.siblings.map((sibling) => (
              <li key={sibling.itm8} className="flex flex-wrap items-center gap-x-4 gap-y-1 px-3 py-2 text-sm">
                <span className="flex min-w-0 flex-1 basis-48 items-center gap-1">
                  <span className="min-w-0 break-words">{sibling.name}</span>
                  <ArticleStatsButton article={sibling} />
                </span>
                <span className="text-muted-foreground tabular-nums">
                  zakup <span className="text-foreground">{formatPrice(sibling.purchasePrice)} zł</span>
                </span>
                <span className="text-muted-foreground tabular-nums">
                  sprzedaż <span className="text-foreground">{formatPrice(sibling.salePrice)} zł</span>
                </span>
                <Button
                  type="button"
                  variant="ghost"
                  size="sm"
                  onClick={() => fill(sibling.purchasePrice, sibling.salePrice)}
                >
                  Wstaw ceny
                </Button>
              </li>
            ))}
          </ul>
        </section>
      )}

      <FormActions>
        <Button type="button" variant="outline" size="xl" onClick={onClose}>
          Anuluj
        </Button>
        <Button type="submit" size="xl" loading={create.isPending} disabled={!draft.supplierCode}>
          Załóż artykuł
        </Button>
      </FormActions>
    </Form>
  )
}
