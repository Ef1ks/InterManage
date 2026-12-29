import { useState } from 'react'
import { ArrowUpRightIcon } from 'lucide-react'

import { Form, FormActions, SearchableSelectField } from '@/components/form'
import { LoadingPanel } from '@/components/LoadingPanel'
import { Button } from '@/components/ui/button'
import { CopiesField, useTransferCopies } from '@/features/assistant/transfer-notes'
import { useTransferTargets } from '@/features/assistant/transfer-notes-api'

/** Ostatnio wybrany sklep, osobno dla każdego sklepu: MM idą zwykle do tego samego sąsiada. */
const TARGET_KEY = (storeId: string) => `intermanage.transferTarget.${storeId}`

/** Dla którego sklepu jest MM i ile wydrukować; bez sklepu MM nie powstanie. */
export function IssueTransferForm({
  storeId,
  pending,
  disabled = false,
  onIssue,
  onCancel,
}: {
  storeId: string
  pending: boolean
  disabled?: boolean
  onIssue: (target: { id: string; name: string }, copies: number) => void
  onCancel: () => void
}) {
  const targets = useTransferTargets(storeId, true)
  const stores = targets.data?.stores ?? []
  const [picked, setPicked] = useState<string | null>(null)
  const [copies, setCopies] = useTransferCopies()
  const [error, setError] = useState(false)
  const remembered = localStorage.getItem(TARGET_KEY(storeId))
  const only = stores.length === 1 ? stores[0].id : undefined
  const selected = stores.find(({ id }) => id === picked)
  const suggested = stores.find(({ id }) => id === remembered && id !== only)

  if (targets.isPending) return <LoadingPanel className="h-28 rounded-xl" />
  if (stores.length === 0) {
    return (
      <div className="grid gap-4">
        <div className="rounded-lg bg-muted px-4 py-3 text-sm">
          <p className="font-medium">
            {targets.isError ? 'Nie udało się wczytać sklepów' : 'Nie ma innego sklepu z tym samym NIP-em'}
          </p>
          <p>
            {targets.isError
              ? 'Zamknij okno i spróbuj jeszcze raz.'
              : 'Do sklepu z innym NIP-em potrzebna jest faktura, nie MM. NIP uzupełnia właściciel w danych sklepu.'}
          </p>
        </div>
        <FormActions>
          <Button variant="outline" size="lg" onClick={onCancel}>
            Wróć
          </Button>
        </FormActions>
      </div>
    )
  }
  return (
    <Form
      onSubmit={(event) => {
        event.preventDefault()
        if (!selected) {
          setError(true)
          return
        }
        localStorage.setItem(TARGET_KEY(storeId), selected.id)
        onIssue({ id: selected.id, name: `${selected.number} ${selected.name}` }, Number(copies))
      }}
    >
      <SearchableSelectField
        label="Na jaki sklep?"
        options={stores.map(({ id, number, name }) => ({ value: id, label: `${number} ${name}` }))}
        value={picked ?? ''}
        hint={
          error && !selected ? (
            <span className="font-medium text-destructive">Wybierz sklep, dla którego jest MM.</span>
          ) : suggested && !selected ? (
            <button
              type="button"
              className="rounded underline underline-offset-4 outline-none focus-visible:ring-3 focus-visible:ring-ring/50"
              onClick={() => setPicked(suggested.id)}
            >
              Ostatnio: {suggested.number} {suggested.name}
            </button>
          ) : (
            'Tylko sklepy z tym samym NIP-em.'
          )
        }
        onChange={(value) => setPicked(value || null)}
      />
      <CopiesField value={copies} onChange={setCopies} />
      <p className="text-sm text-muted-foreground">
        Drugi sklep od razu dostanie MM do przeliczenia, a komputer tego sklepu wprowadzi ją do Mercalys.
      </p>
      <FormActions>
        <Button type="button" variant="outline" size="lg" disabled={pending} onClick={onCancel}>
          Wróć
        </Button>
        <Button type="submit" size="lg" loading={pending} disabled={disabled}>
          <ArrowUpRightIcon data-icon="inline-start" />
          Utwórz MM
        </Button>
      </FormActions>
    </Form>
  )
}
