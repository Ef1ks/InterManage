import { useMutation, useQuery } from '@tanstack/react-query'
import { BarcodeIcon, CheckIcon, CircleCheckIcon, ClockIcon, LinkIcon, Undo2Icon, XIcon } from 'lucide-react'
import { toast } from 'sonner'

import { CopyButton } from '@/components/CopyButton'
import { LoadingPanel } from '@/components/LoadingPanel'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { useCan } from '@/features/auth/api'
import { ArticleStatsButton } from '@/features/sales/ArticleStatsButton'
import { ApiError, api } from '@/lib/api'
import { cn } from '@/lib/utils'

/** Zatwierdzone dopięcie kodu EAN do artykułu w Mercalys. */
export type ProductCodeLink = {
  id: string
  itm8: string
  name: string | null
  ean: string
  /** `DONE`: kod jest przy artykule w danych sklepu (`confirmed`) albo ktoś oznaczył go jako dopięty. */
  status: 'WAITING' | 'DONE'
  confirmed: boolean
  createdBy: string | null
  createdAt: string
  doneAt: string | null
}

/** Propozycja pod odpowiedzią asystenta; `link` to zlecenie tego kodu, może być do innego artykułu. */
export type CodeProposal = {
  itm8: string
  name: string | null
  brand: string | null
  ean: string
  link: ProductCodeLink | null
}

const path = (storeId: string) => `/stores/${storeId}/product-code-links`

export function useCodeLinks(storeId: string, enabled: boolean) {
  return useQuery({
    queryKey: ['stores', storeId, 'product-code-links'],
    queryFn: () => api<ProductCodeLink[]>(path(storeId)),
    enabled,
  })
}

const showError = (error: Error) =>
  toast.error(error instanceof ApiError ? error.message : 'Nie udało się zapisać zmiany')

function useCodeLinkActions(storeId: string) {
  const create = useMutation({
    mutationFn: (body: { itm8: string; ean: string }) =>
      api<ProductCodeLink>(path(storeId), { method: 'POST', json: body }),
    onSuccess: (link) => toast.success('Kod zapisany do dopięcia', { description: `${link.ean} → ${link.name}` }),
    onError: showError,
  })
  const restore = useMutation({
    mutationFn: (id: string) => api<ProductCodeLink>(`${path(storeId)}/${id}/restore`, { method: 'POST' }),
    onError: showError,
  })
  const cancel = useMutation({
    mutationFn: (link: ProductCodeLink) => api<void>(`${path(storeId)}/${link.id}`, { method: 'DELETE' }),
    onSuccess: (_, link) =>
      toast.success('Anulowano dopięcie kodu', {
        description: `${link.ean} → ${link.name}`,
        action: { label: 'Przywróć', onClick: () => restore.mutate(link.id) },
      }),
    onError: showError,
  })
  const done = useMutation({
    mutationFn: ({ id, value }: { id: string; value: boolean }) =>
      api<ProductCodeLink>(`${path(storeId)}/${id}/done`, { method: value ? 'POST' : 'DELETE' }),
    onError: showError,
  })
  return { create, cancel, done }
}

/**
 * Propozycje dopięcia kodu pod odpowiedzią: jedno zatwierdzenie na kod. Zatwierdza edycja Wprowadzania danych, reszta
 * widzi propozycję i stan.
 */
export function CodeProposals({ storeId, proposals }: { storeId: string; proposals: CodeProposal[] }) {
  const canEdit = useCan('DATA_ENTRY', 'EDIT')
  const { create, cancel, done } = useCodeLinkActions(storeId)
  const busy = create.isPending || cancel.isPending || done.isPending

  return (
    <section
      aria-label="Propozycje dopięcia kodu"
      className="overflow-hidden rounded-xl border bg-background dark:bg-input/20"
    >
      <ul className="divide-y">
        {proposals.map((proposal) => {
          const own = proposal.link?.itm8 === proposal.itm8 ? proposal.link : null
          return (
            <li
              key={`${proposal.ean}-${proposal.itm8}`}
              className="flex flex-wrap items-center justify-between gap-x-4 gap-y-3 p-4"
            >
              <div className="min-w-0 flex-1 basis-60">
                <p className="flex items-center gap-1.5 text-sm tabular-nums">
                  <BarcodeIcon aria-hidden className="size-4 shrink-0 text-muted-foreground" />
                  {proposal.ean}
                </p>
                <p className="mt-1 flex items-center gap-1 font-medium">
                  <span className="min-w-0 break-words">
                    {proposal.name ?? proposal.itm8}
                    {proposal.brand && <> - {proposal.brand}</>}
                  </span>
                  <ArticleStatsButton article={proposal} />
                </p>
                <p className="text-xs text-muted-foreground tabular-nums">ITM8 {proposal.itm8}</p>
              </div>
              {own ? (
                <div className="flex flex-wrap items-center gap-2">
                  <LinkStatus link={own} />
                  {canEdit && own.status === 'WAITING' && (
                    <>
                      <Button
                        variant="outline"
                        size="sm"
                        disabled={busy}
                        onClick={() => done.mutate({ id: own.id, value: true })}
                      >
                        Dopięte w Mercalys
                      </Button>
                      <Button variant="ghost" size="sm" disabled={busy} onClick={() => cancel.mutate(own)}>
                        Anuluj
                      </Button>
                    </>
                  )}
                </div>
              ) : proposal.link ? (
                <p className="text-sm text-muted-foreground">Kod zlecony do: {proposal.link.name}</p>
              ) : canEdit ? (
                <Button
                  loading={create.isPending && create.variables.itm8 === proposal.itm8}
                  disabled={busy}
                  onClick={() => create.mutate({ itm8: proposal.itm8, ean: proposal.ean })}
                >
                  <LinkIcon data-icon="inline-start" />
                  Dopnij kod
                </Button>
              ) : (
                <p className="max-w-56 text-sm text-muted-foreground">Kod dopina osoba z edycją Wprowadzania danych.</p>
              )}
            </li>
          )
        })}
      </ul>
    </section>
  )
}

