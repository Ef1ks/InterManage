import { useState } from 'react'
import { useMutation, useQuery } from '@tanstack/react-query'
import {
  BarcodeIcon,
  CircleAlertIcon,
  CircleCheckIcon,
  ClockIcon,
  LoaderCircleIcon,
  PackagePlusIcon,
  type LucideIcon,
} from 'lucide-react'
import { toast } from 'sonner'

import { CopyButton } from '@/components/CopyButton'
import { LoadingPanel } from '@/components/LoadingPanel'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { RadioGroup, RadioGroupItem } from '@/components/ui/radio-group'
import { useCan } from '@/features/auth/api'
import { plural } from '@/features/dashboard/plural'
import { ArticleStatsButton } from '@/features/sales/ArticleStatsButton'
import { ApiError, api } from '@/lib/api'
import { cn } from '@/lib/utils'

import { CodeLinkArticleDialog } from './CodeLinkArticleDialog'
import { QuestionPanel } from './question-panel'

/** Zatwierdzone dopięcie kodu EAN do artykułu; kod w Mercalys dopisuje makro na komputerze sklepu. */
export type ProductCodeLink = {
  id: string
  itm8: string
  name: string | null
  ean: string
  /**
   * `WAITING`: czeka na makro albo makro go dopina (`inMacro`), `FAILED`: makro go nie dopięło (`failure`),
   * `NO_ARTICLE`: karty artykułu w Mercalys nie było (`articleQueued`: artykuł już się zakłada), `DONE`: kod jest przy
   * artykule w danych sklepu (`confirmed`), dopięło go makro albo ktoś oznaczył go jako dopięty.
   */
  status: 'WAITING' | 'FAILED' | 'NO_ARTICLE' | 'DONE'
  confirmed: boolean
  noDeposit: boolean
  /** Opakowanie kodu („Opak. sprzedaż”, np. 0,25 dla puszki z czteropaka); puste = bez zmiany. */
  salePack: number | null
  /** Współczynnik ceny kodu promocyjnego (kod 30… = obniżka o 30% = 0,7); puste = zwykły kod. */
  priceFactor: number | null
  inMacro: boolean
  failure: string | null
  articleQueued: boolean
  /** Artykuł założony po ostatnim raporcie kartoteki: `itm8` to na razie jego EAN. */
  newArticle: boolean
  /** Zlecenie usuwa kod z artykułu, a nie dopina. */
  removal: boolean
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
  /** Osoba napisała, że towar jest bez kaucji (puste w starszych rozmowach). */
  noDeposit: boolean | null
  salePack: number | null
  priceFactor: number | null
  /** Artykuł wskazała osoba z rangą kierownika, a nie znalazł go asystent. */
  manual: boolean | null
  /** Artykuł, z którego kod się przenosi. */
  movedFrom: string | null
  /** Artykuł założony po ostatnim raporcie kartoteki: `itm8` to na razie jego EAN. */
  newArticle: boolean | null
  /** Kod ma zniknąć z artykułu; `newPriority` to kod, na który przejdzie priorytet. */
  removal?: boolean | null
  newPriority?: string | null
  link: ProductCodeLink | null
}

type CodeToLink = {
  itm8: string
  ean: string
  noDeposit: boolean
  salePack: number | null
  priceFactor: number | null
  moved: boolean
  removal?: boolean
}

/** Opis kodu: obniżka kodu promocyjnego, opakowanie inne niż 1, brak kaucji, artykuł wskazany ręcznie. */
type CodeTraits = { noDeposit: boolean; salePack?: number | null; priceFactor?: number | null; manual?: boolean | null }

const discount = (factor: number) => Math.round((1 - factor) * 100)

const packLabel = (pack: number) => pack.toLocaleString('pl-PL', { maximumFractionDigits: 3 })

const path = (storeId: string) => `/stores/${storeId}/product-code-links`

const verb = (links: ProductCodeLink[]) =>
  links.every(({ removal }) => removal) ? 'usuwa' : links.some(({ removal }) => removal) ? 'zmienia' : 'dopina'

