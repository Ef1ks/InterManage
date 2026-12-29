import { useState } from 'react'
import { FileDiffIcon, LinkIcon, PackageIcon, UnlinkIcon } from 'lucide-react'
import { Link } from 'react-router'
import { toast } from 'sonner'

import { CopyButton } from '@/components/CopyButton'
import { SearchInput } from '@/components/SearchInput'
import { Button } from '@/components/ui/button'
import { Card } from '@/components/ui/card'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { useCan } from '@/features/auth/api'
import { useCorrectionCandidates, useDeliveryCorrections } from '@/features/documents/api'
import {
  bonNumber,
  documentPaths,
  formatDocumentDate,
  formatMoney,
  formatPrice,
  formatQuantity,
} from '@/features/documents/format'
import { ArticleStatsButton } from '@/features/sales/ArticleStatsButton'
import { storeLabel } from '@/features/stores/current-store'
import { transferPaths } from '@/features/transfers/paths'
import { ApiError } from '@/lib/api'
import type { CorrectionCandidate, CorrectionCommonArticle, Document, DocumentSummary } from '@/lib/types'
import { cn } from '@/lib/utils'
import { LoadingPanel } from '@/components/LoadingPanel'

const errorMessage = (error: unknown, fallback: string) => (error instanceof ApiError ? error.message : fallback)

/**
 * Korekty przyjęcia PZ (błędu sklepu i od dostawcy) albo - w korekcie - przyjęcie, którego dotyczy. Przypięta korekta
 * zmienia wartości przyjęcia i wydruk bonu; faktury korekt od dostawcy pojawiają się przy przyjęciu. Tak samo ruch
 * międzymagazynowy: MM na plus to przyjęcie z innego sklepu albo poprawa błędnego MM, o czym decyduje przypięcie.
 */
export function DeliveryCorrections({ storeId, document }: { storeId: string; document: Document }) {
  if (document.transferReceiptOf) return <ReceiptOf transfer={document.transferReceiptOf} />
  if (document.correctable) return <DeliveryCorrectionList storeId={storeId} document={document} />
  if (document.attachableToDelivery) return <CorrectedDelivery storeId={storeId} document={document} />
  return null
}

/** MM na plus przypięty jako przyjęcie towaru od innego sklepu; odpina się go przy dokumencie do wprowadzenia. */
function ReceiptOf({ transfer }: { transfer: NonNullable<Document['transferReceiptOf']> }) {
  return (
    <section aria-labelledby="transfer-receipt-of" className="mb-6">
      <h3 id="transfer-receipt-of" className="mb-2 text-sm font-semibold">
        Przyjęcie od sklepu {storeLabel(transfer.fromStore)}
      </h3>
      <Card className="flex-row flex-wrap items-center gap-x-4 gap-y-2 px-4 py-3 tabular-nums">
        <PackageIcon aria-hidden className="size-4 shrink-0 text-muted-foreground" />
        <Link to={transferPaths.panel} className="min-w-0 flex-1 font-medium underline-offset-4 hover:underline">
          {transfer.number}
        </Link>
      </Card>
    </section>
  )
}

