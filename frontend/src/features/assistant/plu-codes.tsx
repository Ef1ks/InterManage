import { useState } from 'react'
import { useMutation } from '@tanstack/react-query'
import {
  CircleAlertIcon,
  CircleCheckIcon,
  ClockIcon,
  LoaderCircleIcon,
  ScaleIcon,
  TagsIcon,
  type LucideIcon,
} from 'lucide-react'
import { toast } from 'sonner'

import { CopyButton } from '@/components/CopyButton'
import { Button } from '@/components/ui/button'
import { useCan } from '@/features/auth/api'
import { plural } from '@/features/dashboard/plural'
import { ApiError, api, fetchPostedFile, saveBlob } from '@/lib/api'
import { useProtoFolder } from '@/lib/proto-files'
import { ensureFolderAccess, saveToFolder } from '@/lib/saved-folders'
import { cn } from '@/lib/utils'

import { ArticleLine } from './code-links'
import { QuestionPanel } from './question-panel'

/** Zlecenie kodu PLU; kod 24 i PLU zakłada w Mercalys makro na komputerze sklepu. */
export type PluCode = {
  id: string
  itm8: string
  name: string | null
  /** Kod wagi 24 artykułu, na nim jest PLU i cenówka. */
  scaleEan: string
  /** Kod 24 wzięty z wolnych kodów sklepu. */
  newScaleCode: boolean
  /** `LINKING`: najpierw dopinają się wolne kody 24 (też innych artykułów), potem makro zakłada PLU. */
  status: 'LINKING' | 'WAITING' | 'RUNNING' | 'DONE' | 'FAILED' | 'CANCELLED'
  /** Numer PLU odczytany z Mercalys (po `DONE`). */
  pluCode: string | null
  failure: string | null
  withPluCard: boolean
  /** Zmiana samej Karty PLU artykułu, który ma już kod PLU: numer się nie zmienia. */
  textsOnly: boolean
  /** Samo usunięcie kodu PLU, bez nowego. */
  removePlu: boolean
  computer: string | null
  queuePosition: number | null
  createdAt: string
}

/** Propozycja pod odpowiedzią asystenta; teksty z etykiety ze zdjęcia albo od osoby, puste = pole Karty PLU bez zmian. */
export type PluProposal = {
  id: string
  itm8: string
  name: string | null
  brand: string | null
  /** Kod 24, który artykuł już ma; pusty = dostanie wolny kod 24. */
  scaleEan: string | null
  composition: string | null
  producer: string | null
  storage: string | null
  shelfLifeDays: number | null
  request: PluCode | null
  /** Numer PLU do usunięcia i założenia od nowa; pusty = zwykłe założenie. */
  replacedPlu: string | null
  /** Sekcja wagi: ciasta 2, reszta 1. */
  section: string | null
  /** Numer PLU, którego Kartę PLU zmieniają same teksty; pusty = zakładanie kodu. */
  editedPlu?: string | null
  /** Pola Karty PLU do wyczyszczenia. */
  clear?: PluCardField[]
  /** Numer PLU, który zostanie tylko usunięty. */
  removedPlu?: string | null
}

type PluCardField = 'COMPOSITION' | 'PRODUCER' | 'STORAGE' | 'SHELF_LIFE'

const path = (storeId: string) => `/stores/${storeId}/plu-codes`

const codeCount = (count: number) => `${count} ${plural(count, 'kod', 'kody', 'kodów')} PLU`

const showError = (error: Error) =>
  toast.error(error instanceof ApiError ? error.message : 'Nie udało się zapisać zmiany')

