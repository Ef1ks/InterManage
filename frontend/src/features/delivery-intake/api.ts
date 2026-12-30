import { keepPreviousData, useInfiniteQuery, useMutation, useQuery } from '@tanstack/react-query'

import { TOOL_ROUTES } from '@/features/tools/categories'
import { api, downloadFile, printFile } from '@/lib/api'
import { livePoll, minutes } from '@/lib/poll'
import type {
  DeliveryCategory,
  DeliveryInvoiceCandidate,
  DeliveryKind,
  DeliveryPage,
  DeliveryView,
  EntryLineEdit,
  EntryLinePrice,
  EntryProposal,
  IntakeDelivery,
  IntakeSettings,
  WhatsAppGroup,
  WhatsAppStatus,
} from '@/lib/types'

const base = TOOL_ROUTES.DELIVERY_INTAKE.path

export const intakePaths = {
  deliveries: base,
  temperatures: `${base}/temperatury`,
  settings: `${base}/ustawienia`,
}

const intakeKey = (storeId: string) => ['stores', storeId, 'deliveries'] as const
const path = (storeId: string) => `/stores/${storeId}/deliveries`

/** Filtry listy „Nowe dostawy”; puste pola nie zawężają. `stage` działa tylko w zakładce „Do wprowadzenia”. */
export type DeliveryFilters = {
  query: string
  from: string
  to: string
  kind: DeliveryKind | ''
  discrepancy: boolean
  temperatureAlert: boolean
  stage: '' | 'WAITING_INVOICE' | 'READY' | 'PREVIEW' | 'IN_PROGRESS' | 'PROBLEM'
}

/**
 * Lista „Nowe dostawy” po 20, kolejne strony przy przewijaniu. Każdą zmianę dostawy serwer ogłasza wiadomością na żywo
 * (`deliveries`), więc odpytywanie to tylko zapas: co 5 minut przy działającym strumieniu, bez niego co 30 s.
 */
export function useIntakeDeliveryPages(storeId: string, view: DeliveryView, filters: DeliveryFilters) {
  return useInfiniteQuery({
    queryKey: [...intakeKey(storeId), 'page', view, filters],
    queryFn: ({ pageParam }) => {
      const params = new URLSearchParams({ view, page: String(pageParam) })
      if (filters.query) params.set('query', filters.query)
      if (filters.from) params.set('from', filters.from)
      if (filters.to) params.set('to', filters.to)
      if (filters.kind) params.set('kind', filters.kind)
      if (filters.discrepancy) params.set('discrepancy', 'true')
      if (filters.temperatureAlert) params.set('temperatureAlert', 'true')
      if (view === 'OPEN' && filters.stage) params.set('stage', filters.stage)
      return api<DeliveryPage>(`${path(storeId)}/page?${params}`)
    },
    initialPageParam: 0,
    getNextPageParam: (last) => (last.hasMore ? last.page + 1 : undefined),
    // Przy zmianie filtrów lista nie znika, tylko podmienia się po wczytaniu.
    placeholderData: keepPreviousData,
    refetchInterval: livePoll(30_000, minutes(5)),
  })
}

export function useDeliveryAction(storeId: string) {
  return useMutation({
    mutationFn: ({ id, action }: { id: string; action: 'confirm' | 'cancel' | 'restore' }) =>
      api<IntakeDelivery>(`${path(storeId)}/${id}/${action}`, { method: 'POST' }),
  })
}

/** Przeniesienie dostawy do innej kategorii (zakładki). */
export function useMoveDelivery(storeId: string) {
  return useMutation({
    mutationFn: ({ id, category }: { id: string; category: DeliveryCategory }) =>
      api<IntakeDelivery>(`${path(storeId)}/${id}/category`, { method: 'PUT', json: { category } }),
  })
}

/** Obrót zdjęcia (stopnie w prawo od pliku). Jeden po drugim, żeby po szybkich kliknięciach został ostatni. */
export function useRotatePhoto(storeId: string) {
  return useMutation({
    mutationFn: ({ photoId, rotation }: { photoId: string; rotation: number }) =>
      api<void>(`${path(storeId)}/photos/${photoId}/rotation`, { method: 'PUT', json: { rotation } }),
    scope: { id: `delivery-photo-rotation-${storeId}` },
  })
}

