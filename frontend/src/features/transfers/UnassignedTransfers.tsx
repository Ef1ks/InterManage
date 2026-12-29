import { useState } from 'react'
import { SendIcon } from 'lucide-react'

import { SearchableSelectField } from '@/components/form'
import { Button } from '@/components/ui/button'
import { Card } from '@/components/ui/card'
import { positions } from '@/features/assistant/transfer-notes'
import { useTransferTargets } from '@/features/assistant/transfer-notes-api'
import { useCan } from '@/features/auth/api'
import { formatDocumentDate, formatQuantity } from '@/features/documents/format'
import { matchesSearch } from '@/lib/search'

import { type IssuedDocument, useUnassignedActions, useUnassignedTransfers } from './api'

/** „Wystawione w Mercalys, wskaż sklep”: drugi sklep dowie się o tych MM dopiero po wskazaniu. */
export function UnassignedTransfers({ storeId, query }: { storeId: string; query: string }) {
  const { data } = useUnassignedTransfers(storeId)
  const canEdit = useCan('TRANSFERS', 'EDIT')
  const { restore } = useUnassignedActions(storeId)
  const matches = ({ number, date, lines }: IssuedDocument) =>
    matchesSearch([number, formatDocumentDate(date), ...lines.flatMap(({ name, ean }) => [name, ean])], query)
  const documents = data?.documents.filter(matches) ?? []
  const dismissed = data?.dismissed.filter(matches) ?? []
  if (documents.length === 0 && dismissed.length === 0) return null
  return (
    <section aria-label="Wystawione w Mercalys, wskaż sklep" className="mb-8">
      <h2 className="font-semibold">
        Wystawione w Mercalys, wskaż sklep
        {documents.length > 0 && (
          <span className="ml-2 font-normal text-muted-foreground tabular-nums">{documents.length}</span>
        )}
      </h2>
      {documents.length > 0 && (
        <>
          <p className="mt-0.5 text-sm text-muted-foreground">
            Drugi sklep jeszcze o nich nie wie. Po wskazaniu dostanie je do przeliczenia.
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
            Nie dla sklepu ({dismissed.length})
          </summary>
          <ul className="mt-2 divide-y rounded-lg border">
            {dismissed.map(({ id, number, date, dismissedBy }) => (
              <li key={id} className="flex flex-wrap items-center gap-x-4 gap-y-1 px-4 py-2 tabular-nums">
                <span className="min-w-0 flex-1 wrap-anywhere">
                  {number} · {formatDocumentDate(date)}
                  {dismissedBy && ` · ${dismissedBy}`}
                </span>
                {canEdit && (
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
  const { assign, dismiss } = useUnassignedActions(storeId)
  const stores = targets.data?.stores ?? []
  const only = stores.length === 1 ? stores[0].id : ''
  const [picked, setPicked] = useState<string | null>(null)
  const target = picked ?? document.suggestedStoreId ?? only
  const store = stores.find(({ id }) => id === target)
  const busy = assign.isPending || dismiss.isPending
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
            label="Dla którego sklepu?"
            options={stores.map(({ id, number, name }) => ({ value: id, label: `${number} ${name}` }))}
            value={store ? target : ''}
            hint={
              document.suggestedNumber && target === document.suggestedStoreId
                ? `Ma przyjęcie z tym samym towarem: ${document.suggestedNumber}`
                : undefined
            }
            onChange={setPicked}
          />
          <Button
            size="lg"
            loading={assign.isPending}
            disabled={!store || busy}
            onClick={() => assign.mutate({ id: document.id, storeId: target, name: `${store!.number} ${store!.name}` })}
          >
            <SendIcon data-icon="inline-start" />
            Przekaż
          </Button>
          <Button
            variant="ghost"
            size="lg"
            loading={dismiss.isPending}
            disabled={busy}
            onClick={() => dismiss.mutate(document.id)}
          >
            Nie dla sklepu
          </Button>
        </div>
      )}
    </li>
  )
}