function usePluCodeActions(storeId: string) {
  // Wszystkie artykuły jednym żądaniem: serwer robi je jednym makrem i dopiero na końcu wysyła ceny na kasy.
  const create = useMutation({
    mutationFn: (proposals: PluProposal[]) =>
      api<PluCode[]>(`${path(storeId)}/batch`, {
        method: 'POST',
        json: {
          items: proposals.map((proposal) => ({
            proposalId: proposal.id,
            itm8: proposal.itm8,
            composition: proposal.composition,
            producer: proposal.producer,
            storage: proposal.storage,
            shelfLifeDays: proposal.shelfLifeDays,
            replace: !!proposal.replacedPlu,
            remove: !!proposal.removedPlu,
            clear: proposal.clear ?? [],
          })),
        },
      }),
    onError: showError,
  })
  const retry = useMutation({
    mutationFn: (ids: string[]) => api<PluCode[]>(`${path(storeId)}/retry`, { method: 'POST', json: { ids } }),
    onError: showError,
  })
  const restore = useMutation({
    mutationFn: (id: string) => api<PluCode>(`${path(storeId)}/${id}/restore`, { method: 'POST' }),
    onError: showError,
  })
  const cancel = useMutation({
    mutationFn: (id: string) => api<PluCode>(`${path(storeId)}/${id}/cancel`, { method: 'POST' }),
    onSuccess: (request) =>
      toast.success(CANCELLED[mode(request)], {
        description: request.name ?? undefined,
        action: { label: 'Przywróć', onClick: () => restore.mutate(request.id) },
      }),
    onError: showError,
  })
  return { create, retry, restore, cancel }
}

/** Zatwierdzone kody PLU w rozmowie ze stanem i numerem; pytanie o niezatwierdzone jest nad polem tekstu. */
export function PluTiles({ storeId, proposals }: { storeId: string; proposals: PluProposal[] }) {
  const ordered = proposals.flatMap(({ request }) => (request ? [request] : []))
  return (
    <>
      {proposals.map((proposal) =>
        proposal.request ? (
          <PluTile key={proposal.id} storeId={storeId} proposal={proposal} request={proposal.request} />
        ) : null,
      )}
      {ordered.length > 1 && <PluGroupActions storeId={storeId} requests={ordered} />}
    </>
  )
}

type Mode = 'create' | 'texts' | 'remove'

const mode = ({ textsOnly, removePlu }: PluCode): Mode => (removePlu ? 'remove' : textsOnly ? 'texts' : 'create')

const CANCELLED: Record<Mode, string> = {
  create: 'Anulowano zakładanie kodu PLU',
  texts: 'Anulowano zmianę Karty PLU',
  remove: 'Anulowano usunięcie kodu PLU',
}
const DONE: Record<Mode, string> = {
  create: 'Kod PLU założony',
  texts: 'Karta PLU zmieniona',
  remove: 'Kod PLU usunięty',
}
const FAILED: Record<Mode, string> = { create: 'Nie założono', texts: 'Nie zmieniono', remove: 'Nie usunięto' }
const RUNNING: Record<Mode, string> = {
  create: 'Komputer sklepu zakłada kod PLU',
  texts: 'Komputer sklepu zmienia Kartę PLU',
  remove: 'Komputer sklepu usuwa kod PLU',
}

const TILE = 'rounded-lg bg-chat-in p-4 shadow-xs'

function ScaleLine({ ean, newCode }: { ean: string | null; newCode?: boolean }) {
  return (
    <p className="flex flex-wrap items-center gap-x-2 gap-y-1 text-sm tabular-nums">
      <ScaleIcon aria-hidden className="size-4 shrink-0 text-muted-foreground" />
      {ean ?? 'Wolny kod 24 wybierze program'}
      {newCode && (
        <span className="rounded-full bg-violet-200 px-2 py-0.5 text-xs font-medium text-violet-950 dark:bg-violet-900/70 dark:text-violet-100">
          nowy kod 24
        </span>
      )}
    </p>
  )
}

/**
 * „Założyć kod PLU?” nad polem tekstu, wszystkie artykuły odpowiedzi jednym „Tak”: komputer sklepu dopina im wolne kody
 * 24 (gdy ich nie mają), zakłada PLU po kolei, wpisuje teksty z etykiet i na końcu raz wysyła ceny na kasy. Zatwierdza
 * edycja Wprowadzania danych.
 */
