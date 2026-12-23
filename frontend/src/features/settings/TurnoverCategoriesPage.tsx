import { useRef, useState } from 'react'
import { Controller, useForm, useWatch } from 'react-hook-form'
import { FileUpIcon, ListChecksIcon, PencilIcon, PlusIcon, Trash2Icon } from 'lucide-react'
import { toast } from 'sonner'

import { Form, FormActions, FormNote, MultiComboboxField, TextField, type ComboboxOption } from '@/components/form'
import { LoadingPanel } from '@/components/LoadingPanel'
import { PageHeader } from '@/components/PageHeader'
import { Button } from '@/components/ui/button'
import { Card } from '@/components/ui/card'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import {
  useSalesNomenclatures,
  useTurnoverCategories,
  useTurnoverCategoryActions,
  useTurnoverRules,
  useTurnoverRuleSettingsActions,
} from '@/features/sales/api'
import { SupplierTaskListCard } from '@/features/settings/SupplierTaskListCard'
import { useCurrentStore } from '@/features/stores/current-store'
import { ApiError } from '@/lib/api'
import { applyServerErrors } from '@/lib/form-errors'
import type { TurnoverCategory, TurnoverRule } from '@/lib/types'
import { cn } from '@/lib/utils'

type FormValues = { name: string; nomenclatureCodes: string[] }

const LEVEL_LABEL = { REGION: 'rejon', FAMILY: 'rodzina', SUBFAMILY: 'podrodzina' } as const

const errorMessage = (error: unknown, fallback: string) => (error instanceof ApiError ? error.message : fallback)

/**
 * Kategorie pliku obrotów z dostawcami (wspólne dla całej aplikacji): kolumna szablonu z portalu po nazwie i kody
 * nomenklatury, z których bierzemy zakup netto. Najbardziej szczegółowy kod wygrywa, więc rodzina w innej kategorii
 * niż jej rejon jest w porządku.
 */