/** Przyjęcie: przypięte korekty z odpięciem i przypinanie kolejnych. */
function DeliveryCorrectionList({ storeId, document }: { storeId: string; document: Document }) {
  const canEdit = useCan('DOCUMENTS', 'EDIT')
  const { attach, detach } = useDeliveryCorrections(storeId, document.type, document.id)
  const [picking, setPicking] = useState(false)

  return (
    <section aria-labelledby="delivery-corrections" className="mb-6">
      <div className="mb-2 flex flex-wrap items-center justify-between gap-2">
        <h3 id="delivery-corrections" className="text-sm font-semibold">
          Korekty
        </h3>
        {canEdit && (
          <Button variant="outline" size="sm" onClick={() => setPicking(true)}>
            <LinkIcon />
            {document.type === 'MM' ? 'Przypnij poprawę' : 'Przypnij korektę'}
          </Button>
        )}
      </div>

      {document.corrections.length === 0 ? (
        <p className="text-sm text-muted-foreground">
          {document.type === 'MM'
            ? 'Brak korekt. Dokument był wystawiony błędnie? Przypnij ruch międzymagazynowy na plus, który go poprawia - wartości i linie przeliczą się razem z nim.'
            : 'Brak korekt. Przypnij korektę błędu sklepu albo od dostawcy - wartości przyjęcia i wydruk bonu przeliczą się razem z nią.'}
        </p>
      ) : (
        <Card className="gap-0 divide-y py-0">
          {document.corrections.map((correction) => (
            <div key={correction.id} className="flex flex-wrap items-center gap-x-4 gap-y-2 px-4 py-3 tabular-nums">
              <FileDiffIcon aria-hidden className="size-4 shrink-0 text-muted-foreground" />
              <div className="min-w-0 flex-1">
                <Link
                  to={documentPaths.document(correction.type, correction.id)}
                  className="font-medium underline-offset-4 hover:underline"
                >
                  {correction.typeSingular} {correction.number}
                </Link>
                <CopyButton
                  value={correction.number}
                  label={`Kopiuj numer ${correction.number}`}
                  className="ml-0.5 align-middle"
                />
                <div className="text-xs text-muted-foreground">
                  {formatDocumentDate(correction.documentDate)} · {correction.lineCount} poz.
                  {correction.linkedBy && ` · przypiął(-ęła) ${correction.linkedBy}`}
                </div>
              </div>
              <div className="text-right text-sm">
                <div className="font-medium">{signedMoney(correction.purchaseValue)} zł</div>
                <div className="text-xs text-muted-foreground">zakup netto</div>
              </div>
              {canEdit && (
                <Button
                  variant="ghost"
                  size="icon-sm"
                  aria-label={`Odepnij korektę ${correction.number}`}
                  title="Odepnij"
                  loading={detach.isPending && detach.variables === correction.id}
                  onClick={() =>
                    detach.mutate(correction.id, {
                      onSuccess: () =>
                        toast.success(`Odpięto korektę ${correction.number}`, {
                          action: { label: 'Przywróć', onClick: () => attach.mutate(correction.id) },
                        }),
                      onError: (error) => toast.error(errorMessage(error, 'Nie udało się odpiąć korekty')),
                    })
                  }
                >
                  <UnlinkIcon />
                </Button>
              )}
            </div>
          ))}
        </Card>
      )}

      <CorrectionPickerDialog storeId={storeId} document={document} open={picking} onOpenChange={setPicking} />
    </section>
  )
}

/** Korekta: przyjęcie, do którego jest przypięta, albo przypięcie do przyjęcia. */
function CorrectedDelivery({ storeId, document }: { storeId: string; document: Document }) {
  const canEdit = useCan('DOCUMENTS', 'EDIT')
  const { attach, detach } = useDeliveryCorrections(storeId, document.type, document.id)
  const [picking, setPicking] = useState(false)
  const delivery = document.correctionOf
  const transfer = document.type === 'MM'
  const deliveryLabel = delivery && (transfer ? delivery.number : `Bon ${bonNumber(delivery.number)}`)

  return (
    <section aria-labelledby="corrected-delivery" className="mb-6">
      <h3 id="corrected-delivery" className="mb-2 text-sm font-semibold">
        {transfer ? 'Poprawa ruchu międzymagazynowego' : 'Przyjęcie towaru, którego dotyczy'}
      </h3>
      {delivery ? (
        <Card className="flex-row flex-wrap items-center gap-x-4 gap-y-2 px-4 py-3 tabular-nums">
          <PackageIcon aria-hidden className="size-4 shrink-0 text-muted-foreground" />
          <div className="min-w-0 flex-1">
            <Link
              to={documentPaths.document(transfer ? 'MM' : 'PZ', delivery.id)}
              className="font-medium underline-offset-4 hover:underline"
            >
              {deliveryLabel}
            </Link>
            <CopyButton
              value={transfer ? delivery.number : bonNumber(delivery.number)}
              label={`Kopiuj numer ${transfer ? delivery.number : `bonu ${bonNumber(delivery.number)}`}`}
              className="ml-0.5 align-middle"
            />
            <div className="text-xs text-muted-foreground">
              {formatDocumentDate(delivery.documentDate)}
              {delivery.supplierName && ` · ${delivery.supplierName}`}
              {!transfer && ` · nr wewn. ${delivery.number}`}
            </div>
          </div>
          {canEdit && (
            <Button
              variant="ghost"
              size="icon-sm"
              aria-label={`Odepnij od ${transfer ? delivery.number : `bonu ${bonNumber(delivery.number)}`}`}
              title="Odepnij"
              loading={detach.isPending}
              onClick={() =>
                detach.mutate(delivery.id, {
                  onSuccess: () =>
                    toast.success(`Odpięto od ${transfer ? delivery.number : `bonu ${bonNumber(delivery.number)}`}`, {
                      action: { label: 'Przywróć', onClick: () => attach.mutate(delivery.id) },
                    }),
                  onError: (error) => toast.error(errorMessage(error, 'Nie udało się odpiąć korekty')),
                })
              }
            >
              <UnlinkIcon />
            </Button>
          )}
        </Card>
      ) : (
        <div className="flex flex-wrap items-center justify-between gap-2">
          <p className="text-sm text-muted-foreground">
            {transfer
              ? 'Dokument na plus to przyjęcie z innego sklepu albo poprawa błędnego ruchu. Jeśli to poprawa, wskaż poprawiany ruch - wartości i linie przeliczą się razem z nią.'
              : 'Nieprzypięta. Przypnij ją do bonu - wartości przyjęcia i wydruk bonu przeliczą się razem z nią.'}
          </p>
          {canEdit && (
            <Button variant="outline" size="sm" onClick={() => setPicking(true)}>
              <LinkIcon />
              {transfer ? 'Wskaż poprawiany ruch' : 'Przypnij do przyjęcia'}
            </Button>
          )}
        </div>
      )}
      <CorrectionPickerDialog storeId={storeId} document={document} open={picking} onOpenChange={setPicking} />
    </section>
  )
}

