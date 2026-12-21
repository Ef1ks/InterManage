import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'

import { api, ApiError } from '@/lib/api'
import { isLiveConnected } from '@/lib/live-events'
import { BACKGROUND, BACKGROUND_STALE, minutes } from '@/lib/poll'
import type { AgentActivity, AgentComputer, AgentMacroJob, PendingLabelsStatus } from '@/lib/types'

/*
 * Makra Mercalys na wolnym komputerze sklepu (agent sklepu), także z innego miasta: serwer składa makro i wybiera
 * komputer, agent odlicza z „Anuluj”, a przeglądarka tylko pyta o stan zlecenia.
 */

const path = (storeId: string) => `/stores/${storeId}/agent-macros`

const POLL_MS = 1500
/** W kolejce zlecenie czeka zwykle minuty, więc pytamy rzadziej. */
const QUEUED_POLL_MS = 5000
/** Przy braku odpowiedzi serwera (wdrożenie, restart, brak internetu) pytamy dalej, coraz rzadziej. */
const OFFLINE_POLL_MS = 10_000

/** Komputery sklepu z agentem i powód, dla którego komputer nie może teraz wykonać makra. */
export function useAgentComputers(storeId: string, enabled: boolean) {
  return useQuery({
    queryKey: ['stores', storeId, 'agent-macros', 'computers'],
    queryFn: () => api<AgentComputer[]>(`${path(storeId)}/computers`),
    enabled,
    refetchInterval: 10_000,
  })
}

/**
 * Aktualizacja danych z Mercalys: wszystkie raporty z makra, tylko te, których sklep dziś nie wgrał, albo wybrane
 * w oknie (`kinds`).
 */
export type DataUpdateMode = 'ALL' | 'MISSING' | 'SELECTED'

/**
 * Aktualizacja danych jako zwykłe makro na komputerze sklepu (bez nowego agenta): serwer składa to samo makro co
 * „Zaktualizuj wszystkie pliki”, a zapisane raporty agent wgrywa z pilnowanych folderów.
 */
/** `jobId` (tylko MISSING): nieudana aktualizacja do dokończenia, jej raporty niewgrane od zlecenia. */
export function requestDataUpdate(
  storeId: string,
  mode: DataUpdateMode,
  kinds?: string[],
  agentId?: string,
  jobId?: string,
) {
  return api<AgentMacroJob>(`${path(storeId)}/data-update`, { method: 'POST', json: { mode, kinds, agentId, jobId } })
}

export type MacroRequest =
  | { macro: 'itm8-collect'; deliveryId: string; agentId?: string }
  | { macro: 'itm8-apply'; deliveryId: string; codes: string[]; agentId?: string }
  | { macro: 'mea-codes'; codes: string[]; agentId?: string }
  | { macro: 'cad-priorities'; items: { itm8: string; topItm8: string }[]; agentId?: string }
  | { macro: 'plu-priorities'; itm8s: string[]; agentId?: string }
  | {
      macro: 'plu-codes'
      items: { ean: string; deposit: number | null }[]
      section: '1' | '2'
      labelFormat: string
      pluType: '1' | '2'
      shelfLifeDays: number | null
      agentId?: string
    }
  | { macro: 'deposits'; items: { ean: string; deposit: number }[]; agentId?: string }
  /** Przeniesienie stanów: ilość na minusie schodzi ze stanu, na plusie na niego wchodzi. */
  | { macro: 'stock-transfer'; items: { ean: string; quantity: number }[]; agentId?: string }
  /** Pliki .PRO już zapisane w folderze sklepu: makro wczytuje je w Mercalys z podanych ścieżek. */
  | {
      macro: 'pro-import'
      files: { code: string; name: string; dateFrom: string; dateTo: string; path: string }[]
      agentId?: string
    }
  /** Promocje z Ustaw promocje: makro z serwera, na końcu oczekujące etykiety i ceny na kasy. */
  | {
      macro: 'promo-entry'
      code: string
      start: string
      items: { ean: string; price: number; dateTo: string; vatCode: string | null }[]
      agentId?: string
    }
  | { macro: 'base-receive' | 'base-close'; deliveryId: string; agentId?: string }
  /** Zamknięcia zatwierdzone na stronie: odtwarzacz na komputerze sklepu już o nie nie pyta. */
  | { macro: 'invoice-close'; ids: string[]; print: boolean; confirmed: true; agentId?: string }
  /** Korekta bonu bez pytania przed „Zakończ”: zatwierdzona na stronie, wydruk wybrany przed zleceniem. */
  | {
      macro: 'correction'
      invoiceId: string | null
      protocolType: '7' | '8' | '9' | '10'
      /** Dostawca protokołu typu 10 (zwrot z bonu starszego niż półtora roku). */
      supplierCode?: string | null
      print: boolean
      confirmed: true
      items: { bonNumber: string; code: string; quantity: number; price: number; waitForPrice: boolean }[]
      agentId?: string
    }
  /** Protokół z pliku zapisanego przed chwilą w folderze protokołów; `copies` 0 = bez wydruku. */
  | { macro: 'protocol'; fileName: string; copies: number; agentId?: string }