export function useTemperatureRegister(storeId: string, from: string, to: string) {
  return useQuery({
    queryKey: [...intakeKey(storeId), 'temperatures', from, to],
    queryFn: () => api<IntakeDelivery[]>(`${path(storeId)}/temperatures?from=${from}&to=${to}`),
  })
}

/** Wydruk rejestru temperatur: PDF od razu w oknie drukowania albo zapis pliku. */
export function useTemperatureRegisterPdf(storeId: string) {
  const pdfPath = (from: string, to: string) => `${path(storeId)}/temperatures/pdf?from=${from}&to=${to}`
  return {
    print: useMutation({
      mutationFn: ({ from, to }: { from: string; to: string }) => printFile(pdfPath(from, to)),
      meta: { invalidates: false },
    }),
    download: useMutation({
      mutationFn: ({ from, to }: { from: string; to: string }) =>
        downloadFile(pdfPath(from, to), `rejestr-temperatur-${from}.pdf`),
      meta: { invalidates: false },
    }),
  }
}

/** Faktury do przypięcia: bez `query` faktury sprzedawcy dostawy, z nim wyszukiwarka faktur sklepu. */
export function useInvoiceCandidates(storeId: string, deliveryId: string | null, query: string) {
  return useQuery({
    queryKey: [...intakeKey(storeId), 'candidates', deliveryId, query],
    queryFn: () =>
      api<DeliveryInvoiceCandidate[]>(
        `${path(storeId)}/${deliveryId}/invoice-candidates${query ? `?q=${encodeURIComponent(query)}` : ''}`,
      ),
    enabled: deliveryId !== null,
  })
}

export function useLinkInvoice(storeId: string) {
  return useMutation({
    mutationFn: ({ id, invoiceId }: { id: string; invoiceId: string | null }) =>
      api<IntakeDelivery>(`${path(storeId)}/${id}/invoice`, { method: 'PUT', json: { invoiceId } }),
  })
}

/** Podgląd zmian zapisany przy dostawie. */
export function useEntryProposal(storeId: string, deliveryId: string | null) {
  return useQuery({
    queryKey: [...intakeKey(storeId), 'entry', deliveryId],
    queryFn: () => api<EntryProposal>(`${path(storeId)}/${deliveryId}/entry`),
    enabled: deliveryId !== null,
  })
}

/** Cena pozycji podglądu przeliczona dla podrodziny i ceny zakupu sztuki (bez zapisu). */
export function fetchEntryLinePrice(
  storeId: string,
  deliveryId: string,
  no: number,
  subfamily: string | null,
  unitNet: number | null,
  kitchen: boolean,
) {
  const params = new URLSearchParams()
  if (subfamily) params.set('subfamily', subfamily)
  if (unitNet !== null) params.set('unitNet', String(unitNet))
  if (kitchen) params.set('kitchen', 'true')
  return api<EntryLinePrice>(`${path(storeId)}/${deliveryId}/entry/lines/${no}/price?${params}`)
}

/** „Wprowadź” (podgląd z AI trwa kilkanaście sekund), reset i ręczne zamknięcie. */
export function useEntryAction(storeId: string) {
  return useMutation({
    /** `articlesConfirmed`: przy zamknięciu pracownik potwierdził, że nowe artykuły faktury są w programie sklepu. */
    mutationFn: ({
      id,
      action,
      articlesConfirmed,
    }: {
      id: string
      action: 'preview' | 'reset' | 'close' | 'xml'
      articlesConfirmed?: boolean
    }) =>
      api<IntakeDelivery>(
        `${path(storeId)}/${id}/entry/${action}${articlesConfirmed ? '?articlesConfirmed=true' : ''}`,
        { method: 'POST' },
      ),
  })
}