/** Okno wyboru drugiej strony z przypięciem i toastem „Cofnij”. */
function CorrectionPickerDialog({
  storeId,
  document,
  open,
  onOpenChange,
}: {
  storeId: string
  document: Document
  open: boolean
  onOpenChange: (open: boolean) => void
}) {
  const { attach, detach } = useDeliveryCorrections(storeId, document.type, document.id)
  const forDelivery = document.correctable
  const transfer = document.type === 'MM'
  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent className="gap-4 p-6 sm:max-w-2xl">
        {open && (
          <CorrectionPicker
            storeId={storeId}
            document={document}
            linking={attach.isPending}
            onPick={(candidate) =>
              attach.mutate(candidate.id, {
                onSuccess: () => {
                  onOpenChange(false)
                  toast.success(
                    forDelivery
                      ? `Przypięto korektę ${candidate.number}`
                      : `Przypięto do ${transfer ? candidate.number : `bonu ${bonNumber(candidate.number)}`}`,
                    {
                      description: transfer
                        ? 'Wartości i linie ruchu są już po korekcie.'
                        : 'Wartości przyjęcia i wydruk bonu są już po korekcie.',
                      action: { label: 'Cofnij', onClick: () => detach.mutate(candidate.id) },
                    },
                  )
                },
                onError: (error) => toast.error(errorMessage(error, 'Nie udało się przypiąć korekty')),
              })
            }
          />
        )}
      </DialogContent>
    </Dialog>
  )
}