export function PluQuestion({
  storeId,
  proposals,
  onDecline,
}: {
  storeId: string
  proposals: PluProposal[]
  onDecline: () => void
}) {
  const canEdit = useCan('DATA_ENTRY', 'EDIT')
  const { create } = usePluCodeActions(storeId)
  const many = proposals.length > 1
  const freeCode = proposals.some((proposal) => !proposal.scaleEan)
  const onlyReplaced = proposals.every((proposal) => proposal.replacedPlu)
  const onlyEdited = proposals.every((proposal) => proposal.editedPlu)
  const onlyRemoved = proposals.every((proposal) => proposal.removedPlu)
  return (
    <QuestionPanel
      title={
        onlyRemoved
          ? `Usunąć ${many ? codeCount(proposals.length) : `kod PLU ${proposals[0].removedPlu}`}?`
          : onlyEdited
            ? many
              ? `Zmienić Karty PLU (${proposals.length})?`
              : `Zmienić Kartę PLU ${proposals[0].editedPlu}?`
            : onlyReplaced
              ? `Usunąć ${many ? codeCount(proposals.length) : 'kod PLU'} i założyć od nowa?`
              : many
                ? `Założyć ${codeCount(proposals.length)}?`
                : 'Założyć kod PLU?'
      }
      onDecline={onDecline}
      actions={
        canEdit && (
          <Button
            variant={onlyRemoved ? 'destructive' : 'default'}
            loading={create.isPending}
            onClick={() => create.mutate(proposals)}
          >
            {onlyRemoved
              ? many
                ? 'Tak, usuń wszystkie'
                : 'Tak, usuń'
              : onlyEdited
                ? many
                  ? 'Tak, zmień wszystkie'
                  : 'Tak, zmień'
                : onlyReplaced
                  ? 'Tak, usuń i załóż'
                  : many
                    ? 'Tak, załóż wszystkie'
                    : 'Tak, załóż'}
          </Button>
        )
      }
      note={
        !canEdit
          ? `${onlyEdited ? 'Kartę PLU zmienia' : `${many ? 'Kody' : 'Kod'} PLU ${onlyRemoved ? 'usuwa' : 'zakłada'}`} osoba z edycją Wprowadzania danych.`
          : onlyRemoved
            ? 'Komputer sklepu usunie kod PLU w Mercalys i wyśle zmiany na kasy. Artykuł i kod 24 zostają, ale waga nie wydrukuje jego etykiety, dopóki nie dostanie nowego kodu PLU.'
            : onlyEdited
              ? 'Komputer sklepu zmieni w Mercalys tylko pokazane pola, reszta Karty PLU i numer PLU zostają. Na końcu wydrukuje oczekujące etykiety i wyśle ceny na kasy, więc waga dostanie nowe teksty.'
              : onlyReplaced
                ? 'Komputer sklepu odczyta skład, usunie stary kod PLU, założy nowy z tym samym składem, wydrukuje oczekujące etykiety i wyśle ceny na kasy. Numer może być inny, więc wymień cenówkę.'
                : many
                  ? `Komputer sklepu ${freeCode ? 'dopnie wolne kody 24, ' : ''}założy kody PLU po kolei, ustawi sprzedaż na kilogramy, a na końcu raz wydrukuje oczekujące etykiety i wyśle ceny na kasy.`
                  : `Komputer sklepu ${freeCode ? 'dopnie artykułowi wolny kod 24, ' : ''}założy kod PLU w Mercalys, ustawi sprzedaż na kilogramy, wydrukuje oczekujące etykiety i wyśle ceny na kasy.`
      }
    >
      <div className={cn(many && 'divide-y rounded-lg border bg-background dark:bg-input/20')}>
        {proposals.map((proposal) => (
          <div key={proposal.id} className={cn(many && 'px-3 py-2.5')}>
            <ScaleLine ean={proposal.scaleEan} />
            <ArticleLine article={proposal} className="mt-2" />
            <p className="mt-1 text-sm">
              {proposal.removedPlu
                ? `PLU ${proposal.removedPlu} zostanie usunięte, bez nowego`
                : proposal.editedPlu
                  ? `Zmiana Karty PLU ${proposal.editedPlu}, numer zostaje`
                  : proposal.section && `Sekcja wagi ${proposal.section}`}
              {proposal.replacedPlu && (
                <strong className="font-semibold text-amber-900 dark:text-amber-200">
                  {proposal.section && ' · '}PLU {proposal.replacedPlu} zostanie usunięte
                </strong>
              )}
            </p>
            <LabelTexts proposal={proposal} />
          </div>
        ))}
      </div>
    </QuestionPanel>
  )
}

