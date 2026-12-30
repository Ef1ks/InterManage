import { useState } from 'react'
import { LinkIcon } from 'lucide-react'

import { Form, FormActions } from '@/components/form'
import { LoadingPanel } from '@/components/LoadingPanel'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { RadioGroup, RadioGroupItem } from '@/components/ui/radio-group'
import { positions } from '@/features/assistant/transfer-notes'
import { useCan } from '@/features/auth/api'
import { formatDocumentDate } from '@/features/documents/format'
import { ApiError } from '@/lib/api'
import { cn } from '@/lib/utils'

import { awaitsReceipt, type TransferMovement, type TransferPair, usePairActions, useTransferPairs } from './api'

type Props = {
  storeId: string
  movement: TransferMovement
  onClose: () => void
  /** Połączona MM ma inny adres niż samo przyjęcie. */
  onLinked?: (movement: TransferMovement) => void
}

const pairKey = (pair: TransferPair) => pair.noteId ?? pair.documentId ?? pair.receiptId

/** „To ta MM”: wydanie do przyjęcia, które go nie ma. Do Mercalys nic nie wchodzi. */
export function PairDialog({ open, onClose, ...props }: Props & { open: boolean }) {
  return (
    <Dialog open={open} onOpenChange={(next) => !next && onClose()}>
      <DialogContent className="flex max-h-[85dvh] flex-col gap-5 p-6 sm:max-w-lg">
        {open && <PairForm onClose={onClose} {...props} />}
      </DialogContent>
    </Dialog>
  )
}

function PairForm({ storeId, movement, onClose, onLinked }: Props) {
  const pairs = useTransferPairs(storeId, movement)
  const { link } = usePairActions(storeId)
  const [picked, setPicked] = useState<string | null>(null)
  const [error, setError] = useState<string>()
  const issuer = movement.fromStoreId === storeId
  const found = pairs.data ?? []
  const same = found.filter((pair) => pair.same)
  const value = picked ?? (same.length === 1 ? pairKey(same[0]) : null)

  const header = (
    <DialogHeader>
      <DialogTitle className="text-lg">Która MM to wydanie tego towaru?</DialogTitle>
      <DialogDescription>
        {movement.toStore} przyjął {movement.number}. Połączenie niczego nie wprowadza do Mercalys, a różnice w
        ilościach poprawia sklep, który wydał towar.
      </DialogDescription>
    </DialogHeader>
  )
  if (pairs.isPending) {
    return (
      <>
        {header}
        <LoadingPanel className="h-32 rounded-lg" />
      </>
    )
  }
  if (pairs.isError || found.length === 0) {
    return (
      <>
        {header}
        <p className="rounded-lg bg-muted px-4 py-3 text-sm">
          {pairs.isError
            ? 'Nie udało się wczytać MM. Zamknij okno i spróbuj jeszcze raz.'
            : issuer
              ? 'Nie ma wydania z tym towarem. Jeśli MM jest już w Mercalys, pojawi się tu po następnym raporcie. Jeśli jej nie było, kliknij „Utwórz MM”.'
              : `${movement.fromStore} nie ma jeszcze wydania z tym towarem. Poczekaj, aż je utworzy, albo skoryguj przyjęcie, jeśli towaru nie było.`}
        </p>
        <FormActions>
          <Button variant="outline" size="lg" onClick={onClose}>
            Zamknij
          </Button>
        </FormActions>
      </>
    )
  }
  return (
    <Form
      className="flex min-h-0 flex-col"
      onSubmit={(event) => {
        event.preventDefault()
        const pair = found.find((one) => pairKey(one) === value)
        if (!pair) {
          setError('Wybierz MM')
          return
        }
        link.mutate(pair, {
          onSuccess: (linked) => {
            onClose()
            onLinked?.(linked)
          },
          onError: (cause) => setError(cause instanceof ApiError ? cause.message : 'Nie udało się zapisać'),
        })
      }}
    >
      {header}
      <RadioGroup
        aria-label="Wydana MM"
        // Przewija się sama lista: tytuł i przyciski zostają na miejscu.
        className="min-h-20 overflow-y-auto overscroll-contain pr-1"
        value={value}
        onValueChange={(next) => {
          setPicked(next as string)
          setError(undefined)
        }}
      >
        {found.map((pair) => (
          <label
            key={pairKey(pair)}
            className="flex cursor-pointer items-start gap-3 rounded-lg border px-3 py-2.5 text-sm transition-colors hover:bg-muted has-data-checked:border-primary has-data-checked:bg-muted"
          >
            <RadioGroupItem value={pairKey(pair)} className="mt-0.5" />
            <span className="min-w-0 tabular-nums">
              <span className="block font-medium wrap-anywhere">{pair.number}</span>
              <span className="block text-muted-foreground">
                {formatDocumentDate(pair.date)} · {positions(pair.positions)}
              </span>
              <span className={cn('block', pair.same && 'font-medium text-emerald-800 dark:text-emerald-300')}>
                {pair.same
                  ? 'Zgadza się cały towar'
                  : `Wspólne artykuły: ${pair.common} z ${movement.lines.length} przyjętych`}
              </span>
            </span>
          </label>
        ))}
      </RadioGroup>
      {error && (
        <p role="alert" className="text-sm font-medium text-destructive">
          {error}
        </p>
      )}
      <FormActions>
        <Button type="button" variant="outline" size="lg" onClick={onClose}>
          Anuluj
        </Button>
        <Button type="submit" size="lg" loading={link.isPending}>
          To ta MM
        </Button>
      </FormActions>
    </Form>
  )
}

/** Na stronie wydanej MM: ten sam towar jest już przyjęty w Mercalys, więc nie ma czego liczyć. */
export function PairNotice({ storeId, movement }: { storeId: string; movement: TransferMovement }) {
  const canEdit = useCan('TRANSFERS', 'EDIT')
  const { data } = useTransferPairs(storeId, movement, awaitsReceipt(movement))
  const { link } = usePairActions(storeId)
  const found = awaitsReceipt(movement) ? (data?.filter((pair) => pair.same) ?? []) : []
  if (found.length === 0) return null
  return (
    <div className="grid gap-2 rounded-lg bg-amber-200 px-3 py-2 text-sm text-amber-950 dark:bg-amber-900/70 dark:text-amber-100">
      <p>
        <strong>Ta MM wygląda na już przyjętą.</strong> {movement.toStore} ma w Mercalys przyjęcie z tym samym towarem.
      </p>
      {found.map((pair) => (
        <div key={pair.receiptId} className="flex flex-wrap items-center gap-x-3 gap-y-1 tabular-nums">
          <span className="wrap-anywhere">
            {pair.number} · {formatDocumentDate(pair.date)}
          </span>
          {canEdit && (
            <Button variant="outline" loading={link.isPending} onClick={() => link.mutate(pair)}>
              <LinkIcon data-icon="inline-start" />
              To ta MM
            </Button>
          )}
        </div>
      ))}
      {link.isError && (
        <p role="alert" className="font-medium">
          {link.error instanceof ApiError ? link.error.message : 'Nie udało się zapisać'}
        </p>
      )}
    </div>
  )
}
