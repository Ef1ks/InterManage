import { useState } from 'react'
import { InfoIcon, XIcon } from 'lucide-react'
import { Link } from 'react-router'
import { toast } from 'sonner'

import { FormActions, MultiComboboxField } from '@/components/form'
import { LoadingPanel } from '@/components/LoadingPanel'
import { Button } from '@/components/ui/button'
import { Card } from '@/components/ui/card'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { staffPaths } from '@/features/staff/api'
import { useTreeOffer } from '@/features/staff/tree-api'
import { useStorePartners } from '@/features/store-settings/api'
import { storeLabel } from '@/features/stores/current-store'
import { ApiError } from '@/lib/api'
import type { StaffTree, StaffTreeNode, StaffTreeOffer } from '@/lib/types'

const errorMessage = (error: unknown, fallback: string) => (error instanceof ApiError ? error.message : fallback)
const otherStore = (offer: StaffTreeOffer) => storeLabel({ number: offer.storeNumber, name: offer.storeName })

function positionsWord(count: number) {
  const tens = count % 100
  const ones = count % 10
  if (count === 1) return '1 stanowisko'
  return `${count} ${ones >= 2 && ones <= 4 && (tens < 12 || tens > 14) ? 'stanowiska' : 'stanowisk'}`
}

/** Schematy od sklepów zaprzyjaźnionych do przyjęcia (Kierownik i wyżej) i to, co po przyjęciu trzeba sprawdzić. */
export function IncomingSchemas({ storeId, data }: { storeId: string; data: StaffTree }) {
  const [lowered, setLowered] = useState<string[]>([])
  return (
    <>
      {data.incoming.map((offer) => (
        <IncomingSchema
          key={offer.id}
          storeId={storeId}
          offer={offer}
          canAccept={data.canAccept}
          onAccepted={setLowered}
        />
      ))}
      {lowered.length > 0 && (
        <Card className="flex-row items-start gap-3 bg-amber-200 px-5 py-4 text-amber-950 dark:bg-amber-900 dark:text-amber-50">
          <InfoIcon aria-hidden className="mt-0.5 size-5 shrink-0" />
          <p className="min-w-0 flex-1 text-sm text-pretty">
            Te stanowiska dostały najniższą rangę, bo rangi z tamtego sklepu tu nie ma albo nie możesz jej nadać:{' '}
            <span className="font-medium">{lowered.join(', ')}</span>. Sprawdź je w{' '}
            <Link to={staffPaths.structure} className="font-medium underline underline-offset-2">
              Działy i stanowiska
            </Link>
            .
          </p>
          <Button variant="ghost" size="icon" aria-label="Zamknij" onClick={() => setLowered([])}>
            <XIcon />
          </Button>
        </Card>
      )}
    </>
  )
}

function IncomingSchema({
  storeId,
  offer,
  canAccept,
  onAccepted,
}: {
  storeId: string
  offer: StaffTreeOffer
  canAccept: boolean
  onAccepted: (lowered: string[]) => void
}) {
  const change = useTreeOffer(storeId)
  const from = otherStore(offer)

  const undo = () =>
    change.mutateAsync({ type: 'undo', offerId: offer.id }).then(
      () => {
        onAccepted([])
        toast.success('Wrócił poprzedni układ')
      },
      (error: unknown) => toast.error(errorMessage(error, 'Nie udało się cofnąć')),
    )
  // Obietnica zamiast onSuccess: karta znika razem ze schematem, a wtedy wywołania komponentu już nie ma.
  const accept = () =>
    change.mutateAsync({ type: 'accept', offerId: offer.id }).then(
      (tree) => {
        onAccepted(tree.loweredPositions)
        toast.success(`Przyjęto schemat sklepu ${from}`, {
          duration: 15_000,
          action: { label: 'Cofnij', onClick: () => void undo() },
        })
      },
      (error: unknown) => toast.error(errorMessage(error, 'Nie udało się przyjąć schematu')),
    )
  const reject = () =>
    change
      .mutateAsync({ type: 'reject', offerId: offer.id })
      .catch((error: unknown) => toast.error(errorMessage(error, 'Nie udało się odrzucić schematu')))

  return (
    <Card className="gap-3 border-sky-300 bg-sky-200 px-5 py-4 text-sky-950 dark:border-sky-700 dark:bg-sky-950 dark:text-sky-50">
      <div>
        <p className="font-medium">Sklep {from} przesłał schemat zespołu</p>
        <p className="mt-1 max-w-prose text-sm text-pretty">
          {offer.departments.join(', ')} · {positionsWord(offer.positions)}. Działy i stanowiska o tych samych nazwach
          się połączą, brakujące zostaną dodane, a Twoje pozostałe zostaną. Liderzy i osoby się nie zmienią.
        </p>
      </div>
      {canAccept ? (
        <div className="flex flex-wrap gap-2">
          <Button size="lg" onClick={() => void accept()} loading={change.isPending}>
            Przyjmij schemat
          </Button>
          <Button size="lg" variant="outline" onClick={() => void reject()} disabled={change.isPending}>
            Odrzuć
          </Button>
        </div>
      ) : (
        <p className="text-sm">Przyjmuje go Kierownik albo ktoś wyżej.</p>
      )}
    </Card>
  )
}