/** „Utworzyć cenówki?” po założeniu kodów PLU z jednej odpowiedzi. */
export function LabelsQuestion({
  storeId,
  requests,
  onDecline,
  onCreated,
}: {
  storeId: string
  requests: PluCode[]
  onDecline: () => void
  onCreated: () => void
}) {
  const { saving, create } = useCreateLabels(storeId)
  const many = requests.length > 1
  return (
    <QuestionPanel
      title={many ? `Kody PLU założone. Utworzyć cenówki (${requests.length})?` : 'Kod PLU założony. Utworzyć cenówkę?'}
      onDecline={onDecline}
      actions={
        <Button
          loading={saving}
          onClick={() => void create(requests).then((created) => (created ? onCreated() : undefined))}
        >
          <TagsIcon data-icon="inline-start" />
          Tak, utwórz
        </Button>
      }
    >
      <ul className="grid gap-1 text-sm">
        {requests.map((request) => (
          <li key={request.id} className="flex flex-wrap justify-between gap-x-4">
            <span className="min-w-0 break-words">{request.name ?? request.itm8}</span>
            <span className="tabular-nums">
              {request.pluCode ? (
                <>
                  PLU <strong className="font-semibold">{request.pluCode}</strong>
                </>
              ) : (
                request.scaleEan
              )}
            </span>
          </li>
        ))}
      </ul>
    </QuestionPanel>
  )
}

function PluTile({ storeId, proposal, request }: { storeId: string; proposal: PluProposal; request: PluCode }) {
  const canEdit = useCan('DATA_ENTRY', 'EDIT')
  const actions = usePluCodeActions(storeId)
  return (
    <section aria-label={`Kod PLU: ${proposal.name ?? proposal.itm8}`} className={TILE}>
      <ScaleLine ean={request.scaleEan} newCode={request.newScaleCode} />
      <ArticleLine article={proposal} className="mt-2" />
      <LabelTexts proposal={proposal} />
      <PluState storeId={storeId} request={request} actions={actions} canEdit={canEdit} />
    </section>
  )
}

/** Przy kilku artykułach: ponowienie wszystkich nieudanych jednym makrem i wszystkie cenówki w jednym pliku. */
function PluGroupActions({ storeId, requests }: { storeId: string; requests: PluCode[] }) {
  const canEdit = useCan('DATA_ENTRY', 'EDIT')
  const { retry } = usePluCodeActions(storeId)
  const labels = useCreateLabels(storeId)
  const failed = requests.filter((request) => request.status === 'FAILED')
  const done = requests.filter((request) => request.status === 'DONE' && mode(request) === 'create')
  const canRetry = canEdit && failed.length > 1
  if (!canRetry && done.length < 2) return null
  return (
    <div className="flex flex-wrap items-center gap-2">
      {canRetry && (
        <Button
          variant="outline"
          loading={retry.isPending}
          onClick={() => retry.mutate(failed.map((request) => request.id))}
        >
          Ponów wszystkie ({failed.length})
        </Button>
      )}
      {done.length > 1 && (
        <Button variant="outline" loading={labels.saving} onClick={() => void labels.create(done)}>
          <TagsIcon data-icon="inline-start" />
          Utwórz cenówki ({done.length})
        </Button>
      )}
    </div>
  )
}