const codeCount = (count: number) => `${count} ${plural(count, 'kod', 'kody', 'kodów')}`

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
  // Kilka kodów naraz idzie jednym żądaniem, żeby serwer zlecił jedno makro (kody artykułu na jednej karcie).
  const create = useMutation({
    mutationFn: (codes: CodeToLink[]) =>
      api<ProductCodeLink[]>(`${path(storeId)}/batch`, { method: 'POST', json: { codes } }),
    onSuccess: (links) => {
      const failed = links.find((link) => link.status === 'FAILED')
      if (failed) {
        toast.error(links.length > 1 ? 'Kody zapisane, ale makro nie ruszyło' : 'Kod zapisany, ale makro nie ruszyło', {
          description: failed.failure ?? undefined,
        })
      } else if (links.length === 1) {
        const [link] = links
        toast.success(link.removal ? 'Komputer sklepu usuwa kod' : 'Komputer sklepu dopina kod', {
          description: link.removal ? `${link.ean} z ${link.name}` : `${link.ean} → ${link.name}`,
        })
      } else {
        toast.success(`Komputer sklepu ${verb(links)} ${codeCount(links.length)} jednym makrem`)
      }
    },
    onError: showError,
  })
  const retry = useMutation({
    mutationFn: (id: string) => api<ProductCodeLink>(`${path(storeId)}/${id}/retry`, { method: 'POST' }),
    onError: showError,
  })
  const retryAll = useMutation({
    mutationFn: (ids: string[]) => api<ProductCodeLink[]>(`${path(storeId)}/retry`, { method: 'POST', json: { ids } }),
    onSuccess: (links) => {
      const failed = links.find((link) => link.status === 'FAILED')
      if (failed) toast.error('Makro nie ruszyło', { description: failed.failure ?? undefined })
      else toast.success(`Komputer sklepu ${verb(links)} ${codeCount(links.length)} jednym makrem`)
    },
    onError: showError,
  })
  const restore = useMutation({
    mutationFn: (id: string) => api<ProductCodeLink>(`${path(storeId)}/${id}/restore`, { method: 'POST' }),
    onError: showError,
  })
  const cancel = useMutation({
    mutationFn: (link: ProductCodeLink) => api<void>(`${path(storeId)}/${link.id}`, { method: 'DELETE' }),
    onSuccess: (_, link) =>
      toast.success(link.removal ? 'Anulowano usunięcie kodu' : 'Anulowano dopięcie kodu', {
        description: link.removal ? `${link.ean} z ${link.name}` : `${link.ean} → ${link.name}`,
        action: { label: 'Przywróć', onClick: () => restore.mutate(link.id) },
      }),
    onError: showError,
  })
  const done = useMutation({
    mutationFn: ({ id, value }: { id: string; value: boolean }) =>
      api<ProductCodeLink>(`${path(storeId)}/${id}/done`, { method: value ? 'POST' : 'DELETE' }),
    onError: showError,
  })
  return { create, retry, retryAll, cancel, done }
}

type CodeGroup = { ean: string; proposals: CodeProposal[] }

/** Propozycje tego samego kodu razem: osoba wybiera z nich jeden artykuł. */
function byCode(proposals: CodeProposal[]): CodeGroup[] {
  const groups = new Map<string, CodeProposal[]>()
  proposals.forEach((proposal) => {
    const key = proposal.removal ? `${proposal.ean} ${proposal.itm8}` : proposal.ean
    groups.set(key, [...(groups.get(key) ?? []), proposal])
  })
  return [...groups.values()].map((group) => ({ ean: group[0].ean, proposals: group }))
}

/** Zatwierdzone kody w rozmowie ze stanem dopięcia; pytanie o niezatwierdzone jest nad polem tekstu. */
export function CodeTiles({ storeId, proposals }: { storeId: string; proposals: CodeProposal[] }) {
  const linked = byCode(proposals).flatMap((group) => {
    const link = group.proposals.find((proposal) => proposal.link)?.link
    return link ? [{ ...group, link }] : []
  })
  return (
    <>
      {linked.map((group) => (
        <LinkedCode key={`${group.ean}-${group.link.removal}`} storeId={storeId} {...group} />
      ))}
      <RetryAllCodes storeId={storeId} links={linked.map(({ link }) => link)} />
    </>
  )
}

/** Kilka nieudanych kodów (np. przerwane makro) jeszcze raz, jednym makrem. */
function RetryAllCodes({ storeId, links }: { storeId: string; links: ProductCodeLink[] }) {
  const canEdit = useCan('DATA_ENTRY', 'EDIT')
  const { retryAll } = useCodeLinkActions(storeId)
  const failed = links.filter((link) => link.status === 'FAILED')
  if (!canEdit || failed.length < 2) return null
  return (
    <div>
      <Button loading={retryAll.isPending} onClick={() => retryAll.mutate(failed.map((link) => link.id))}>
        Ponów wszystkie ({failed.length})
      </Button>
    </div>
  )
}