/** Jeszcze się nie skończyło: czeka w kolejce, odlicza albo działa na komputerze. */
export const isActive = (job: AgentMacroJob) =>
  job.status === 'QUEUED' || job.status === 'OFFERED' || job.status === 'RUNNING'

/** Na komputerze: odliczanie albo wykonanie (w sklepie najwyżej jedno naraz). */
export const onComputer = (job: AgentMacroJob) => job.status === 'OFFERED' || job.status === 'RUNNING'

/** Tyle po końcu makra jego wynik pokazuje jeszcze okno, z którego je zlecono, także po odświeżeniu strony. */
const FRESH_MS = 30 * 60_000

/** `fresh`: trwa albo skończyło się niedawno. */
export type RecentMacro = AgentMacroJob & { fresh: boolean }

/** Makra i aktualizacja danych sklepu z serwera, więc odświeżenie strony ich nie gubi. */
export function useAgentActivity(storeId: string | undefined, enabled = true) {
  return useQuery({
    queryKey: ['stores', storeId, 'agent-macros', 'recent'],
    queryFn: async () => {
      const activity = await api<AgentActivity>(`${path(storeId ?? '')}/recent`)
      const since = Date.now() - FRESH_MS
      return {
        update: activity.update,
        waitingFiles: activity.waitingFiles ?? null,
        supplierOrigin: activity.supplierOrigin ?? null,
        jobs: activity.jobs.map((job): RecentMacro => ({
          ...job,
          fresh: isActive(job) || (job.finishedAt !== null && new Date(job.finishedAt).getTime() > since),
        })),
      }
    },
    enabled: enabled && !!storeId,
    // Zmiany przychodzą na żywo (`agent-macro`, koniec aktualizacji danych); odpytywanie łapie zgubioną wiadomość
    // i kroki aktualizacji danych. Przy działającym strumieniu rzadziej.
    refetchInterval: (query) => {
      const live = isLiveConnected()
      const data = query.state.data
      if (data?.update || data?.jobs.some((job) => onComputer(job))) return live ? 15_000 : 5_000
      if (data?.waitingFiles || data?.jobs.some((job) => isActive(job))) return live ? 60_000 : 15_000
      return live ? minutes(15) : 60_000
    },
    staleTime: BACKGROUND_STALE,
    meta: BACKGROUND,
  })
}

/**
 * Zleca makro i czeka na jego koniec; `onUpdate` dostaje każdy stan (kolejka, komputer, odliczanie, w toku, wynik).
 * Zlecenie leży w bazie, więc brak odpowiedzi serwera (restart, wdrożenie) nie kończy czekania: pytamy dalej, aż
 * serwer wróci; przerywa tylko odmowa serwera (np. makro usunięte).
 */
export async function runMacro(
  storeId: string,
  { macro, ...body }: MacroRequest,
  onUpdate: (job: AgentMacroJob) => void,
): Promise<AgentMacroJob> {
  const job = await api<AgentMacroJob>(`${path(storeId)}/${macro}`, { method: 'POST', json: body })
  return followMacro(storeId, job, onUpdate)
}

/** Czeka na koniec zlecenia, które już jest na serwerze (np. wznowionego), z każdym stanem w `onUpdate`. */
export async function followMacro(
  storeId: string,
  started: AgentMacroJob,
  onUpdate: (job: AgentMacroJob) => void,
): Promise<AgentMacroJob> {
  let job = started
  onUpdate(job)
  let offline = false
  while (isActive(job)) {
    const delay = offline ? OFFLINE_POLL_MS : job.status === 'QUEUED' ? QUEUED_POLL_MS : POLL_MS
    await new Promise((resolve) => setTimeout(resolve, delay))
    try {
      job = await api<AgentMacroJob>(`${path(storeId)}/${job.id}`)
      offline = false
      onUpdate(job)
    } catch (error) {
      const permanent = error instanceof ApiError && error.status >= 400 && error.status < 500 && error.status !== 429
      if (permanent) throw error
      offline = true
    }
  }
  return job
}