export function TurnoverCategoriesPage() {
  const store = useCurrentStore()
  const categories = useTurnoverCategories()
  const nomenclatures = useSalesNomenclatures(store?.id ?? '', Boolean(store))
  const { save, remove, restore, fromTemplate } = useTurnoverCategoryActions()
  const [editing, setEditing] = useState<TurnoverCategory | 'new' | null>(null)
  const fileInput = useRef<HTMLInputElement>(null)
  const rules = useTurnoverRules()
  const [showRules, setShowRules] = useState(false)

  const names = new Map((nomenclatures.data ?? []).map((option) => [option.code, option.name]))
  const options: ComboboxOption[] = (nomenclatures.data ?? []).map((option) => ({
    value: option.code,
    label: `${option.code} ${option.name}`,
    hint: LEVEL_LABEL[option.level],
  }))

  // Kod może być w kilku kategoriach (dostawca w dwóch kolumnach portalu); przy generowaniu pliku użytkownik wybiera,
  // do której kolumny trafi zakup.
  const otherCategories = (code: string, exceptId: string | null) =>
    (categories.data ?? [])
      .filter((category) => category.id !== exceptId && category.nomenclatureCodes.includes(code))
      .map((category) => category.name)

  const onError = (error: unknown) => toast.error(errorMessage(error, 'Nie udało się zapisać zmiany'))

  const removeCategory = (category: TurnoverCategory) =>
    remove.mutate(category.id, {
      onSuccess: () =>
        toast.success(`Usunięto kategorię „${category.name}”`, {
          action: { label: 'Przywróć', onClick: () => restore.mutate(category.id, { onError }) },
        }),
      onError,
    })

  const loadTemplate = (file: File | undefined) => {
    if (!file) return
    fromTemplate.mutate(file, {
      onSuccess: (added) =>
        toast.success(
          added.length === 0
            ? 'Wszystkie kolumny z pliku są już na liście'
            : `Dodano ${added.length} ${added.length === 1 ? 'kategorię' : added.length < 5 ? 'kategorie' : 'kategorii'} z pliku`,
        ),
      onError: (error) => toast.error(errorMessage(error, 'Nie udało się odczytać pliku')),
    })
  }

  return (
    <>
      <PageHeader
        title="Obroty z dostawcami"
        description="Kolumny pliku obrotów z portalu i nomenklatura, z której liczymy w nich zakup netto. Dotyczy wszystkich sklepów."
        actions={
          <>
            <input
              ref={fileInput}
              type="file"
              accept=".csv"
              className="sr-only"
              onChange={(event) => {
                loadTemplate(event.target.files?.[0])
                event.target.value = ''
              }}
            />
            <Button variant="outline" loading={fromTemplate.isPending} onClick={() => fileInput.current?.click()}>
              <FileUpIcon />
              Wczytaj kolumny z szablonu
            </Button>
            {(rules.data?.length ?? 0) > 0 && (
              <Button variant="outline" onClick={() => setShowRules(true)}>
                <ListChecksIcon />
                Zapamiętane odpowiedzi ({rules.data?.length})
              </Button>
            )}
            <Button onClick={() => setEditing('new')}>
              <PlusIcon />
              Dodaj kategorię
            </Button>
          </>
        }
      />

      <Card className="gap-3 p-4">
        <p className="max-w-3xl text-sm text-muted-foreground">
          Kolumna pliku należy do kategorii o tej samej nazwie (wielkość liter się nie liczy). Linia dokumentu trafia do
          kategorii z najdłuższym pasującym kodem: rejon 40 w jednej, a jego rodzina 4012 w drugiej. Ten sam kod może
          być w kilku kategoriach. Portal liczy jednak dostawcę w jego kolumnie, więc przy uzupełnianiu pliku pytamy o
          nomenklaturę spoza zwykłej kolumny dostawcy (np. garmaż dostawcy mięsa: Garmażerka albo nie liczyć), a
          odpowiedź zapamiętujemy. Kolumny bez nomenklatury i bez odpowiedzi zostają w pliku puste.
        </p>
        {categories.isError ? (
          <p className="text-sm text-destructive">Nie udało się wczytać kategorii.</p>
        ) : !categories.data ? (
          <LoadingPanel className="h-40 rounded-lg" />
        ) : categories.data.length === 0 ? (
          <p className="rounded-lg border border-dashed px-4 py-6 text-center text-sm text-muted-foreground">
            Nie ma jeszcze kategorii. Wczytaj kolumny z szablonu z portalu, a potem przypisz każdej nomenklaturę.
          </p>
        ) : (
          <ul className="divide-y rounded-lg border">
            {categories.data.map((category) => (
              <li key={category.id} className="flex flex-wrap items-center gap-x-3 gap-y-2 px-3 py-2.5">
                <div className="min-w-0 flex-1">
                  <p className="font-medium">{category.name}</p>
                  {category.nomenclatureCodes.length === 0 ? (
                    <p className="mt-1 text-xs text-amber-800 dark:text-amber-300">
                      Bez nomenklatury: kolumna zostanie pusta
                    </p>
                  ) : (
                    <ul className="mt-1 flex flex-wrap gap-1.5" aria-label="Nomenklatura">
                      {category.nomenclatureCodes.map((code) => {
                        const repeated = otherCategories(code, category.id)
                        return (
                          <li
                            key={code}
                            title={repeated.length > 0 ? `Ten kod jest też w: ${repeated.join(', ')}` : undefined}
                            className={cn(
                              'rounded-md px-2 py-0.5 text-xs tabular-nums',
                              repeated.length > 0
                                ? 'bg-amber-200 text-amber-950 dark:bg-amber-900/70 dark:text-amber-100'
                                : 'bg-muted text-muted-foreground',
                            )}
                          >
                            {code}
                            {names.get(code) && <span className="text-foreground"> {names.get(code)}</span>}
                            {repeated.length > 0 && <span> · powtarza się ({repeated.join(', ')})</span>}
                          </li>
                        )
                      })}
                    </ul>
                  )}
                </div>
                <div className="flex gap-1">
                  <Button
                    variant="ghost"
                    size="icon"
                    aria-label={`Zmień kategorię ${category.name}`}
                    onClick={() => setEditing(category)}
                  >
                    <PencilIcon />
                  </Button>
                  <Button
                    variant="ghost"
                    size="icon"
                    aria-label={`Usuń kategorię ${category.name}`}
                    disabled={remove.isPending}
                    onClick={() => removeCategory(category)}
                  >
                    <Trash2Icon />
                  </Button>
                </div>
              </li>
            ))}
          </ul>
        )}
      </Card>

      <SupplierTaskListCard names={names} />

      <TurnoverRulesDialog
        open={showRules}
        onOpenChange={setShowRules}
        rules={rules.data ?? []}
        categories={categories.data ?? []}
        names={names}
      />

      <Dialog open={editing !== null} onOpenChange={(open) => !open && setEditing(null)}>
        <DialogContent className="gap-5 p-6 sm:max-w-xl">
          {editing && (
            <CategoryForm
              category={editing === 'new' ? null : editing}
              options={options}
              loadingOptions={nomenclatures.isPending}
              otherCategories={(code) => otherCategories(code, editing === 'new' ? null : editing.id)}
              onSubmit={(values) => save.mutateAsync({ id: editing === 'new' ? undefined : editing.id, ...values })}
              onDone={(saved) => {
                setEditing(null)
                toast.success(editing === 'new' ? `Dodano kategorię „${saved.name}”` : 'Zapisano kategorię')
              }}
              onCancel={() => setEditing(null)}
            />
          )}
        </DialogContent>
      </Dialog>
    </>
  )
}

