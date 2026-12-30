import { useState } from 'react'
import { SendIcon } from 'lucide-react'

import { Form, FormActions, SearchableSelectField, TextareaField } from '@/components/form'
import { Button } from '@/components/ui/button'
import { Card } from '@/components/ui/card'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { positions } from '@/features/assistant/transfer-notes'
import { useTransferTargets } from '@/features/assistant/transfer-notes-api'
import { useCan } from '@/features/auth/api'
import { formatDocumentDate, formatQuantity } from '@/features/documents/format'
import { ApiError } from '@/lib/api'
import { matchesSearch } from '@/lib/search'

import { useAdministersStore } from './access'
import { type IssuedDocument, useUnassignedActions, useUnassignedTransfers } from './api'

/** „Wskaż sklep”: MM zrobione prosto w Mercalys, o których drugi sklep dowie się dopiero po wskazaniu. */
export function UnassignedTransfers({
  storeId,
  receipts,
  query,
}: {
  storeId: string
  /** Przyjęcia zamiast wydań. */
  receipts: boolean
  query: string
}) {
  const { data } = useUnassignedTransfers(storeId)
  const canEdit = useCan('TRANSFERS', 'EDIT')
  const administers = useAdministersStore()
  const { restore } = useUnassignedActions(storeId)
  const matches = ({ number, date, lines }: IssuedDocument) =>
    matchesSearch([number, formatDocumentDate(date), ...lines.flatMap(({ name, ean }) => [name, ean])], query)
  const documents = (receipts ? data?.receipts : data?.documents)?.filter(matches) ?? []
  const dismissed = data?.dismissed.filter((one) => one.receipt === receipts && matches(one)) ?? []
  if (documents.length === 0 && dismissed.length === 0) return null
  const title = receipts ? 'Przyjęte w Mercalys, wskaż sklep' : 'Wystawione w Mercalys, wskaż sklep'
  return (
    <section aria-label={title} className="mb-8">
      <h2 className="font-semibold">
        {title}
        {documents.length > 0 && (
          <span className="ml-2 font-normal text-muted-foreground tabular-nums">{documents.length}</span>
        )}
      </h2>
      {documents.length > 0 && (
        <>
          <p className="mt-0.5 text-sm text-muted-foreground">
            {receipts
              ? 'Nie wiadomo, kto wydał ten towar. Wskazany sklep dostanie zadanie: podać swoją MM albo ją utworzyć.'
              : 'Drugi sklep jeszcze o nich nie wie. Po wskazaniu dostanie je do przeliczenia.'}
          </p>
          <Card className="mt-2 gap-0 py-0">
            <ul className="divide-y">
              {documents.map((document) => (
                <DocumentRow key={document.id} storeId={storeId} document={document} canEdit={canEdit} />
              ))}
            </ul>
          </Card>
        </>
      )}
      {dismissed.length > 0 && (
        <details className="mt-2 text-sm">
          <summary className="w-fit cursor-pointer rounded text-muted-foreground outline-none focus-visible:ring-3 focus-visible:ring-ring/50">
            Ruch wewnątrz sklepu ({dismissed.length})
          </summary>
          <ul className="mt-2 divide-y rounded-lg border">
            {dismissed.map(({ id, number, date, dismissedBy, dismissedNote }) => (
              <li key={id} className="flex flex-wrap items-center gap-x-4 gap-y-1 px-4 py-2 tabular-nums">
                <span className="min-w-0 flex-1 wrap-anywhere">
                  {number} · {formatDocumentDate(date)}
                  {dismissedBy && ` · ${dismissedBy}`}
                  {dismissedNote && <span className="block text-muted-foreground">{dismissedNote}</span>}
                </span>
                {canEdit && administers && (
                  <Button variant="ghost" disabled={restore.isPending} onClick={() => restore.mutate(id)}>
                    Przywróć
                  </Button>
                )}
              </li>
            ))}
          </ul>
        </details>
      )}
    </section>
  )
}

