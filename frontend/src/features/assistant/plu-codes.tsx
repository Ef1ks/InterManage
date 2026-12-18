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
import { ApiError, api, fetchPostedFile, saveBlob } from '@/lib/api'
import { useProtoFolder } from '@/lib/proto-files'
import { ensureFolderAccess, saveToFolder } from '@/lib/saved-folders'
import { cn } from '@/lib/utils'

import { ArticleLine } from './code-links'

/** Zlecenie kodu PLU; kod 24 i PLU zakłada w Mercalys makro na komputerze sklepu. */
export type PluCode = {
  id: string
  itm8: string
  name: string | null
  /** Kod wagi 24 artykułu, na nim jest PLU i cenówka. */
  scaleEan: string
  /** Kod 24 wzięty z wolnych kodów sklepu. */
  newScaleCode: boolean
  /** `LINKING`: najpierw dopina się wolny kod 24, potem makro zakłada PLU (`WAITING`, `RUNNING`). */
  status: 'LINKING' | 'WAITING' | 'RUNNING' | 'DONE' | 'FAILED' | 'CANCELLED'
  /** Numer PLU odczytany z Mercalys (po `DONE`). */
  pluCode: string | null
  failure: string | null
  withPluCard: boolean
  computer: string | null
  queuePosition: number | null
  createdAt: string
}

/** Propozycja pod odpowiedzią asystenta; teksty są z etykiety ze zdjęcia, puste = Karta PLU bez zmian. */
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
}

const path = (storeId: string) => `/stores/${storeId}/plu-codes`

const showError = (error: Error) =>
  toast.error(error instanceof ApiError ? error.message : 'Nie udało się zapisać zmiany')

function usePluCodeActions(storeId: string) {
  const create = useMutation({
    mutationFn: ({ id, itm8, composition, producer, storage, shelfLifeDays }: PluProposal) =>
      api<PluCode>(path(storeId), {
        method: 'POST',
        json: { proposalId: id, itm8, composition, producer, storage, shelfLifeDays },
      }),
    onError: showError,
  })
  const retry = useMutation({
    mutationFn: (id: string) => api<PluCode>(`${path(storeId)}/${id}/retry`, { method: 'POST' }),
    onError: showError,
  })
  const restore = useMutation({
    mutationFn: (id: string) => api<PluCode>(`${path(storeId)}/${id}/restore`, { method: 'POST' }),
    onError: showError,
  })
  const cancel = useMutation({
    mutationFn: (id: string) => api<PluCode>(`${path(storeId)}/${id}/cancel`, { method: 'POST' }),
    onSuccess: (request) =>
      toast.success('Anulowano zakładanie kodu PLU', {
        description: request.name ?? undefined,
        action: { label: 'Przywróć', onClick: () => restore.mutate(request.id) },
      }),
    onError: showError,
  })
  return { create, retry, restore, cancel }
}

/**
 * „Założyć kod PLU?” pod odpowiedzią asystenta: po „Tak, załóż” komputer sklepu dopina wolny kod 24 (gdy artykuł go nie
 * ma), zakłada PLU i wpisuje teksty z etykiety. Gotowy kafelek pokazuje numer PLU i pyta o cenówkę. Zatwierdza edycja
 * Wprowadzania danych, reszta widzi pytanie i stan.
 */
export function PluProposals({ storeId, proposals }: { storeId: string; proposals: PluProposal[] }) {
  return proposals.map((proposal) => <PluTile key={proposal.id} storeId={storeId} proposal={proposal} />)
}