function LinkedCode({
  storeId,
  ean,
  proposals,
  link,
}: {
  storeId: string
  ean: string
  proposals: CodeProposal[]
  link: ProductCodeLink
}) {
  const canEdit = useCan('DATA_ENTRY', 'EDIT')
  const actions = useCodeLinkActions(storeId)
  const own = proposals.find((proposal) => proposal.itm8 === link.itm8)
  return (
    <section aria-label={`${link.removal ? 'Usunięcie' : 'Dopięcie'} kodu ${ean}`} className={TILE}>
      <CodeLine ean={ean} traits={{ ...link, manual: own?.manual }} />
      {own ? (
        <ArticleLine article={own} className="mt-2" />
      ) : (
        <p className="mt-2 text-sm text-muted-foreground">Kod zlecony do innego artykułu: {link.name}</p>
      )}
      <LinkState storeId={storeId} link={link} actions={actions} canEdit={canEdit} className="mt-3" />
    </section>
  )
}

/**
 * „Dopiąć kod?” nad polem tekstu: wszystkie kody odpowiedzi razem (przy kilku propozycjach kodu wybór artykułu) i jedno
 * „Tak, dopnij”, które zleca jedno makro. Zatwierdza edycja Wprowadzania danych.
 */
export function CodeQuestion({
  storeId,
  proposals,
  onDecline,
}: {
  storeId: string
  proposals: CodeProposal[]
  onDecline: () => void
}) {
  const groups = byCode(proposals)
  const canEdit = useCan('DATA_ENTRY', 'EDIT')
  const actions = useCodeLinkActions(storeId)
  const [chosen, setChosen] = useState<Record<string, string>>({})
  const pick = (group: CodeGroup) =>
    group.proposals.find((proposal) => proposal.itm8 === chosen[group.ean]) ?? group.proposals[0]
  const noDeposit = (group: CodeGroup) => group.proposals.some((proposal) => proposal.noDeposit)
  const traits = (group: CodeGroup): CodeTraits => ({ ...pick(group), noDeposit: noDeposit(group) })
  const promo = groups.every((group) => group.proposals.every((proposal) => proposal.priceFactor !== null))

  const many = groups.length > 1
  const choice = groups.some((group) => group.proposals.length > 1)
  // Wszystkie kody do jednego artykułu: artykuł raz, pod nim lista kodów.
  const article = groups.every(
    (group) => group.proposals.length === 1 && group.proposals[0].itm8 === groups[0].proposals[0].itm8,
  )
    ? groups[0].proposals[0]
    : null
  const title = promo
    ? many
      ? `Dodać ${codeCount(groups.length)} ${plural(groups.length, 'promocyjny', 'promocyjne', 'promocyjnych')}?`
      : 'Dodać kod promocyjny?'
    : choice
      ? many
        ? 'Do których artykułów dopiąć kody?'
        : 'Do którego artykułu dopiąć kod?'
      : many
        ? `Dopiąć ${codeCount(groups.length)}?`
        : 'Dopiąć kod?'

  return (
    <QuestionPanel
      title={title}
      onDecline={onDecline}
      actions={
        canEdit && (
          <Button
            loading={actions.create.isPending}
            onClick={() =>
              actions.create.mutate(
                groups.map((group) => ({
                  itm8: pick(group).itm8,
                  ean: group.ean,
                  noDeposit: noDeposit(group),
                  salePack: pick(group).salePack,
                  priceFactor: pick(group).priceFactor,
                  moved: !!pick(group).movedFrom,
                })),
              )
            }
          >
            {promo ? (many ? 'Tak, dodaj wszystkie' : 'Tak, dodaj') : many ? 'Tak, dopnij wszystkie' : 'Tak, dopnij'}
          </Button>
        )
      }
      note={
        canEdit
          ? many
            ? 'Komputer sklepu dopisze wszystkie kody w Mercalys jednym makrem, wydrukuje oczekujące etykiety, wyśle ceny na kasy i pobierze multikody.'
            : 'Komputer sklepu dopisze kod w Mercalys, wydrukuje oczekujące etykiety, wyśle ceny na kasy i pobierze multikody.'
          : `${many ? 'Kody' : 'Kod'} ${promo ? 'dodaje' : 'dopina'} osoba z edycją Wprowadzania danych.`
      }
    >
      {article ? (
        <>
          <div className="grid gap-1">
            {groups.map((group) => (
              <CodeLine key={group.ean} ean={group.ean} traits={traits(group)} />
            ))}
          </div>
          <ArticleLine article={article} className="mt-2" />
          {groups.map((group) => (
            <MovedFrom key={group.ean} proposal={pick(group)} />
          ))}
        </>
      ) : (
        <div className={cn(many && 'divide-y rounded-lg border bg-background dark:bg-input/20')}>
          {groups.map((group) => (
            <div key={group.ean} className={cn(many && 'px-3 py-2.5')}>
              <CodeLine ean={group.ean} traits={traits(group)} />
              {group.proposals.length > 1 ? (
                <RadioGroup
                  value={pick(group).itm8}
                  onValueChange={(value) => setChosen((current) => ({ ...current, [group.ean]: String(value) }))}
                  aria-label={`Artykuł dla kodu ${group.ean}`}
                  className="mt-2 gap-0 divide-y overflow-hidden rounded-lg border"
                >
                  {group.proposals.map((proposal) => (
                    <label
                      key={proposal.itm8}
                      className="flex cursor-pointer items-center gap-3 px-3 py-2.5 transition-colors hover:bg-muted/60 has-data-checked:bg-muted"
                    >
                      <RadioGroupItem value={proposal.itm8} disabled={!canEdit} />
                      <ArticleLine article={proposal} />
                    </label>
                  ))}
                </RadioGroup>
              ) : (
                <ArticleLine article={group.proposals[0]} className="mt-2" />
              )}
              <MovedFrom proposal={pick(group)} />
            </div>
          ))}
        </div>
      )}
    </QuestionPanel>
  )
}