function DocumentRow({ storeId, document, canEdit }: { storeId: string; document: IssuedDocument; canEdit: boolean }) {
  const targets = useTransferTargets(storeId, canEdit)
  const { assign } = useUnassignedActions(storeId)
  const administers = useAdministersStore()
  const [closing, setClosing] = useState(false)
  const stores = targets.data?.stores ?? []
  const only = stores.length === 1 ? stores[0].id : ''
  const [picked, setPicked] = useState<string | null>(null)
  const target = picked ?? document.suggestedStoreId ?? only
  const store = stores.find(({ id }) => id === target)
  return (
    <li className="flex flex-wrap items-start gap-x-4 gap-y-3 px-4 py-3 text-sm">
      <div className="min-w-60 flex-1 tabular-nums">
        <p className="font-medium wrap-anywhere">{document.number}</p>
        <details>
          <summary className="w-fit cursor-pointer rounded text-muted-foreground outline-none focus-visible:ring-3 focus-visible:ring-ring/50">
            {formatDocumentDate(document.date)} · {positions(document.lines.length)}
          </summary>
          <ul className="mt-1">
            {document.lines.map((line, index) => (
              <li key={index} className="wrap-anywhere">
                {line.name ?? line.itm8}: {formatQuantity(line.quantity)} {line.unit}
              </li>
            ))}
          </ul>
        </details>
      </div>
      {canEdit && (
        <div className="flex w-full flex-wrap items-start gap-2 sm:w-auto">
          <SearchableSelectField
            className="w-full sm:w-72"
            label={document.receipt ? 'Od którego sklepu?' : 'Dla którego sklepu?'}
            options={stores.map(({ id, number, name }) => ({ value: id, label: `${number} ${name}` }))}
            value={store ? target : ''}
            hint={
              document.suggestedNumber && target === document.suggestedStoreId
                ? `Ma ${document.receipt ? 'wydanie' : 'przyjęcie'} z tym samym towarem: ${document.suggestedNumber}`
                : undefined
            }
            onChange={setPicked}
          />
          <Button
            size="lg"
            loading={assign.isPending}
            disabled={!store}
            onClick={() =>
              assign.mutate({
                id: document.id,
                receipt: document.receipt,
                storeId: target,
                name: `${store!.number} ${store!.name}`,
              })
            }
          >
            <SendIcon data-icon="inline-start" />
            Przekaż
          </Button>
          {administers && (
            <Button variant="ghost" size="lg" disabled={assign.isPending} onClick={() => setClosing(true)}>
              Ruch wewnątrz sklepu
            </Button>
          )}
          <InStoreDialog storeId={storeId} document={document} open={closing} onClose={() => setClosing(false)} />
        </div>
      )}
    </li>
  )
}

type InStoreProps = { storeId: string; document: IssuedDocument; onClose: () => void }

/** MM bez drugiego sklepu (gratisy, przeniesienie stanu): zamyka ją kierownik z opisem. */
function InStoreDialog({ open, onClose, ...props }: InStoreProps & { open: boolean }) {
  return (
    <Dialog open={open} onOpenChange={(next) => !next && onClose()}>
      <DialogContent className="gap-5 p-6 sm:max-w-lg">
        {open && <InStoreForm onClose={onClose} {...props} />}
      </DialogContent>
    </Dialog>
  )
}

function InStoreForm({ storeId, document, onClose }: InStoreProps) {
  const { dismiss } = useUnassignedActions(storeId)
  const [text, setText] = useState('')
  const [error, setError] = useState<string>()
  return (
    <Form
      onSubmit={(event) => {
        event.preventDefault()
        const description = text.trim()
        if (!description) {
          setError('Napisz, co to za ruch w sklepie')
          return
        }
        dismiss.mutate(
          { id: document.id, description },
          {
            onSuccess: onClose,
            onError: (cause) => setError(cause instanceof ApiError ? cause.message : 'Nie udało się zapisać'),
          },
        )
      }}
    >
      <DialogHeader>
        <DialogTitle className="text-lg">Co to za ruch w sklepie?</DialogTitle>
        <DialogDescription>
          {document.number}. Tak zamykasz tylko MM, która nie dotyczy innego sklepu, na przykład gratisy albo
          przeniesienie stanu.
        </DialogDescription>
      </DialogHeader>
      <TextareaField
        label="Opis"
        autoFocus
        maxLength={500}
        value={text}
        error={error}
        onChange={(event) => {
          setText(event.target.value)
          setError(undefined)
        }}
      />
      <FormActions>
        <Button type="button" variant="outline" size="lg" onClick={onClose}>
          Anuluj
        </Button>
        <Button type="submit" size="lg" loading={dismiss.isPending}>
          Zapisz
        </Button>
      </FormActions>
    </Form>
  )
}
