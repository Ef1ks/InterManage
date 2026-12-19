import { useState } from 'react'
import { BarcodeIcon, CircleAlertIcon, CircleCheckIcon, ClockIcon, PackagePlusIcon, ScaleIcon } from 'lucide-react'

import { LoadingPanel } from '@/components/LoadingPanel'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { useCan } from '@/features/auth/api'
import { cn } from '@/lib/utils'

import { NewArticleDialog } from './NewArticleDialog'
import { QuestionPanel } from './question-panel'
import {
  type ArticleProposal,
  type NewArticle,
  useNewArticleActions,
  useNewArticleDraft,
  useNewArticles,
} from './new-articles-api'

/** Zlecone kartoteki w rozmowie ze stanem; pytanie o niezałożone jest nad polem tekstu. */
export function NewArticleTiles({ storeId, proposals }: { storeId: string; proposals: ArticleProposal[] }) {
  const ordered = proposals.filter((proposal) => proposal.order)
  if (ordered.length === 0) return null
  return (
    <section
      aria-label="Zakładane kartoteki"
      className="overflow-hidden rounded-xl border bg-background dark:bg-input/20"
    >
      <ul className="divide-y">
        {ordered.map((proposal) => (
          <ProposalRow key={proposal.id} storeId={storeId} proposal={proposal} />
        ))}
      </ul>
    </section>
  )
}

/** Towar, którego sklep nie ma: kartotekę zakłada edycja Wprowadzania danych w formularzu przy każdym artykule. */
export function NewArticleQuestion({
  storeId,
  proposals,
  onDecline,
}: {
  storeId: string
  proposals: ArticleProposal[]
  onDecline: () => void
}) {
  return (
    <QuestionPanel
      title={proposals.length > 1 ? 'Założyć nowe kartoteki?' : 'Założyć nową kartotekę?'}
      onDecline={onDecline}
      actions={null}
    >
      <ul className="divide-y rounded-lg border bg-background dark:bg-input/20">
        {proposals.map((proposal) => (
          <ProposalRow key={proposal.id} storeId={storeId} proposal={proposal} />
        ))}
      </ul>
    </QuestionPanel>
  )
}

function ProposalRow({ storeId, proposal }: { storeId: string; proposal: ArticleProposal }) {
  const canEdit = useCan('DATA_ENTRY', 'EDIT')
  const draft = useNewArticleDraft(storeId)
  const [open, setOpen] = useState(false)
  const { order } = proposal
  const ean = order?.ean ?? proposal.ean
  const CodeIcon = ean ? BarcodeIcon : ScaleIcon

  const start = () => {
    setOpen(true)
    // Wypełniony formularz zostaje po zamknięciu okna: drugie otwarcie nie pyta AI jeszcze raz.
    if (!draft.data && !draft.isPending) draft.mutate(proposal)
  }

  return (
    <li className="flex flex-wrap items-center justify-between gap-x-4 gap-y-3 p-4">
      <div className="min-w-0 flex-1 basis-60">
        <p className="flex items-center gap-1.5 text-sm tabular-nums">
          <CodeIcon aria-hidden className="size-4 shrink-0 text-muted-foreground" />
          {ean ?? 'Na wagę, kod nada program'}
        </p>
        <p className="mt-1 font-medium break-words">
          {order?.name ?? [proposal.name, proposal.size].filter(Boolean).join(' ')}
          {(order?.brand ?? proposal.brand) && <> - {order?.brand ?? proposal.brand}</>}
        </p>
        <p className="text-xs text-muted-foreground">
          {order
            ? cardText(order)
            : proposal.weighed
              ? 'Kod PLU od razu'
              : proposal.deposit
                ? 'Kaucja od razu'
                : 'Nowy artykuł'}
        </p>
      </div>
      {order ? (
        <NewArticleState storeId={storeId} article={order} />
      ) : canEdit ? (
        <Button onClick={start}>
          <PackagePlusIcon data-icon="inline-start" />
          Załóż kartotekę
        </Button>
      ) : (
        <p className="max-w-56 text-sm text-muted-foreground">Kartotekę zakłada osoba z edycją Wprowadzania danych.</p>
      )}
      <NewArticleDialog storeId={storeId} source={{ proposal }} draft={draft} open={open} onOpenChange={setOpen} />
    </li>
  )
}

const cardText = (article: NewArticle) =>
  [
    article.weighed && (article.byPiece ? 'z kodem PLU na sztuki' : 'z kodem PLU'),
    article.depositCode !== null && `z kaucją ${article.depositCode}`,
  ]
    .filter(Boolean)
    .join(', ') || 'bez kaucji'

function statusOf(article: NewArticle) {
  switch (article.status) {
    case 'LOADING':
      return 'Zakładam w Mercalys'
    case 'LOAD_BY_HAND':
      return 'Wczytaj w Mercalys'
    case 'CARD':
      return article.weighed ? 'Nadaję kod PLU' : 'Ustawiam kaucję'
    case 'PRICES':
      return 'Wysyłam ceny na kasy'
    case 'FAILED':
      if (article.cardReady) return 'Bez cen na kasach'
      return article.articleLoaded ? (article.weighed ? 'Bez kodu PLU' : 'Bez kaucji') : 'Nie założono'
    case 'DONE':
      return 'Kartoteka założona'
  }
}