/** „Usunąć kod?” nad polem tekstu: wszystkie kody odpowiedzi jednym „Tak”, artykuły zostają. */
export function CodeRemovalQuestion({
  storeId,
  proposals,
  onDecline,
}: {
  storeId: string
  proposals: CodeProposal[]
  onDecline: () => void
}) {
  const canEdit = useCan('DATA_ENTRY', 'EDIT')
  const { create } = useCodeLinkActions(storeId)
  const many = proposals.length > 1
  return (
    <QuestionPanel
      title={many ? `Usunąć ${codeCount(proposals.length)} EAN?` : 'Usunąć kod EAN?'}
      onDecline={onDecline}
      actions={
        canEdit && (
          <Button
            variant="destructive"
            loading={create.isPending}
            onClick={() =>
              create.mutate(
                proposals.map(({ itm8, ean }) => ({
                  itm8,
                  ean,
                  noDeposit: false,
                  salePack: null,
                  priceFactor: null,
                  moved: false,
                  removal: true,
                })),
              )
            }
          >
            {many ? 'Tak, usuń wszystkie' : 'Tak, usuń'}
          </Button>
        )
      }
      note={
        canEdit
          ? `Komputer sklepu usunie ${many ? 'kody' : 'kod'} w Mercalys i wyśle zmiany na kasy. ${many ? 'Artykuły zostają' : 'Artykuł zostaje'}, a usunięty kod przestanie się czytać.`
          : `${many ? 'Kody' : 'Kod'} usuwa osoba z edycją Wprowadzania danych.`
      }
    >
      <div className={cn(many && 'divide-y rounded-lg border bg-background dark:bg-input/20')}>
        {proposals.map((proposal) => (
          <div key={`${proposal.itm8}-${proposal.ean}`} className={cn(many && 'px-3 py-2.5')}>
            <CodeLine ean={proposal.ean} traits={{ noDeposit: false }} />
            <ArticleLine article={proposal} className="mt-2" />
            {proposal.newPriority && (
              <p className="mt-2 text-sm">
                To kod priorytetowy. Priorytet przejdzie na{' '}
                <strong className="font-semibold tabular-nums">{proposal.newPriority}</strong>.
              </p>
            )}
          </div>
        ))}
      </div>
    </QuestionPanel>
  )
}

/** Kod przenoszony z innego artykułu: zatwierdzający ma wiedzieć, skąd zniknie. */
function MovedFrom({ proposal }: { proposal: CodeProposal }) {
  return proposal.movedFrom ? (
    <p className="mt-2 text-sm">
      Komputer sklepu usunie kod {proposal.ean} z artykułu {proposal.movedFrom} i dopnie go tutaj.
    </p>
  ) : null
}

