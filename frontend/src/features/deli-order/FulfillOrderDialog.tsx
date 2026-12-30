import { useRef, useState, type FocusEvent, type KeyboardEvent } from 'react'
import { ArrowUpRightIcon, CheckCheckIcon, CornerDownLeftIcon } from 'lucide-react'
import { toast } from 'sonner'

import { FormActions } from '@/components/form'
import { SavedFolder } from '@/components/SavedFolder'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { CopiesField, useTransferCopies } from '@/features/assistant/transfer-notes'
import { useCan } from '@/features/auth/api'
import { orderExportPath, useFulfillOrder } from '@/features/deli-order/api'
import { groupItems } from '@/features/deli-order/group-items'
import { QuantityInput, formatQuantity, parseQuantity } from '@/features/deli-order/QuantityInput'
import { ArticleStatsButton } from '@/features/sales/ArticleStatsButton'
import { useIssueTransfer } from '@/features/transfers/api'
import { useIssuedToast } from '@/features/transfers/use-issued-toast'
import { ApiError, downloadFile } from '@/lib/api'
import { useProtoFolder } from '@/lib/proto-files'
import { ensureFolderAccess, saveApiFileToFolder } from '@/lib/saved-folders'
import type { DeliOrder } from '@/lib/types'

import { useSameCompany } from './use-same-company'

type Props = {
  storeId: string
  order: DeliOrder
  /** Ilości wpisane na stronie zamówienia, jeszcze niezapisane: okno startuje od nich. */
  initial: Record<string, string>
  open: boolean
  onOpenChange: (open: boolean) => void
}

/** Wpisywanie zrealizowanych ilości: ilość, Enter, następne pole. Na końcu Enter potwierdza. */
export function FulfillOrderDialog({ open, onOpenChange, ...props }: Props) {
  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent className="gap-5 p-6 sm:max-w-xl">
        {open && <FulfillForm {...props} onDone={() => onOpenChange(false)} />}
      </DialogContent>
    </Dialog>
  )
}