export function OutgoingSchemas({
  storeId,
  offers,
  canCancel,
}: {
  storeId: string
  offers: StaffTreeOffer[]
  canCancel: boolean
}) {
  const change = useTreeOffer(storeId)
  if (offers.length === 0) return null
  return (
    <section aria-labelledby="sent-schemas" className="mt-4 grid gap-3">
      <h2 id="sent-schemas" className="text-lg font-semibold tracking-tight">
        Przesłane schematy, czekają na przyjęcie
      </h2>
      <Card className="gap-0 py-0">
        <ul className="divide-y">
          {offers.map((offer) => (
            <li key={offer.id} className="flex flex-wrap items-center justify-between gap-3 px-4 py-3">
              <div className="min-w-0">
                <p className="font-medium">{otherStore(offer)}</p>
                <p className="text-sm text-muted-foreground">
                  {offer.departments.join(', ')} · {positionsWord(offer.positions)}
                </p>
              </div>
              {canCancel && (
                <Button
                  variant="outline"
                  disabled={change.isPending}
                  onClick={() =>
                    change.mutate(
                      { type: 'cancel', offerId: offer.id },
                      { onError: (error) => toast.error(errorMessage(error, 'Nie udało się wycofać')) },
                    )
                  }
                >
                  Wycofaj
                </Button>
              )}
            </li>
          ))}
        </ul>
      </Card>
    </section>
  )
}

/** Wysłanie całego drzewa albo jednej gałęzi sklepom zaprzyjaźnionym: same działy, stanowiska i układ. */
export function SendSchemaDialog({
  storeId,
  nodes,
  departmentId,
  open,
  onClose,
}: {
  storeId: string
  nodes: StaffTreeNode[]
  /** Pusty = całe drzewo. */
  departmentId: string | null
  open: boolean
  onClose: () => void
}) {
  const partners = useStorePartners(storeId, open)
  const change = useTreeOffer(storeId)
  const [chosen, setChosen] = useState<string[]>([])
  const stores = (partners.data?.partners ?? []).filter((partner) => partner.acceptedAt).map(({ store }) => store)
  const department = nodes.find((node) => node.id === departmentId)

  const close = () => {
    setChosen([])
    onClose()
  }
  const send = () =>
    change.mutate(
      { type: 'offer', storeIds: chosen, departmentId },
      {
        onSuccess: () => {
          toast.success('Przesłano schemat', { description: 'Zmieni się dopiero po przyjęciu w tamtym sklepie.' })
          close()
        },
        onError: (error) => toast.error(errorMessage(error, 'Nie udało się przesłać schematu')),
      },
    )

  return (
    <Dialog open={open} onOpenChange={(next) => !next && close()}>
      <DialogContent className="gap-5 p-6 sm:max-w-md">
        <DialogHeader>
          <DialogTitle className="text-lg">
            {department ? `Prześlij gałąź: ${department.name}` : 'Prześlij schemat zespołu'}
          </DialogTitle>
          <DialogDescription>
            {department ? 'Ten dział z tym, co jest pod nim' : 'Wszystkie działy i stanowiska'}, w tym samym układzie.
            Bez osób, liderów i telefonów. U nich zmieni się dopiero po przyjęciu.
          </DialogDescription>
        </DialogHeader>
        {partners.isPending ? (
          <LoadingPanel className="h-14 rounded-lg" />
        ) : partners.isError ? (
          <p className="text-sm text-muted-foreground">Nie udało się wczytać sklepów zaprzyjaźnionych.</p>
        ) : stores.length === 0 ? (
          <p className="text-sm text-muted-foreground">
            Ten sklep nie ma jeszcze sklepów zaprzyjaźnionych. Zaprosisz je w Ustawieniach sklepu.
          </p>
        ) : (
          <MultiComboboxField
            label="Sklepy zaprzyjaźnione"
            options={stores.map((store) => ({ value: store.id, label: storeLabel(store) }))}
            value={chosen}
            onChange={setChosen}
          />
        )}
        <FormActions>
          <Button variant="outline" size="lg" onClick={close}>
            Anuluj
          </Button>
          <Button size="lg" disabled={chosen.length === 0} loading={change.isPending} onClick={send}>
            Prześlij
          </Button>
        </FormActions>
      </DialogContent>
    </Dialog>
  )
}