function PluTile({ storeId, proposal }: { storeId: string; proposal: PluProposal }) {
  const canEdit = useCan('DATA_ENTRY', 'EDIT')
  const actions = usePluCodeActions(storeId)
  const { request } = proposal
  const scaleEan = request?.scaleEan ?? proposal.scaleEan
  return (
    <section
      aria-label={`Kod PLU: ${proposal.name ?? proposal.itm8}`}
      className="rounded-xl border bg-background p-4 dark:bg-input/20"
    >
      {!request && <h3 className="mb-1 font-medium text-pretty">Założyć kod PLU?</h3>}
      <p className="flex flex-wrap items-center gap-x-2 gap-y-1 text-sm tabular-nums">
        <ScaleIcon aria-hidden className="size-4 shrink-0 text-muted-foreground" />
        {scaleEan ?? 'Wolny kod 24 wybierze program'}
        {request?.newScaleCode && (
          <span className="rounded-full bg-violet-200 px-2 py-0.5 text-xs font-medium text-violet-950 dark:bg-violet-900/70 dark:text-violet-100">
            nowy kod 24
          </span>
        )}
      </p>
      <ArticleLine article={proposal} className="mt-2" />
      <LabelTexts proposal={proposal} />
      {request ? (
        <PluState storeId={storeId} request={request} actions={actions} canEdit={canEdit} />
      ) : (
        <div className="mt-4 flex flex-wrap items-center gap-x-4 gap-y-2">
          {canEdit ? (
            <Button loading={actions.create.isPending} onClick={() => actions.create.mutate(proposal)}>
              Tak, załóż
            </Button>
          ) : (
            <p className="text-sm text-muted-foreground">Kod PLU zakłada osoba z edycją Wprowadzania danych.</p>
          )}
          <p className="max-w-md text-xs text-muted-foreground">
            {proposal.scaleEan
              ? 'Komputer sklepu założy kod PLU w Mercalys i ustawi sprzedaż na kilogramy.'
              : 'Komputer sklepu dopnie artykułowi wolny kod 24, założy na nim kod PLU i ustawi sprzedaż na kilogramy.'}
          </p>
        </div>
      )}
    </section>
  )
}

/** Teksty z etykiety, które trafią na Kartę PLU: osoba sprawdza je przed zatwierdzeniem. */
function LabelTexts({ proposal }: { proposal: PluProposal }) {
  const texts = [
    { label: 'Skład', value: proposal.composition },
    { label: 'Producent', value: proposal.producer },
    { label: 'Przechowywanie', value: proposal.storage },
    { label: 'Termin spożycia', value: proposal.shelfLifeDays ? `${proposal.shelfLifeDays} dni` : null },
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

function statusOf({ status, queuePosition }: PluCode): { tone: Tone; icon: LucideIcon; label: string } {
  switch (status) {
    case 'DONE':
      return { tone: 'done', icon: CircleCheckIcon, label: 'Kod PLU założony' }
    case 'FAILED':
      return { tone: 'failed', icon: CircleAlertIcon, label: 'Nie założono' }
    case 'CANCELLED':
      return { tone: 'waiting', icon: CircleAlertIcon, label: 'Anulowane' }
    case 'LINKING':
      return { tone: 'working', icon: LoaderCircleIcon, label: 'Komputer sklepu dopina kod 24' }
    case 'RUNNING':
      return { tone: 'working', icon: LoaderCircleIcon, label: 'Komputer sklepu zakłada kod PLU' }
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
            onClick={() => retry.mutate(request.id)}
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

/** Numer PLU i pytanie o cenówkę z kodem 24. */
function PluDone({ storeId, request }: { storeId: string; request: PluCode }) {
  const folder = useProtoFolder(storeId)
  const [saving, setSaving] = useState(false)
  const [created, setCreated] = useState(false)

  const createLabels = async () => {
    setSaving(true)
    try {
      // Zgoda na zapis w folderze tylko zaraz po kliknięciu, zanim cokolwiek pójdzie do serwera.
      const folderReady = await ensureFolderAccess(folder.key)
      const { fileName, blob } = await fetchPostedFile(
        `/stores/${storeId}/data-entry/export/labels`,
        { lines: [{ ean: request.scaleEan, count: 1 }], format: null },
        'ETIQUETTE.traite0',
      )
      if (folderReady) await saveToFolder(folder.key, fileName, blob)
      else saveBlob(blob, fileName)
      setCreated(true)
      toast.success('Utworzono cenówkę', {
        description: folderReady ? request.name : 'Pobrana: folder protokołów nie jest wybrany w tej przeglądarce',
      })
    } catch (error) {
      toast.error(error instanceof ApiError ? error.message : 'Nie udało się utworzyć cenówki')
    } finally {
      setSaving(false)
    }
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
      <div className="flex flex-wrap items-center gap-x-4 gap-y-2">
        <p className="text-sm">{created ? 'Cenówka utworzona.' : 'Utworzyć cenówkę z tym kodem?'}</p>
        <Button variant={created ? 'outline' : 'default'} loading={saving} onClick={() => void createLabels()}>
          <TagsIcon data-icon="inline-start" />
          {created ? 'Utwórz jeszcze raz' : 'Utwórz cenówki'}
        </Button>
      </div>
    </div>
  )
}