function CorrectionPicker({
  storeId,
  document,
  linking,
  onPick,
}: {
  storeId: string
  document: Document
  linking: boolean
  onPick: (candidate: CorrectionCandidate) => void
}) {
  const [query, setQuery] = useState('')
  const {
    data: candidates = [],
    isPending,
    isError,
    isPlaceholderData,
  } = useCorrectionCandidates(storeId, document.type, document.id, query, true)
  const forDelivery = document.correctable
  const transfer = document.type === 'MM'

  return (
    <>
      <DialogHeader>
        <DialogTitle className="text-lg">
          {transfer
            ? forDelivery
              ? `Przypnij poprawę do ${document.number}`
              : `Który ruch poprawia ${document.number}?`
            : forDelivery
              ? `Przypnij korektę do bonu ${bonNumber(document.number)}`
              : `Przypnij ${document.typeSingular.toLowerCase()} ${document.number} do przyjęcia`}
        </DialogTitle>
        <DialogDescription>
          {transfer
            ? forDelivery
              ? 'Ruchy międzymagazynowe na plus z 60 dni po dokumencie, najpierw te z największą liczbą wspólnych artykułów.'
              : 'Ruchy międzymagazynowe z 60 dni przed poprawą, najpierw te z największą liczbą wspólnych artykułów.'
            : forDelivery
              ? 'Korekty tego dostawcy z roku po przyjęciu, najpierw te z największą liczbą wspólnych artykułów. Na zielono ilość i cena zgodne z bonem.'
              : 'Przyjęcia tego dostawcy ze 120 dni przed korektą, najpierw te z największą liczbą wspólnych artykułów. Na zielono ilość i cena zgodne z korektą.'}
        </DialogDescription>
      </DialogHeader>

      <SearchInput
        value={query}
        onChange={setQuery}
        placeholder={
          transfer
            ? 'Szukaj: numer dokumentu'
            : forDelivery
              ? 'Szukaj: numer korekty'
              : 'Szukaj: numer bonu, nr dok. dostawcy'
        }
      />

      <div
        className={cn(
          'max-h-[60svh] min-h-32 overflow-y-auto rounded-xl border transition-opacity duration-150',
          isPlaceholderData && 'opacity-60',
        )}
      >
        {isError ? (
          <p className="px-4 py-6 text-center text-sm text-destructive">Nie udało się wczytać dokumentów.</p>
        ) : isPending ? (
          <LoadingPanel className="m-3 h-24 rounded-lg" />
        ) : candidates.length === 0 ? (
          <p className="px-4 py-6 text-center text-sm text-muted-foreground">
            {transfer
              ? 'Brak pasujących ruchów międzymagazynowych.'
              : forDelivery
                ? 'Brak wolnych korekt od tego dostawcy.'
                : 'Brak przyjęć od tego dostawcy.'}
          </p>
        ) : (
          <ul className="divide-y">
            {candidates.map((candidate) => (
              <li key={candidate.id} className="px-4 py-3">
                <div className="flex flex-wrap items-center gap-x-4 gap-y-1 tabular-nums">
                  <span className="min-w-0 flex-1">
                    <span className="flex flex-wrap items-center gap-2 text-sm font-medium">
                      {candidate.type === 'PZ'
                        ? `Bon ${bonNumber(candidate.number)}`
                        : `${candidate.typeSingular} ${candidate.number}`}
                      {candidate.commonItems > 0 && (
                        <span className="rounded-md bg-emerald-200 px-1.5 py-0.5 text-[0.7rem] font-medium text-emerald-950 dark:bg-emerald-950/60 dark:text-emerald-100">
                          {commonItemsLabel(candidate.commonItems)}
                        </span>
                      )}
                    </span>
                    <span className="block truncate text-xs text-muted-foreground">
                      {[
                        formatDocumentDate(candidate.documentDate),
                        `${candidate.lineCount} poz.`,
                        candidate.supplierDocumentNumber && `dok. dostawcy ${candidate.supplierDocumentNumber}`,
                      ]
                        .filter(Boolean)
                        .join(' · ')}
                    </span>
                  </span>
                  <span className="text-right text-sm font-medium">{signedMoney(candidate.purchaseValue)} zł</span>
                  <Button variant="outline" size="sm" disabled={linking} onClick={() => onPick(candidate)}>
                    <LinkIcon />
                    Przypnij
                  </Button>
                </div>
                {candidate.commonArticles.length > 0 && (
                  <CommonArticles
                    articles={candidate.commonArticles}
                    candidateLabel={transfer ? (forDelivery ? 'Poprawa' : 'Ruch') : forDelivery ? 'Korekta' : 'Bon'}
                    documentLabel={transfer ? (forDelivery ? 'Ruch' : 'Poprawa') : forDelivery ? 'Bon' : 'Korekta'}
                  />
                )}
              </li>
            ))}
          </ul>
        )}
      </div>
    </>
  )
}

/**
 * Wspólne artykuły kandydata: ilość i cena zakupu po obu stronach, a zgodna ilość (bez znaku, korekta jest zwykle
 * na minus) i cena na zielono, bo po nich widać, której dostawy dotyczy korekta.
 */