/**
 * Zapamiętane odpowiedzi pliku obrotów po dostawcach: nomenklatura → kolumna albo „nie liczyć”. Usunięcie (znacznik,
 * z „Przywróć”) sprawia, że przy następnym pliku program zapyta o tę nomenklaturę ponownie.
 */
function TurnoverRulesDialog({
  open,
  onOpenChange,
  rules,
  categories,
  names,
}: {
  open: boolean
  onOpenChange: (open: boolean) => void
  rules: TurnoverRule[]
  categories: TurnoverCategory[]
  names: Map<string, string>
}) {
  const { remove, restore } = useTurnoverRuleSettingsActions()
  const categoryName = new Map(categories.map((category) => [category.id, category.name]))
  const bySupplier = new Map<string, TurnoverRule[]>()
  for (const rule of rules) bySupplier.set(rule.nip, [...(bySupplier.get(rule.nip) ?? []), rule])
  const onError = (error: unknown) => toast.error(errorMessage(error, 'Nie udało się zapisać zmiany'))

  const removeRule = (rule: TurnoverRule) =>
    remove.mutate(rule.id, {
      onSuccess: () =>
        toast.success(`Usunięto odpowiedź: ${rule.supplierName}, ${rule.code || 'bez nomenklatury'}`, {
          action: { label: 'Przywróć', onClick: () => restore.mutate(rule.id, { onError }) },
        }),
      onError,
    })

  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent className="gap-4 p-6 sm:max-w-2xl">
        <DialogHeader>
          <DialogTitle>Zapamiętane odpowiedzi</DialogTitle>
          <DialogDescription>
            Gdzie liczymy zakup dostawcy w danej nomenklaturze. Dotyczy wszystkich sklepów. Po usunięciu odpowiedzi
            program zapyta o nią przy następnym pliku.
          </DialogDescription>
        </DialogHeader>
        <ul className="grid max-h-[60vh] gap-2 overflow-y-auto">
          {[...bySupplier.values()].map((items) => (
            <li key={items[0].nip} className="rounded-lg border">
              <p className="border-b px-3 py-2 text-sm">
                <span className="font-medium">{items[0].supplierName}</span>{' '}
                <span className="text-xs text-muted-foreground tabular-nums">NIP {items[0].nip}</span>
              </p>
              <ul className="divide-y">
                {items.map((rule) => (
                  <li key={rule.id} className="flex items-center gap-3 px-3 py-1.5 text-sm">
                    <span className="min-w-0 flex-1 truncate">
                      <span className="tabular-nums">{rule.code || '—'}</span>{' '}
                      <span className="text-muted-foreground">
                        {rule.code ? (names.get(rule.code) ?? '') : 'bez nomenklatury'}
                      </span>
                    </span>
                    <span className={cn('text-right', !rule.categoryId && 'text-muted-foreground')}>
                      {rule.categoryId ? (categoryName.get(rule.categoryId) ?? 'usunięta kolumna') : 'nie liczyć'}
                    </span>
                    <Button
                      variant="ghost"
                      size="icon-sm"
                      aria-label={`Usuń odpowiedź ${rule.supplierName}, ${rule.code || 'bez nomenklatury'}`}
                      disabled={remove.isPending}
                      onClick={() => removeRule(rule)}
                    >
                      <Trash2Icon />
                    </Button>
                  </li>
                ))}
              </ul>
            </li>
          ))}
        </ul>
      </DialogContent>
    </Dialog>
  )
}