function FulfillForm({
  storeId,
  order,
  initial,
  onDone,
}: Omit<Props, 'open' | 'onOpenChange'> & { onDone: () => void }) {
  const protoFolder = useProtoFolder(storeId)
  const fulfill = useFulfillOrder(storeId, order.id)
  // Ten sam NIP: towar jedzie na MM z przeliczeniem w drugim sklepie. Inny: na fakturę, zostaje sam plik z ilościami.
  const sameCompany = useSameCompany(storeId, order.store.id)
  const canIssue = useCan('TRANSFERS', 'EDIT')
  const { issue, dialog: existingDialog } = useIssueTransfer(storeId)
  const issued = useIssuedToast()
  const [copies, setCopies] = useTransferCopies()
  /** Zamówienie ma już MM: druga dopiero po potwierdzeniu. */
  const [earlier, setEarlier] = useState<string | null>(null)
  const withTransfer = sameCompany === true && canIssue
  const [draft, setDraft] = useState(initial)
  const [submitting, setSubmitting] = useState(false)
  const listRef = useRef<HTMLDivElement>(null)
  const confirmRef = useRef<HTMLButtonElement>(null)

  const parsed = new Map(order.items.map((item) => [item.id, parseQuantity(draft[item.id] ?? '', item.unit)]))
  const errors = [...parsed.values()].filter(({ error }) => error).length

  const inputs = () => [...(listRef.current?.querySelectorAll('input') ?? [])]

  // Enter przechodzi do następnego pola, Shift+Enter wraca; po ostatnim fokus trafia na „Potwierdź”.
  const onKeyDown = (event: KeyboardEvent<HTMLDivElement>) => {
    if (event.key !== 'Enter' || !(event.target instanceof HTMLInputElement)) return
    event.preventDefault()
    const all = inputs()
    const next = all[all.indexOf(event.target) + (event.shiftKey ? -1 : 1)]
    if (next) next.focus()
    else if (!event.shiftKey) confirmRef.current?.focus()
  }

  // Zaznaczona ilość: wpisanie liczby od razu ją zastępuje, sam Enter zostawia.
  const onFocus = (event: FocusEvent<HTMLDivElement>) => {
    if (event.target instanceof HTMLInputElement) event.target.select()
  }

  const lines = order.items.flatMap((item) => {
    const quantity = parsed.get(item.id)?.value
    return quantity ? [{ code: item.ean, quantity }] : []
  })

  // Także zera: pozycja, która nie pojechała, nie jest na MM, ale zamówienie musi o niej wiedzieć.
  const orderItems = order.items.map((item) => ({ id: item.id, quantity: parsed.get(item.id)?.value ?? 0 }))

  const createTransfer = (again: boolean) =>
    issue.mutate(
      { orderId: order.id, copies: Number(copies), lines, orderItems, again },
      {
        onSuccess: (note) => {
          onDone()
          issued(note)
        },
        onError: (error) => {
          const message = error instanceof ApiError ? error.message : 'Nie udało się utworzyć MM'
          if (error instanceof ApiError && error.status === 409 && !again && message.includes('jest już MM')) {
            setEarlier(message)
          } else {
            toast.error(message)
          }
        },
      },
    )

  const confirm = async () => {
    setSubmitting(true)
    try {
      // Zgoda na zapis w folderze tylko zaraz po kliknięciu, zanim cokolwiek pójdzie do serwera.
      const folderReady = sameCompany === false && (await ensureFolderAccess(protoFolder.key))
      await fulfill.mutateAsync(order.items.map((item) => ({ id: item.id, quantity: parsed.get(item.id)!.value! })))
      onDone()
      if (!folderReady) {
        toast.success('Zamówienie zrealizowane')
        return
      }
      const path = orderExportPath(storeId, order.id, 'proto')
      try {
        await saveApiFileToFolder(protoFolder.key, path, 'zamowienie.Traite0')
        toast.success('Zamówienie zrealizowane', {
          description: 'Plik z ilościami zapisany w folderze. Inny NIP: potrzebna faktura.',
        })
      } catch (error) {
        toast.error('Zamówienie zrealizowane, ale pliku z ilościami nie zapisano', {
          description: error instanceof ApiError ? error.message : undefined,
          action: { label: 'Pobierz', onClick: () => downloadFile(path, 'zamowienie.Traite0') },
          duration: 15_000,
        })
      }
    } catch (error) {
      toast.error(error instanceof ApiError ? error.message : 'Nie udało się potwierdzić realizacji')
    } finally {
      setSubmitting(false)
    }
  }

  return (
    <>
      <DialogHeader>
        <DialogTitle className="text-lg">Zrealizowane ilości</DialogTitle>
        <DialogDescription>
          Wpisz, ile wydajesz, i naciśnij{' '}
          <kbd className="inline-flex items-center gap-1 rounded border bg-muted px-1.5 font-sans text-xs">
            Enter <CornerDownLeftIcon className="size-3" />
          </kbd>{' '}
          - przejdziesz do następnego produktu. Brak towaru to 0.
        </DialogDescription>
      </DialogHeader>

      <div ref={listRef} onKeyDown={onKeyDown} onFocus={onFocus} className="grid gap-4">
        {groupItems(order.items).map(({ section, categories }) => (
          <section key={section} aria-label={section} className="grid gap-3">
            <h3 className="text-xs font-semibold tracking-wide text-muted-foreground uppercase">{section}</h3>
            {categories.map(({ category, items }) => (
              <div key={category} className="grid gap-1">
                <h4 className="text-sm font-semibold">{category}</h4>
                {items.map((item) => {
                  const error = parsed.get(item.id)?.error
                  return (
                    <div key={item.id} className="flex items-center gap-3 py-1">
                      <div className="min-w-0 flex-1">
                        <div className="flex items-center gap-1">
                          <div className="min-w-0 truncate text-sm font-medium">{item.name ?? `EAN ${item.ean}`}</div>
                          <ArticleStatsButton article={item} skipTab />
                        </div>
                        <div className="text-xs text-muted-foreground tabular-nums">
                          zamówiono {formatQuantity(item.orderedQuantity, item.unit)}
                          {error && <span className="text-destructive"> · {error}</span>}
                        </div>
                      </div>
                      <QuantityInput
                        unit={item.unit}
                        value={draft[item.id] ?? ''}
                        invalid={Boolean(error)}
                        label={item.name ?? item.ean}
                        autoFocus={item.id === order.items[0]?.id}
                        onChange={(next) => setDraft((current) => ({ ...current, [item.id]: next }))}
                      />
                    </div>
                  )
                })}
              </div>
            ))}
          </section>
        ))}
      </div>

      {sameCompany === false && (
        <div className="grid gap-3">
          <p className="rounded-lg bg-amber-200 px-3 py-2 text-sm text-amber-950 dark:bg-amber-900/70 dark:text-amber-100">
            <strong>Inny NIP: potrzebna faktura.</strong> MM między sklepami nie powstanie, zapisze się tylko plik z
            ilościami.
          </p>
          <SavedFolder folder={protoFolder} />
        </div>
      )}
      {withTransfer && (
        <div className="grid gap-2">
          <CopiesField value={copies} onChange={setCopies} />
          <p className="text-sm text-muted-foreground">
            „Utwórz MM” realizuje zamówienie i od razu wysyła towar do przeliczenia w drugim sklepie.
          </p>
        </div>
      )}
      {sameCompany !== false && !canIssue && (
        <p className="text-sm text-muted-foreground">
          Zamówienie zostanie zrealizowane bez MM. MM tworzy osoba z edycją „MM między sklepami”.
        </p>
      )}
      {earlier && (
        <div
          role="alert"
          className="grid gap-3 rounded-lg bg-amber-200 p-3 text-sm text-amber-950 dark:bg-amber-900/70 dark:text-amber-100"
        >
          <p>{earlier}. Druga MM zdejmie towar ze stanu jeszcze raz. Zrobić kolejną?</p>
          <div className="flex justify-end gap-2">
            <Button variant="outline" size="sm" onClick={() => setEarlier(null)}>
              Nie
            </Button>
            <Button size="sm" loading={issue.isPending} onClick={() => createTransfer(true)}>
              Tak, kolejna MM
            </Button>
          </div>
        </div>
      )}

      {existingDialog}
      <FormActions>
        <Button type="button" variant="outline" size="lg" onClick={onDone}>
          Anuluj
        </Button>
        {withTransfer && lines.length > 0 ? (
          <>
            <Button
              type="button"
              variant="ghost"
              size="lg"
              title="Gdy ten towar jest już na innej MM"
              loading={submitting}
              disabled={errors > 0 || issue.isPending}
              onClick={confirm}
            >
              Zrealizuj bez MM
            </Button>
            <Button
              ref={confirmRef}
              type="button"
              size="lg"
              loading={issue.isPending}
              disabled={errors > 0 || submitting || earlier !== null}
              onClick={() => createTransfer(false)}
            >
              <ArrowUpRightIcon />
              {errors > 0 ? `Popraw ilości (${errors})` : 'Utwórz MM'}
            </Button>
          </>
        ) : (
          <Button ref={confirmRef} type="button" size="lg" loading={submitting} disabled={errors > 0} onClick={confirm}>
            <CheckCheckIcon />
            {errors > 0 ? `Popraw ilości (${errors})` : 'Potwierdź zrealizowanie'}
          </Button>
        )}
      </FormActions>
    </>
  )
}