/** Ponowienie makra nowych artykułów albo zmian cen, które nie doszło do końca. */
export const retryMacro = (storeId: string, id: string) =>
  api<AgentMacroJob>(`${path(storeId)}/${id}/retry`, { method: 'POST' })

/** Oczekujące etykiety i ceny na kasy od razu; makro bierze to, co jeszcze czeka w Mercalys. */
export const runPendingLabels = (storeId: string, agentId?: string) =>
  api<AgentMacroJob>(`${path(storeId)}/pending-labels`, { method: 'POST', json: { agentId } })

/** Nieudane makro z krokami od kroku, na którym stanęło (nowe zlecenie, wcześniejsze kroki są już w Mercalys). */
export const resumeMacro = (storeId: string, id: string) =>
  api<AgentMacroJob>(`${path(storeId)}/${id}/resume`, { method: 'POST' })

/** Napis przycisku wznowienia, np. „Wznów od kroku 4 z 10”; makro bez kroków (zamknięcie faktur) to samo „Wznów”. */
export const resumeLabel = (job: Pick<AgentMacroJob, 'stepsDone' | 'stepsTotal'>) =>
  job.stepsTotal > 0 ? `Wznów od kroku ${(job.stepsDone ?? 0) + 1} z ${job.stepsTotal}` : 'Wznów'

/** Pliki nieudanego makra wczytał człowiek: nowe artykuły trafiają do bazy jak po udanym makrze. */
export const markLoadedByHand = (storeId: string, id: string) =>
  api<void>(`${path(storeId)}/${id}/loaded`, { method: 'POST' })

/** Jeszcze raz makro, które przywraca dostawcom z bazy Pochodz. 1 (do tego czasu inne makra sklepu czekają). */
export const restoreSuppliers = (storeId: string) =>
  api<AgentMacroJob>(`${path(storeId)}/supplier-origin/restore`, { method: 'POST' })

/** Osoba sprawdziła w Mercalys, że dostawcy z bazy mają Pochodz. 1: makra sklepu ruszają. */
export const confirmSuppliersRestored = (storeId: string) =>
  api<void>(`${path(storeId)}/supplier-origin/confirm`, { method: 'POST' })

/** Czy zapisany przed chwilą plik artykułów wczyta komputer sklepu. */
export const productFileExpected = (storeId: string, fileName: string) =>
  api<{ expected: boolean }>(`${path(storeId)}/product-file?fileName=${encodeURIComponent(fileName)}`)

export const cancelMacro = (storeId: string, id: string) =>
  api<AgentMacroJob>(`${path(storeId)}/${id}/cancel`, { method: 'POST' })

/** Makro czekające na start na wybrany komputer (`agentId` pusty: wybiera serwer). */
export const moveMacro = (storeId: string, id: string, agentId: string | null) =>
  api<AgentMacroJob>(`${path(storeId)}/${id}/move`, { method: 'POST', json: { agentId } })

/** Anulowane przed startem wraca do kolejki na swoje miejsce. */
export const restoreMacro = (storeId: string, id: string) =>
  api<AgentMacroJob>(`${path(storeId)}/${id}/restore`, { method: 'POST' })

/** Oczekujące etykiety i ceny na kasy: kiedy automat ruszy (przypięty wiersz w powiadomieniach). */
export function usePendingLabelsStatus(storeId: string | undefined, enabled: boolean) {
  return useQuery({
    queryKey: ['stores', storeId, 'agent-macros', 'pending-labels'],
    queryFn: () => api<PendingLabelsStatus>(`${path(storeId ?? '')}/pending-labels`),
    enabled: enabled && !!storeId,
    refetchInterval: 60_000,
  })
}

/**
 * Makro promocji skopiowane do Schowka zmienia ceny w Mercalys, a serwer nie zobaczy jego końca: odliczanie do wydruku
 * oczekujących etykiet i wysłania cen na kasy liczy się od skopiowania (kolejne kopiowanie przesuwa start).
 */
export function useNotifyPriceChange(storeId: string | undefined) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: () => api<void>(`${path(storeId ?? '')}/pending-labels/price-change`, { method: 'POST' }),
    meta: { invalidates: false },
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ['stores', storeId, 'agent-macros', 'pending-labels'] }),
  })
}

/** „Wywołaj teraz”: makro od razu, harmonogram automatu zostaje bez zmian. */
export function useRunPendingLabels(storeId: string | undefined) {
  return useMutation({
    mutationFn: (agentId?: string) => runPendingLabels(storeId ?? '', agentId),
  })
}
