import { useState } from 'react'
import { ArrowRightIcon, Link2Icon } from 'lucide-react'
import { toast } from 'sonner'

import { Button } from '@/components/ui/button'
import { Card } from '@/components/ui/card'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { useCan } from '@/features/auth/api'
import { useNipChangeActions, useNipChanges } from '@/features/suppliers/api'
import { formatLongDate } from '@/lib/dates'
import { ApiError } from '@/lib/api'
import type { SupplierNipLink, SupplierNipSide, SupplierNipSuggestion } from '@/lib/types'

const onError = (fallback: string) => (error: unknown) =>
  toast.error(error instanceof ApiError ? error.message : fallback)

/**
 * Propozycje zmiany NIP-u (po imporcie listy dostawców): podobna nazwa na dwóch kodach, stary kod nie dostarcza,
 * nowy dostarcza. „To ten sam dostawca” łączy NIP-y (plik obrotów z portalu liczy wtedy zakup nowego kodu w wierszu
 * starego NIP-u), „Różne firmy” chowa propozycję. Decyzje są wspólne dla sklepów firmy i da się je cofnąć.
 */
export function NipChangeSuggestions({ storeId }: { storeId: string }) {
  const canEdit = useCan('SUPPLIERS', 'EDIT')
  const { data } = useNipChanges(storeId)
  const { decide, undo, restore } = useNipChangeActions(storeId)
  const [showDecisions, setShowDecisions] = useState(false)
  if (!data || (data.suggestions.length === 0 && data.decisions.length === 0)) return null

  const pending = decide.isPending || undo.isPending || restore.isPending
  const undoDecision = (link: SupplierNipLink) =>
    undo.mutate(link.id, {
      onError: onError('Nie udało się cofnąć decyzji'),
      onSuccess: () =>
        toast.success('Cofnięto decyzję o NIP-ach', {
          action: {
            label: 'Przywróć',
            onClick: () => restore.mutate(link.id, { onError: onError('Nie udało się przywrócić decyzji') }),
          },
        }),
    })
  const choose = (suggestion: SupplierNipSuggestion, sameSupplier: boolean) =>
    decide.mutate(
      { oldNip: suggestion.oldSupplier.nip, newNip: suggestion.newSupplier.nip, sameSupplier },
      {
        onError: onError('Nie udało się zapisać decyzji'),
        onSuccess: (changes) => {
          const created = changes.decisions.find(
            (link) => link.oldNip === suggestion.oldSupplier.nip && link.newNip === suggestion.newSupplier.nip,
          )
          toast.success(
            sameSupplier ? `Połączono NIP-y: ${suggestion.newSupplier.name}` : 'Oznaczono jako różne firmy',
            {
              action: created && { label: 'Cofnij', onClick: () => undoDecision(created) },
            },
          )
        },
      },
    )

  const linked = data.decisions.filter((link) => link.sameSupplier).length
  return (
    <>
      {data.suggestions.length > 0 && (
        <Card className="mb-4 gap-0 py-0">
          <div className="border-b px-4 py-3">
            <h2 className="font-medium">Możliwa zmiana NIP-u ({data.suggestions.length})</h2>
            <p className="text-sm text-muted-foreground">
              Podobna nazwa na dwóch kodach z różnymi NIP-ami: stary kod przestał dostarczać, nowy dostarcza. Połączone
              NIP-y liczą się razem w pliku obrotów z portalu.
            </p>
          </div>
          <ul className="divide-y">
            {data.suggestions.map((suggestion) => (
              <li
                key={`${suggestion.oldSupplier.nip}-${suggestion.newSupplier.nip}`}
                className="flex flex-col gap-3 px-4 py-3 lg:flex-row lg:items-center"
              >
                <div className="grid flex-1 items-center gap-2 sm:grid-cols-[1fr_auto_1fr]">
                  <Side
                    label="Stary"
                    side={suggestion.oldSupplier}
                    date={`ostatnia dostawa ${formatLongDate(suggestion.oldSupplier.lastDelivery)}`}
                  />
                  <ArrowRightIcon aria-hidden className="hidden size-4 text-muted-foreground sm:block" />
                  <Side
                    label="Nowy"
                    side={suggestion.newSupplier}
                    date={`dostawy od ${formatLongDate(suggestion.newSupplier.firstDelivery)}`}
                  />
                </div>
                {canEdit && (
                  <div className="flex shrink-0 gap-2">
                    <Button size="sm" disabled={pending} onClick={() => choose(suggestion, true)}>
                      To ten sam dostawca
                    </Button>
                    <Button size="sm" variant="outline" disabled={pending} onClick={() => choose(suggestion, false)}>
                      Różne firmy
                    </Button>
                  </div>
                )}
              </li>
            ))}
          </ul>
        </Card>
      )}
      {data.decisions.length > 0 && (
        <div className="mb-3 -mt-1">
          <Button variant="link" size="sm" className="h-auto px-0" onClick={() => setShowDecisions(true)}>
            <Link2Icon />
            {linked > 0 ? `Połączone NIP-y (${linked})` : 'Decyzje o NIP-ach'}
          </Button>
        </div>
      )}

      <Dialog open={showDecisions} onOpenChange={setShowDecisions}>
        <DialogContent className="gap-4 p-6 sm:max-w-2xl">
          <DialogHeader>
            <DialogTitle>Decyzje o NIP-ach dostawców</DialogTitle>
            <DialogDescription>
              Wspólne dla sklepów firmy. Cofnięcie przywraca propozycję, a połączenie przestaje działać w pliku obrotów.
            </DialogDescription>
          </DialogHeader>
          <ul className="divide-y rounded-lg border">
            {data.decisions.map((link) => (
              <li key={link.id} className="flex items-center gap-3 px-3 py-2.5">
                <div className="min-w-0 flex-1 text-sm">
                  <div className="font-medium">{link.sameSupplier ? 'Ten sam dostawca' : 'Różne firmy'}</div>
                  <div className="text-muted-foreground tabular-nums">
                    {link.oldName ?? 'Spoza listy sklepu'} (NIP {link.oldNip}) → {link.newName ?? 'Spoza listy sklepu'}{' '}
                    (NIP {link.newNip})
                  </div>
                  <div className="text-xs text-faint-foreground">
                    {[link.createdBy, formatLongDate(link.createdAt.slice(0, 10))].filter(Boolean).join(' · ')}
                  </div>
                </div>
                {canEdit && (
                  <Button size="sm" variant="outline" disabled={pending} onClick={() => undoDecision(link)}>
                    Cofnij
                  </Button>
                )}
              </li>
            ))}
          </ul>
        </DialogContent>
      </Dialog>
    </>
  )
}

function Side({ label, side, date }: { label: string; side: SupplierNipSide; date: string }) {
  return (
    <div className="min-w-0">
      <div className="text-xs text-muted-foreground">{label}</div>
      <div className="truncate font-medium" title={side.name}>
        {side.name}
      </div>
      <div className="text-xs text-muted-foreground tabular-nums">
        kod {side.code} · NIP {side.nip} · {date}
      </div>
    </div>
  )
}