function CategoryForm({
  category,
  options,
  loadingOptions,
  otherCategories,
  onSubmit,
  onDone,
  onCancel,
}: {
  category: TurnoverCategory | null
  options: ComboboxOption[]
  loadingOptions: boolean
  otherCategories: (code: string) => string[]
  onSubmit: (values: FormValues) => Promise<TurnoverCategory>
  onDone: (saved: TurnoverCategory) => void
  onCancel: () => void
}) {
  const [formError, setFormError] = useState<string | null>(null)
  const {
    register,
    control,
    handleSubmit,
    setError,
    formState: { errors, isSubmitting },
  } = useForm<FormValues>({
    defaultValues: { name: category?.name ?? '', nomenclatureCodes: category?.nomenclatureCodes ?? [] },
  })

  // Kod zapisany w kategorii, którego nie ma w nomenklaturze sklepu, zostaje do wyboru, żeby dało się go usunąć.
  const allOptions = [
    ...options,
    ...(category?.nomenclatureCodes ?? [])
      .filter((code) => !options.some((option) => option.value === code))
      .map((code) => ({ value: code, label: `${code} (spoza nomenklatury sklepu)` })),
  ]

  const chosen = useWatch({ control, name: 'nomenclatureCodes' })
  const repeated = chosen.map((code) => ({ code, in: otherCategories(code) })).filter((item) => item.in.length > 0)

  const submit = handleSubmit(async (values) => {
    setFormError(null)
    try {
      onDone(await onSubmit({ name: values.name.trim(), nomenclatureCodes: values.nomenclatureCodes }))
    } catch (error) {
      setFormError(applyServerErrors(error, setError, ['name', 'nomenclatureCodes']))
    }
  })

  return (
    <Form onSubmit={submit} error={formError}>
      <DialogHeader>
        <DialogTitle className="text-lg">{category ? 'Zmień kategorię' : 'Nowa kategoria'}</DialogTitle>
        <DialogDescription>
          Nazwa jak nagłówek kolumny w pliku z portalu i nomenklatura (rejony, rodziny, podrodziny), z której liczymy
          zakup.
        </DialogDescription>
      </DialogHeader>
      <TextField
        label="Nazwa kolumny w pliku"
        autoComplete="off"
        autoFocus={!category}
        error={errors.name?.message}
        {...register('name', {
          validate: (value) => value.trim() !== '' || 'Podaj nazwę kategorii',
          maxLength: { value: 200, message: 'Maksymalnie 200 znaków' },
        })}
      />
      <Controller
        control={control}
        name="nomenclatureCodes"
        render={({ field }) => (
          <MultiComboboxField
            label="Nomenklatura"
            options={allOptions}
            value={field.value}
            onChange={(value) => field.onChange([...value].sort())}
            placeholder={loadingOptions ? 'Wczytywanie nomenklatury…' : 'Szukaj: kod albo nazwa'}
            error={errors.nomenclatureCodes?.message}
          />
        )}
      />
      {repeated.length > 0 && (
        <FormNote>
          Powtarza się: {repeated.map((item) => `${item.code} (też w: ${item.in.join(', ')})`).join('; ')}. Przy
          uzupełnianiu pliku wybierzesz, do której kolumny wpisać zakup dostawcy.
        </FormNote>
      )}
      <FormActions>
        <Button type="button" variant="outline" size="lg" onClick={onCancel}>
          Anuluj
        </Button>
        <Button type="submit" size="lg" loading={isSubmitting}>
          Zapisz
        </Button>
      </FormActions>
    </Form>
  )
}