const TILE = 'rounded-lg bg-chat-in p-4 shadow-xs'

/** Wzór kodu wagi producenta (zera w miejscu wagi): kasa czyta po nim każdą paczkę. Kody 20 i 24 nadaje sklep. */
const producerWeightCode = (ean: string) => /^2[1-35-9]\d{5}0{6}$/.test(ean)

const BADGE = 'rounded-full px-2 py-0.5 text-xs font-medium'

function CodeLine({ ean, traits, className }: { ean: string; traits: CodeTraits; className?: string }) {
  const { noDeposit, salePack, priceFactor, manual } = traits
  return (
    <p className={cn('flex flex-wrap items-center gap-x-2 gap-y-1 text-sm tabular-nums', className)}>
      <BarcodeIcon aria-hidden className="size-4 shrink-0 text-muted-foreground" />
      {ean}
      {producerWeightCode(ean) && (
        <span className={cn(BADGE, 'bg-violet-200 text-violet-950 dark:bg-violet-900/70 dark:text-violet-100')}>
          kod wagi producenta
        </span>
      )}
      {priceFactor != null && (
        <span className={cn(BADGE, 'bg-emerald-200 text-emerald-950 dark:bg-emerald-900/70 dark:text-emerald-100')}>
          −{discount(priceFactor)}% (cena × {packLabel(priceFactor)})
        </span>
      )}
      {salePack != null && salePack !== 1 && (
        <span className={cn(BADGE, 'bg-violet-200 text-violet-950 dark:bg-violet-900/70 dark:text-violet-100')}>
          opakowanie {packLabel(salePack)}
        </span>
      )}
      {noDeposit && (
        <span className={cn(BADGE, 'bg-sky-200 text-sky-950 dark:bg-sky-900/70 dark:text-sky-100')}>bez kaucji</span>
      )}
      {manual && (
        <span className={cn(BADGE, 'bg-amber-200 text-amber-950 dark:bg-amber-900/70 dark:text-amber-100')}>
          artykuł wskazany przez kierownika
        </span>
      )}
    </p>
  )
}

export function ArticleLine({
  article,
  className,
}: {
  article: { itm8: string; name: string | null; brand?: string | null; newArticle?: boolean | null }
  className?: string
}) {
  return (
    <div className={cn('min-w-0', className)}>
      <p className="flex items-center gap-1 font-medium">
        <span className="min-w-0 break-words">
          {article.name ?? article.itm8}
          {article.brand && <> - {article.brand}</>}
        </span>
        {!article.newArticle && <ArticleStatsButton article={article} />}
      </p>
      <p className="text-xs text-muted-foreground tabular-nums">
        {article.newArticle ? `Nowy artykuł, EAN ${article.itm8}` : `ITM8 ${article.itm8}`}
      </p>
    </div>
  )
}

type Tone = 'waiting' | 'working' | 'failed' | 'done'

const TONES: Record<Tone, string> = {
  waiting: 'bg-amber-200 text-amber-950 dark:bg-amber-900/70 dark:text-amber-100',
  working: 'bg-sky-200 text-sky-950 dark:bg-sky-900/70 dark:text-sky-100',
  failed: 'bg-red-200 text-red-950 dark:bg-red-900/70 dark:text-red-100',
  done: 'bg-emerald-200 text-emerald-950 dark:bg-emerald-900/70 dark:text-emerald-100',
}

function statusOf(link: ProductCodeLink): { tone: Tone; icon: LucideIcon; label: string } {
  switch (link.status) {
    case 'DONE':
      return {
        tone: 'done',
        icon: CircleCheckIcon,
        label: link.removal ? 'Kod usunięty' : link.confirmed ? 'Kod jest przy artykule' : 'Kod dopięty',
      }
    case 'FAILED':
      return { tone: 'failed', icon: CircleAlertIcon, label: link.removal ? 'Nie usunięto' : 'Nie dopięto' }
    case 'NO_ARTICLE':
      return link.articleQueued && !link.failure
        ? { tone: 'working', icon: LoaderCircleIcon, label: 'Komputer sklepu zakłada artykuł' }
        : { tone: 'failed', icon: PackagePlusIcon, label: 'Artykułu nie ma w Mercalys' }
    default:
      return link.inMacro
        ? { tone: 'working', icon: LoaderCircleIcon, label: `Komputer sklepu ${verb([link])} kod` }
        : { tone: 'waiting', icon: ClockIcon, label: link.removal ? 'Czeka na usunięcie' : 'Czeka na dopięcie' }
  }
}