/**
 * Artykuł z kartoteki dla pozycji bez EAN-u wybrany w podglądzie; przypięcie kodu dostawcy zapisze się po
 * zatwierdzeniu. Gdy każda pozycja ma artykuł, dostawa przechodzi do podglądu.
 */
export function usePickEntryArticle(storeId: string) {
  return useMutation({
    /** Bez ITM8 artykuł po EAN-ie: też wprowadzony do programu sklepu, który czeka na raport kartoteki. */
    mutationFn: ({ id, no, itm8, ean }: { id: string; no: number; itm8?: string; ean?: string }) =>
      api<IntakeDelivery>(`${path(storeId)}/${id}/entry/lines/${no}/article`, {
        method: 'PUT',
        json: { itm8, ean },
      }),
  })
}

/** Nowy artykuł z EAN-em z opakowania dla pozycji bez artykułu albo ze złym artykułem od AI. */
export function useNewEntryArticle(storeId: string) {
  return useMutation({
    mutationFn: ({ id, no, ean }: { id: string; no: number; ean: string }) =>
      api<IntakeDelivery>(`${path(storeId)}/${id}/entry/lines/${no}/new-article`, { method: 'PUT', json: { ean } }),
  })
}

export function useAcceptEntry(storeId: string) {
  return useMutation({
    mutationFn: ({ id, lines }: { id: string; lines: EntryLineEdit[] }) =>
      api<IntakeDelivery>(`${path(storeId)}/${id}/entry/accept`, { method: 'POST', json: { lines } }),
  })
}

export function useIntakeSettings(storeId: string) {
  return useQuery({
    queryKey: [...intakeKey(storeId), 'settings'],
    queryFn: () => api<IntakeSettings>(`${path(storeId)}/settings`),
  })
}

export function useSaveIntakeSettings(storeId: string) {
  return useMutation({
    mutationFn: (body: { slaHours: number; priceDropPercent: number }) =>
      api<IntakeSettings>(`${path(storeId)}/settings`, { method: 'PUT', json: body }),
  })
}

export function useSaveSupplierSetting(storeId: string) {
  return useMutation({
    mutationFn: ({ supplierId, ...body }: { supplierId: string; autoEntry?: boolean; invoiceDeliveries?: boolean }) =>
      api<IntakeSettings>(`${path(storeId)}/settings/suppliers/${supplierId}`, { method: 'PUT', json: body }),
  })
}

const whatsAppKey = (storeId: string) => [...intakeKey(storeId), 'whatsapp'] as const

/** Połączenie z WhatsApp; w trakcie łączenia często, bo kod QR zmienia się co kilkadziesiąt sekund. */
export function useWhatsApp(storeId: string) {
  return useQuery({
    queryKey: whatsAppKey(storeId),
    queryFn: () => api<WhatsAppStatus>(`${path(storeId)}/whatsapp`),
    refetchInterval: ({ state }) =>
      state.data?.state === 'QR' || state.data?.state === 'CONNECTING' ? 2_000 : minutes(1),
  })
}

export function useWhatsAppGroups(storeId: string) {
  return useQuery({
    queryKey: [...whatsAppKey(storeId), 'groups'],
    queryFn: () => api<WhatsAppGroup[]>(`${path(storeId)}/whatsapp/groups`),
    staleTime: minutes(5),
  })
}

export function useWhatsAppConnection(storeId: string) {
  return useMutation({
    mutationFn: (action: 'connect' | 'disconnect') =>
      api<WhatsAppStatus>(`${path(storeId)}/whatsapp/${action}`, { method: 'POST' }),
  })
}

export function useSaveWhatsApp(storeId: string) {
  return useMutation({
    mutationFn: (body: { groupId: string | null; enabled: boolean }) =>
      api<WhatsAppStatus>(`${path(storeId)}/whatsapp`, { method: 'PUT', json: body }),
  })
}

export function useTestWhatsApp(storeId: string) {
  return useMutation({
    mutationFn: () => api<void>(`${path(storeId)}/whatsapp/test`, { method: 'POST' }),
    meta: { invalidates: false },
  })
}