/** Teksty, które trafią na Kartę PLU: osoba sprawdza je przed zatwierdzeniem. */
function LabelTexts({ proposal }: { proposal: PluProposal }) {
  if (proposal.removedPlu) return null
  const cleared = (field: PluCardField) => (proposal.clear?.includes(field) ? 'zostanie wyczyszczone' : null)
  const texts = [
    { label: 'Skład', value: proposal.composition ?? cleared('COMPOSITION') },
    { label: 'Producent', value: proposal.producer ?? cleared('PRODUCER') },
    { label: 'Przechowywanie', value: proposal.storage ?? cleared('STORAGE') },
    {
      label: 'Termin spożycia',
      value: proposal.shelfLifeDays ? `${proposal.shelfLifeDays} dni` : cleared('SHELF_LIFE'),
    },
  ].filter((text) => text.value)
  if (texts.length === 0) {
    return (
      <p className="mt-2 text-sm text-muted-foreground">
        Bez składu. Wyślij zdjęcie etykiety razem z prośbą o kod PLU, a skład też się wpisze.
      </p>
    )
  }
  return (
    <dl className="mt-3 grid gap-1.5 text-sm">
      {texts.map(({ label, value }) => (
        <div key={label}>
          <dt className="text-xs text-muted-foreground">{label}</dt>
          <dd className="break-words">{value}</dd>
        </div>
      ))}
    </dl>
  )
}

type Tone = 'waiting' | 'working' | 'failed' | 'done'

const TONES: Record<Tone, string> = {
  waiting: 'bg-amber-200 text-amber-950 dark:bg-amber-900/70 dark:text-amber-100',
  working: 'bg-sky-200 text-sky-950 dark:bg-sky-900/70 dark:text-sky-100',
  failed: 'bg-red-200 text-red-950 dark:bg-red-900/70 dark:text-red-100',
  done: 'bg-emerald-200 text-emerald-950 dark:bg-emerald-900/70 dark:text-emerald-100',
}

function statusOf(request: PluCode): {
  tone: Tone
  icon: LucideIcon
  label: string
} {
  const { status, queuePosition, newScaleCode } = request
  switch (status) {
    case 'DONE':
      return { tone: 'done', icon: CircleCheckIcon, label: DONE[mode(request)] }
    case 'FAILED':
      return { tone: 'failed', icon: CircleAlertIcon, label: FAILED[mode(request)] }
    case 'CANCELLED':
      return { tone: 'waiting', icon: CircleAlertIcon, label: 'Anulowane' }
    case 'LINKING':
      return {
        tone: 'working',
        icon: LoaderCircleIcon,
        label: newScaleCode ? 'Komputer sklepu dopina kod 24' : 'Czeka na kody 24 pozostałych artykułów',
      }
    case 'RUNNING':
      return {
        tone: 'working',
        icon: LoaderCircleIcon,
        label: RUNNING[mode(request)],
      }
    default:
      return {
        tone: 'waiting',
        icon: ClockIcon,
        label:
          queuePosition && queuePosition > 1 ? `Czeka na komputer (${queuePosition}. w kolejce)` : 'Czeka na komputer',
      }
  }
}