/** Stan zakładania i to, co można z nim zrobić. */
export function NewArticleState({
  storeId,
  article,
  allowed = false,
}: {
  storeId: string
  article: NewArticle
  /** Uprawnienie miejsca, z którego pochodzi zlecenie (kalkulator cen), zamiast Wprowadzania danych. */
  allowed?: boolean
}) {
  const canEnterData = useCan('DATA_ENTRY', 'EDIT')
  const canEdit = allowed || canEnterData
  const { retry, confirm, cancel, busy } = useNewArticleActions(storeId)
  const { status } = article
  const failed = status === 'FAILED'
  const done = status === 'DONE'
  const Icon = failed ? CircleAlertIcon : done ? CircleCheckIcon : ClockIcon
  return (
    <div className="flex max-w-full flex-col items-start gap-2 sm:max-w-sm sm:items-end">
      <span
        className={cn(
          'inline-flex items-center gap-1 rounded-full px-2.5 py-1 text-xs font-medium whitespace-nowrap',
          failed
            ? 'bg-red-200 text-red-950 dark:bg-red-900/70 dark:text-red-100'
            : done
              ? 'bg-emerald-200 text-emerald-950 dark:bg-emerald-900/70 dark:text-emerald-100'
              : 'bg-amber-200 text-amber-950 dark:bg-amber-900/70 dark:text-amber-100',
        )}
      >
        <Icon aria-hidden className="size-3.5" />
        {statusOf(article)}
      </span>
      {failed && article.error && <p className="text-xs text-muted-foreground sm:text-right">{article.error}</p>}
      {status === 'LOAD_BY_HAND' && (
        <p className="text-xs text-muted-foreground sm:text-right">
          Plik nowych artykułów jest w folderze sklepu, ale komputer sam go nie wczyta.
        </p>
      )}
      {canEdit && (failed || status === 'LOAD_BY_HAND' || status === 'LOADING') && (
        <div className="flex flex-wrap items-center gap-1">
          {failed && (
            <Button size="sm" loading={retry.isPending} disabled={busy} onClick={() => retry.mutate(article.id)}>
              Ponów
            </Button>
          )}
          {status !== 'LOADING' && (
            <Button
              variant="outline"
              size="sm"
              loading={confirm.isPending}
              disabled={busy}
              onClick={() => confirm.mutate(article.id)}
            >
              Zrobione ręcznie
            </Button>
          )}
          <Button variant="ghost" size="sm" disabled={busy} onClick={() => cancel.mutate(article)}>
            Anuluj
          </Button>
        </div>
      )}
    </div>
  )
}

/** Wszystkie zakładane kartoteki sklepu, najpierw niedokończone. */
export function NewArticlesDialog({
  storeId,
  open,
  onOpenChange,
}: {
  storeId: string
  open: boolean
  onOpenChange: (open: boolean) => void
}) {
  const articles = useNewArticles(storeId, open)
  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent className="sm:max-w-2xl">
        <DialogHeader>
          <DialogTitle>Nowe kartoteki</DialogTitle>
          <DialogDescription>
            Artykuły założone z propozycji asystenta i z kalkulatora cen. Najpierw powstaje artykuł, potem kaucja albo
            kod PLU, na końcu etykiety i ceny na kasy.
          </DialogDescription>
        </DialogHeader>
        {articles.isPending ? (
          <LoadingPanel className="h-48 rounded-xl" />
        ) : articles.isError ? (
          <div className="flex flex-col items-center gap-3 py-8 text-center">
            <p>Nie udało się wczytać listy kartotek.</p>
            <Button variant="outline" onClick={() => articles.refetch()}>
              Spróbuj ponownie
            </Button>
          </div>
        ) : articles.data.length === 0 ? (
          <p className="py-8 text-center text-muted-foreground">
            Nie ma jeszcze nowych kartotek. Wyślij asystentowi zdjęcie towaru, którego sklep nie ma.
          </p>
        ) : (
          <ul className="divide-y border-y">
            {articles.data.map((article) => (
              <li key={article.id} className="flex flex-wrap items-center justify-between gap-x-4 gap-y-2 py-3">
                <div className="min-w-0 flex-1 basis-60">
                  <p className="font-medium break-words">
                    {article.name}
                    {article.brand && <> - {article.brand}</>}
                  </p>
                  <p className="text-muted-foreground tabular-nums">
                    {article.ean}, {cardText(article)}
                  </p>
                  <p className="text-xs text-muted-foreground">
                    {[article.supplier, article.createdBy, new Date(article.createdAt).toLocaleDateString('pl-PL')]
                      .filter(Boolean)
                      .join(', ')}
                  </p>
                </div>
                <NewArticleState storeId={storeId} article={article} />
              </li>
            ))}
          </ul>
        )}
      </DialogContent>
    </Dialog>
  )
}