function LinkStatus({ link }: { link: ProductCodeLink }) {
  const waiting = link.status === 'WAITING'
  const Icon = waiting ? ClockIcon : CircleCheckIcon
  return (
    <span
      className={cn(
        'inline-flex items-center gap-1 rounded-full px-2.5 py-1 text-xs font-medium whitespace-nowrap',
        waiting
          ? 'bg-amber-200 text-amber-950 dark:bg-amber-900/70 dark:text-amber-100'
          : 'bg-emerald-200 text-emerald-950 dark:bg-emerald-900/70 dark:text-emerald-100',
      )}
    >
      <Icon aria-hidden className="size-3.5" />
      {waiting ? 'Czeka na dopięcie' : link.confirmed ? 'Kod jest przy artykule' : 'Oznaczony jako dopięty'}
    </span>
  )
}

/** Wszystkie zatwierdzone kody sklepu, najpierw czekające: lista do przepisania w Mercalys. */
export function CodeLinksDialog({
  storeId,
  open,
  onOpenChange,
}: {
  storeId: string
  open: boolean
  onOpenChange: (open: boolean) => void
}) {
  const links = useCodeLinks(storeId, open)
  const canEdit = useCan('DATA_ENTRY', 'EDIT')
  const { cancel, done } = useCodeLinkActions(storeId)
  const busy = cancel.isPending || done.isPending

  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent className="sm:max-w-2xl">
        <DialogHeader>
          <DialogTitle>Kody do dopięcia</DialogTitle>
          <DialogDescription>
            Dopisz kod w Mercalys na karcie artykułu („Kod EAN13”) i oznacz go jako dopięty. Kod, który przyjdzie z
            raportem multikodów, oznaczy się sam.
          </DialogDescription>
        </DialogHeader>
        {links.isPending ? (
          <LoadingPanel className="h-48 rounded-xl" />
        ) : links.isError ? (
          <div className="flex flex-col items-center gap-3 py-8 text-center">
            <p>Nie udało się wczytać listy kodów.</p>
            <Button variant="outline" onClick={() => links.refetch()}>
              Spróbuj ponownie
            </Button>
          </div>
        ) : links.data.length === 0 ? (
          <p className="py-8 text-center text-muted-foreground">
            Nie ma kodów do dopięcia. Wyślij asystentowi zdjęcie towaru, który się nie czyta.
          </p>
        ) : (
          <ul className="divide-y border-y">
            {links.data.map((link) => (
              <li key={link.id} className="flex flex-wrap items-center justify-between gap-x-4 gap-y-2 py-3">
                <div className="min-w-0 flex-1 basis-60">
                  <p className="flex items-center gap-1 font-medium">
                    <span className="min-w-0 break-words">{link.name ?? link.itm8}</span>
                    <ArticleStatsButton article={link} />
                  </p>
                  <p className="flex flex-wrap items-center gap-x-2 text-muted-foreground tabular-nums">
                    <span className="inline-flex items-center gap-1">
                      EAN <span className="text-foreground">{link.ean}</span>
                      <CopyButton value={link.ean} label="Kopiuj EAN" />
                    </span>
                    <span>ITM8 {link.itm8}</span>
                  </p>
                  <p className="text-xs text-muted-foreground">
                    {link.createdBy}, {new Date(link.createdAt).toLocaleDateString('pl-PL')}
                  </p>
                </div>
                <div className="flex items-center gap-1">
                  <LinkStatus link={link} />
                  {canEdit && link.status === 'WAITING' && (
                    <>
                      <Button
                        variant="ghost"
                        size="icon-sm"
                        aria-label="Oznacz jako dopięty"
                        title="Oznacz jako dopięty"
                        disabled={busy}
                        onClick={() => done.mutate({ id: link.id, value: true })}
                      >
                        <CheckIcon />
                      </Button>
                      <Button
                        variant="ghost"
                        size="icon-sm"
                        aria-label="Anuluj dopięcie"
                        title="Anuluj dopięcie"
                        disabled={busy}
                        onClick={() => cancel.mutate(link)}
                      >
                        <XIcon />
                      </Button>
                    </>
                  )}
                  {canEdit && link.status === 'DONE' && !link.confirmed && (
                    <Button
                      variant="ghost"
                      size="icon-sm"
                      aria-label="Cofnij oznaczenie"
                      title="Cofnij oznaczenie"
                      disabled={busy}
                      onClick={() => done.mutate({ id: link.id, value: false })}
                    >
                      <Undo2Icon />
                    </Button>
                  )}
                </div>
              </li>
            ))}
          </ul>
        )}
      </DialogContent>
    </Dialog>
  )
}