function PluState({
  storeId,
  request,
  actions,
  canEdit,
}: {
  storeId: string
  request: PluCode
  actions: ReturnType<typeof usePluCodeActions>
  canEdit: boolean
}) {
  const { retry, restore, cancel } = actions
  const busy = retry.isPending || restore.isPending || cancel.isPending
  const { tone, icon: Icon, label } = statusOf(request)
  const { status } = request
  return (
    <div className="mt-3 grid gap-2">
      <div className="flex flex-wrap items-center gap-2">
        <span
          role="status"
          className={cn(
            'inline-flex items-center gap-1 rounded-full px-2.5 py-1 text-xs font-medium whitespace-nowrap',
            TONES[tone],
          )}
        >
          <Icon aria-hidden className={cn('size-3.5', tone === 'working' && 'animate-spin')} />
          {label}
        </span>
        {canEdit && status === 'FAILED' && (
          <Button
            size="sm"
            variant="outline"
            loading={retry.isPending}
            disabled={busy}
            onClick={() => retry.mutate([request.id])}
          >
            Ponów
          </Button>
        )}
        {canEdit && (status === 'FAILED' || status === 'WAITING' || status === 'LINKING') && (
          <Button size="sm" variant="ghost" disabled={busy} onClick={() => cancel.mutate(request.id)}>
            Anuluj
          </Button>
        )}
        {canEdit && status === 'CANCELLED' && (
          <Button
            size="sm"
            variant="outline"
            loading={restore.isPending}
            disabled={busy}
            onClick={() => restore.mutate(request.id)}
          >
            Przywróć
          </Button>
        )}
      </div>
      {status === 'FAILED' && request.failure && <p className="text-sm text-destructive">{request.failure}</p>}
      {status === 'DONE' && <PluDone storeId={storeId} request={request} />}
    </div>
  )
}

/** Cenówki z kodami 24 w jednym pliku, zapisane w folderze protokołów albo pobrane. */
function useCreateLabels(storeId: string) {
  const folder = useProtoFolder(storeId)
  const [saving, setSaving] = useState(false)
  const [created, setCreated] = useState(false)

  const create = async (requests: PluCode[]) => {
    setSaving(true)
    try {
      // Zgoda na zapis w folderze tylko zaraz po kliknięciu, zanim cokolwiek pójdzie do serwera.
      const folderReady = await ensureFolderAccess(folder.key)
      const { fileName, blob } = await fetchPostedFile(
        `/stores/${storeId}/data-entry/export/labels`,
        { lines: requests.map((request) => ({ ean: request.scaleEan, count: 1 })), format: null },
        'ETIQUETTE.traite0',
      )
      if (folderReady) await saveToFolder(folder.key, fileName, blob)
      else saveBlob(blob, fileName)
      setCreated(true)
      const many = requests.length > 1
      toast.success(many ? `Utworzono cenówki (${requests.length})` : 'Utworzono cenówkę', {
        description: folderReady
          ? many
            ? undefined
            : requests[0].name
          : `${many ? 'Pobrane' : 'Pobrana'}: folder protokołów nie jest wybrany w tej przeglądarce`,
      })
      return true
    } catch (error) {
      toast.error(error instanceof ApiError ? error.message : 'Nie udało się utworzyć cenówek')
      return false
    } finally {
      setSaving(false)
    }
  }
  return { saving, created, create }
}

/** Numer PLU i cenówka z kodem 24; pytanie o nią jest też nad polem tekstu. Po zmianie Karty PLU sam numer. */
function PluDone({ storeId, request }: { storeId: string; request: PluCode }) {
  const { saving, created, create } = useCreateLabels(storeId)
  if (request.removePlu) return null
  if (request.textsOnly) {
    return request.pluCode ? (
      <p className="flex items-center gap-1.5">
        Kod PLU <strong className="text-lg font-semibold tabular-nums">{request.pluCode}</strong> bez zmian
        <CopyButton value={request.pluCode} label="Kopiuj kod PLU" />
      </p>
    ) : null
  }

  return (
    <div className="grid gap-3">
      <p className="flex items-center gap-1.5">
        {request.pluCode ? (
          <>
            Kod PLU <strong className="text-lg font-semibold tabular-nums">{request.pluCode}</strong>
            <CopyButton value={request.pluCode} label="Kopiuj kod PLU" />
          </>
        ) : (
          'Numeru PLU nie udało się odczytać, sprawdź go na karcie artykułu w Mercalys.'
        )}
      </p>
      <Button
        variant="outline"
        size="sm"
        className="justify-self-start"
        loading={saving}
        onClick={() => void create([request])}
      >
        <TagsIcon data-icon="inline-start" />
        {created ? 'Utwórz cenówkę jeszcze raz' : 'Utwórz cenówkę'}
      </Button>
    </div>
  )
}