function CommonArticles({
  articles,
  candidateLabel,
  documentLabel,
}: {
  articles: CorrectionCommonArticle[]
  candidateLabel: string
  documentLabel: string
}) {
  return (
    <table className="mt-2 w-full text-xs tabular-nums">
      <thead className="text-faint-foreground">
        <tr>
          <th className="py-1 pr-2 text-left font-normal">Artykuł</th>
          <th className="px-2 py-1 text-right font-normal">{candidateLabel}</th>
          <th className="py-1 pl-2 text-right font-normal">{documentLabel}</th>
        </tr>
      </thead>
      <tbody className="divide-y divide-border/60">
        {articles.map((article) => {
          const sameQuantity = Math.abs(article.candidateQuantity) === Math.abs(article.documentQuantity)
          const samePrice =
            article.candidatePrice != null &&
            article.documentPrice != null &&
            Math.abs(article.candidatePrice - article.documentPrice) < 0.005
          return (
            <tr key={article.itm8}>
              <td className="max-w-0 py-1.5 pr-2">
                <span className="flex min-w-0 items-center gap-1">
                  <span className="truncate" title={article.name ?? undefined}>
                    {article.name ?? article.itm8}
                  </span>
                  <ArticleStatsButton article={{ itm8: article.itm8, name: article.name }} className="shrink-0" />
                </span>
                <span className="block text-faint-foreground">{article.itm8}</span>
              </td>
              <td className="px-2 py-1.5 text-right whitespace-nowrap">
                <QuantityPrice
                  quantity={article.candidateQuantity}
                  price={article.candidatePrice}
                  unit={article.unit}
                  sameQuantity={sameQuantity}
                  samePrice={samePrice}
                />
              </td>
              <td className="py-1.5 pl-2 text-right whitespace-nowrap">
                <QuantityPrice
                  quantity={article.documentQuantity}
                  price={article.documentPrice}
                  unit={article.unit}
                  sameQuantity={sameQuantity}
                  samePrice={samePrice}
                />
              </td>
            </tr>
          )
        })}
      </tbody>
    </table>
  )
}

const MATCH = 'rounded bg-emerald-200 px-1 text-emerald-950 dark:bg-emerald-900/70 dark:text-emerald-100'

function QuantityPrice({
  quantity,
  price,
  unit,
  sameQuantity,
  samePrice,
}: {
  quantity: number
  price: number | null
  unit: string | null
  sameQuantity: boolean
  samePrice: boolean
}) {
  return (
    <>
      <span className={cn('font-medium', sameQuantity && MATCH)}>
        {quantity > 0 ? '' : quantity < 0 ? '−' : ''}
        {formatQuantity(Math.abs(quantity))} {unit ?? 'szt.'}
      </span>
      {price != null && (
        <>
          {' × '}
          <span className={cn(samePrice && MATCH)}>{formatPrice(price)} zł</span>
        </>
      )}
    </>
  )
}

/** Plakietka w wierszu listy: dokument z korektami albo korekta przypięta do bonu lub ruchu międzymagazynowego. */
export function CorrectionBadge({ document, type }: { document: DocumentSummary; type: string }) {
  const label = document.correctionTotals
    ? document.correctionTotals.count === 1
      ? 'Korekta'
      : `Korekty: ${document.correctionTotals.count}`
    : document.correctionOf
      ? type === 'MM'
        ? `Poprawia ${document.correctionOf.number}`
        : `Bon ${bonNumber(document.correctionOf.number)}`
      : null
  if (!label) return null
  return (
    <span className="rounded-md bg-violet-50 px-1.5 py-0.5 text-[0.7rem] font-medium text-violet-800 ring-1 ring-violet-200 dark:bg-violet-950/40 dark:text-violet-200 dark:ring-violet-800">
      {label}
    </span>
  )
}

/** "1 wspólny artykuł", "2 wspólne artykuły", "5 wspólnych artykułów". */
export function commonItemsLabel(count: number) {
  if (count === 1) return '1 wspólny artykuł'
  const lastTwo = count % 100
  const last = count % 10
  return last >= 2 && last <= 4 && (lastTwo < 12 || lastTwo > 14)
    ? `${count} wspólne artykuły`
    : `${count} wspólnych artykułów`
}

/** Kwota korekty ze znakiem: "+382,08", "−1 146,24". */
function signedMoney(value: number) {
  return value > 0 ? `+${formatMoney(value)}` : value < 0 ? `−${formatMoney(-value)}` : formatMoney(0)
}
