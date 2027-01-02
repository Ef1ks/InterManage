import { useState } from 'react'
import { toast } from 'sonner'

import { Form, FormActions, SegmentedField } from '@/components/form'
import { Button } from '@/components/ui/button'
import { Card } from '@/components/ui/card'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { type Access, accessOptions } from '@/features/store-roles/access'
import { type PendingModules, usePendingModules, useReviewModule } from '@/features/store-roles/pending-modules'
import { ApiError } from '@/lib/api'
import type { PermissionCategoryInfo, PermissionLevel } from '@/lib/types'

const errorText = (error: unknown) => (error instanceof ApiError ? error.message : 'Spróbuj jeszcze raz.')

const stores = new Intl.PluralRules('pl-PL')
const storeCount = (count: number) =>
  `${count} ${stores.select(count) === 'one' ? 'sklep' : stores.select(count) === 'few' ? 'sklepy' : 'sklepów'}`

/** Ustawienia, tylko właściciel: nowy moduł widzi na razie on i Aderon, dopóki nie zdecyduje, kto jeszcze. */
export function PendingModulesNotice() {
  const { data } = usePendingModules()
  const [editing, setEditing] = useState<PermissionCategoryInfo | null>(null)
  const review = useReviewModule()
  if (!data || data.pending.length === 0) return null

  const onlyAderon = (module: PermissionCategoryInfo) =>
    review.mutate(
      { module: module.code, levels: {} },
      {
        onSuccess: () =>
          toast.success(`${module.label}: tylko Aderon`, {
            description: 'Innym rangom dasz dostęp w Hierarchii sklepu.',
          }),
        onError: (error) => toast.error('Nie zapisano decyzji', { description: errorText(error) }),
      },
    )

  return (
    <section aria-labelledby="pending-modules-heading" className="mb-8">
      <Card className="gap-0 border-amber-400 bg-amber-100 py-0 text-amber-950 dark:border-amber-700 dark:bg-amber-950/60 dark:text-amber-100">
        <div className="px-4 pt-4 pb-3">
          <h2 id="pending-modules-heading" className="font-semibold">
            {data.pending.length === 1 ? 'Moduł czeka na uprawnienia' : 'Moduły czekają na uprawnienia'}
          </h2>
          <p className="text-sm">Na razie dostęp masz tylko Ty i Aderon. Decyzja obowiązuje we wszystkich sklepach.</p>
        </div>
        <ul className="divide-y divide-amber-400/60 border-t border-amber-400/60 dark:divide-amber-700/60 dark:border-amber-700/60">
          {data.pending.map((module) => (
            <li key={module.code} className="flex flex-wrap items-center justify-between gap-3 px-4 py-3">
              <div className="min-w-48 flex-1">
                <div className="font-medium">{module.label}</div>
                <div className="text-sm">{module.description}</div>
              </div>
              <div className="flex flex-wrap gap-2">
                <Button onClick={() => setEditing(module)}>Ustaw uprawnienia</Button>
                <Button
                  variant="outline"
                  loading={review.isPending && review.variables.module === module.code}
                  onClick={() => onlyAderon(module)}
                >
                  Tylko Aderon
                </Button>
              </div>
            </li>
          ))}
        </ul>
      </Card>
      <Dialog open={editing !== null} onOpenChange={(open) => !open && setEditing(null)}>
        <DialogContent className="gap-5 p-6 sm:max-w-xl">
          {editing && (
            <ReviewForm key={editing.code} module={editing} ranks={data.ranks} onDone={() => setEditing(null)} />
          )}
        </DialogContent>
      </Dialog>
    </section>
  )
}

function ReviewForm({
  module,
  ranks,
  onDone,
}: {
  module: PermissionCategoryInfo
  ranks: PendingModules['ranks']
  onDone: () => void
}) {
  const review = useReviewModule()
  const [access, setAccess] = useState<Record<string, Access>>({})
  const levels = Object.fromEntries(
    Object.entries(access).filter((entry): entry is [string, PermissionLevel] => entry[1] !== 'NONE'),
  )
  const empty = Object.keys(levels).length === 0

  return (
    <Form
      error={review.isError ? errorText(review.error) : null}
      onSubmit={(event) => {
        event.preventDefault()
        review.mutate(
          { module: module.code, levels },
          {
            onSuccess: () => {
              toast.success(`Ustawiono uprawnienia: ${module.label}`)
              onDone()
            },
          },
        )
      }}
    >
      <DialogHeader>
        <DialogTitle className="text-lg">{module.label}</DialogTitle>
        <DialogDescription>
          Wybierz rangi, które dostaną ten moduł we wszystkich sklepach. Pojedynczy sklep zmienisz potem w jego
          Hierarchii.
        </DialogDescription>
      </DialogHeader>
      <ul className="divide-y rounded-xl border">
        {ranks.map((rank) => (
          <li key={rank.key} className="flex flex-wrap items-center justify-between gap-x-3 gap-y-2 px-3 py-2.5">
            <div className="min-w-0">
              <div className="text-sm font-medium">{rank.name}</div>
              <div className="text-xs text-muted-foreground tabular-nums">{storeCount(rank.storeCount)}</div>
            </div>
            <SegmentedField
              label={`Dostęp: ${rank.name}`}
              options={accessOptions(module.manageable)}
              value={access[rank.key] ?? 'NONE'}
              onChange={(next) => setAccess((current) => ({ ...current, [rank.key]: next }))}
            />
          </li>
        ))}
      </ul>
      <FormActions>
        <Button type="button" variant="outline" size="lg" onClick={onDone}>
          Anuluj
        </Button>
        <Button type="submit" size="lg" disabled={empty} loading={review.isPending}>
          Zapisz we wszystkich sklepach
        </Button>
      </FormActions>
    </Form>
  )
}