function LinkStatus({ link }: { link: ProductCodeLink }) {
  const { tone, icon: Icon, label } = statusOf(link)
  return (
    <span
      className={cn(
        'inline-flex items-center gap-1 rounded-full px-2.5 py-1 text-xs font-medium whitespace-nowrap',
        TONES[tone],
      )}
    >
      <Icon aria-hidden className={cn('size-3.5', tone === 'working' && 'animate-spin')} />
      {label}
    </span>
  )
}

/** Stan zlecenia z powodem porażki i tym, co można z nim zrobić. */
function LinkState({
  storeId,
  link,
  actions,
  canEdit,
  className,
}: {
  storeId: string
  link: ProductCodeLink
  actions: ReturnType<typeof useCodeLinkActions>
  canEdit: boolean
  className?: string
}) {
  const [articleOpen, setArticleOpen] = useState(false)
  const { retry, cancel, done } = actions
  const busy = retry.isPending || cancel.isPending || done.isPending
  const needsArticle = !link.removal && link.status === 'NO_ARTICLE' && (!link.articleQueued || link.failure !== null)
  return (
    <div className={cn('grid gap-2', className)}>
      <div className="flex flex-wrap items-center gap-2">
        <LinkStatus link={link} />
        {canEdit && needsArticle && (
          <Button size="sm" onClick={() => setArticleOpen(true)}>
            Załóż artykuł
          </Button>
        )}
        {canEdit && link.status === 'FAILED' && (
          <Button
            size="sm"
            variant="outline"
            loading={retry.isPending}
            disabled={busy}
            onClick={() => retry.mutate(link.id)}
          >
            Ponów
          </Button>
        )}
        {canEdit && (link.status === 'FAILED' || link.status === 'WAITING') && (
          <Button size="sm" variant="ghost" disabled={busy} onClick={() => done.mutate({ id: link.id, value: true })}>
            {link.removal ? 'Usunięte ręcznie' : 'Dopięte ręcznie'}
          </Button>
        )}
        {canEdit && link.status === 'DONE' && !link.confirmed && (
          <Button size="sm" variant="ghost" disabled={busy} onClick={() => done.mutate({ id: link.id, value: false })}>
            Cofnij oznaczenie
          </Button>
        )}
        {canEdit && link.status !== 'DONE' && (
          <Button size="sm" variant="ghost" disabled={busy} onClick={() => cancel.mutate(link)}>
            Anuluj
          </Button>
        )}
      </div>
      {!link.removal && link.status === 'NO_ARTICLE' && !link.failure && !link.articleQueued && (
        <p className="text-sm text-muted-foreground">
          Karta artykułu w Mercalys jest pusta. Załóż artykuł, a komputer sklepu od razu dopnie kod.
        </p>
      )}
      {link.failure && <p className="text-sm text-destructive">{link.failure}</p>}
      {needsArticle && (
        <CodeLinkArticleDialog storeId={storeId} link={link} open={articleOpen} onOpenChange={setArticleOpen} />
      )}
    </div>
  )
}

/** Wszystkie zatwierdzone kody sklepu, najpierw czekające. */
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
  const actions = useCodeLinkActions(storeId)

  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent className="sm:max-w-2xl">
        <DialogHeader>
          <DialogTitle>Zmiany kodów EAN</DialogTitle>
          <DialogDescription>
            Kod dopina albo usuwa w Mercalys komputer sklepu zaraz po zatwierdzeniu. Kod, który przyjdzie z raportem
            multikodów, oznaczy się jako będący przy artykule.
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
              <li key={link.id} className="grid gap-2 py-3">
                <div className="min-w-0">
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
                    {link.priceFactor != null && <span>−{discount(link.priceFactor)}%</span>}
                    {link.salePack != null && link.salePack !== 1 && <span>opakowanie {packLabel(link.salePack)}</span>}
                    {link.noDeposit && <span>bez kaucji</span>}
                  </p>
                  <p className="text-xs text-muted-foreground">
                    {link.createdBy}, {new Date(link.createdAt).toLocaleDateString('pl-PL')}
                  </p>
                </div>
                <LinkState storeId={storeId} link={link} actions={actions} canEdit={canEdit} />
              </li>
            ))}
          </ul>
        )}
      </DialogContent>
    </Dialog>
  )
}
