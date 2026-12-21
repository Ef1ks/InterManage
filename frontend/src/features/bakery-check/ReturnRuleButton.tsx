import { useState } from 'react'
import { Undo2Icon } from 'lucide-react'
import { toast } from 'sonner'

import { SegmentedField } from '@/components/form'
import { LoadingPanel } from '@/components/LoadingPanel'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { useBakeryReturnRule, useSaveReturnRule } from '@/features/bakery-check/api'
import { DAYS, SETTLEMENTS } from '@/features/bakery-check/returns'
import { ApiError } from '@/lib/api'
import type { BakeryReturnRule, BakeryReturnSettlement } from '@/lib/types'

/** Przycisk z ustawieniem, jak dostawca rozlicza zwroty dopisane na WZ w każdym dniu tygodnia. */
export function ReturnRuleButton({
  storeId,
  supplierId,
  supplierName,
}: {
  storeId: string
  supplierId: string
  supplierName: string
}) {
  const [open, setOpen] = useState(false)
  return (
    <>
      <Button variant="outline" onClick={() => setOpen(true)}>
        <Undo2Icon />
        Rozliczanie zwrotów
      </Button>
      <Dialog open={open} onOpenChange={setOpen}>
        <DialogContent className="gap-4 p-6 sm:max-w-2xl">
          {open && (
            <RuleContent
              storeId={storeId}
              supplierId={supplierId}
              supplierName={supplierName}
              onDone={() => setOpen(false)}
            />
          )}
        </DialogContent>
      </Dialog>
    </>
  )
}

function RuleContent({
  storeId,
  supplierId,
  supplierName,
  onDone,
}: {
  storeId: string
  supplierId: string
  supplierName: string
  onDone: () => void
}) {
  const { data, isPending, isError } = useBakeryReturnRule(storeId, supplierId, true)
  return (
    <>
      <DialogHeader>
        <DialogTitle className="text-lg">Rozliczanie zwrotów: {supplierName}</DialogTitle>
        <DialogDescription>
          Jak dostawca rozlicza zwrot dopisany długopisem na WZ z danego dnia: osobną korektą, na fakturze z tym WZ
          (albo od razu na WZ) czy dopiero na następnej fakturze. Pojedynczy WZ zmienisz przy jego kafelku, np. w
          tygodniu ze świętem.
        </DialogDescription>
      </DialogHeader>
      {isPending ? (
        <LoadingPanel className="h-64 rounded-xl" />
      ) : isError ? (
        <p className="py-6 text-center text-sm text-destructive">Nie udało się wczytać ustawienia.</p>
      ) : (
        <RuleForm key={supplierId} storeId={storeId} supplierId={supplierId} initial={data} onDone={onDone} />
      )}
    </>
  )
}

function RuleForm({
  storeId,
  supplierId,
  initial,
  onDone,
}: {
  storeId: string
  supplierId: string
  initial: BakeryReturnRule
  onDone: () => void
}) {
  const [days, setDays] = useState(initial.days)
  const save = useSaveReturnRule(storeId, supplierId)

  const setDay = (index: number, value: BakeryReturnSettlement) =>
    setDays((current) => current.map((day, i) => (i === index ? value : day)))

  const submit = () =>
    save.mutate(
      { days },
      {
        onSuccess: () => {
          toast.success('Zapisano rozliczanie zwrotów')
          onDone()
        },
        onError: (failure) =>
          toast.error(failure instanceof ApiError ? failure.message : 'Nie udało się zapisać ustawienia'),
      },
    )

  return (
    <>
      <ul className="divide-y rounded-xl border">
        {DAYS.map((label, index) => (
          <li key={label} className="flex flex-wrap items-center justify-between gap-x-4 gap-y-1 px-4 py-2">
            <span className="text-sm font-medium first-letter:uppercase">{label}</span>
            <SegmentedField
              label={`Zwrot z WZ z dnia: ${label}`}
              options={SETTLEMENTS}
              value={days[index]}
              onChange={(value) => setDay(index, value)}
            />
          </li>
        ))}
      </ul>

      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="flex flex-wrap items-center gap-2">
          <span className="text-sm text-muted-foreground">Wszystkie dni:</span>
          {SETTLEMENTS.map((option) => (
            <Button
              key={option.value}
              variant="outline"
              size="sm"
              onClick={() => setDays(days.map(() => option.value))}
            >
              {option.label}
            </Button>
          ))}
        </div>
        <Button onClick={submit} loading={save.isPending}>
          Zapisz
        </Button>
      </div>
    </>
  )
}
