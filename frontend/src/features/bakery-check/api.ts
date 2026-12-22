import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'

import { api } from '@/lib/api'
import type {
  BakeryArticle,
  BakeryBon,
  BakeryCheck,
  BakeryCheckSummary,
  BakeryComparison,
  BakeryCorrespondence,
  BakeryInvoiceCandidate,
  BakeryMailDraft,
  BakeryMailItem,
  BakeryMailMessage,
  BakeryMultiScanResult,
  BakeryRecentSupplier,
  BakeryReturnRule,
  BakeryReturnSettlement,
  BakeryScanReading,
  BakerySupplierArticles,
  BakeryWz,
} from '@/lib/types'

const path = (storeId: string) => `/stores/${storeId}/bakery-checks`
const bakeryKey = (storeId: string) => ['stores', storeId, 'bakery-checks'] as const
const checkKey = (storeId: string, id: string) => [...bakeryKey(storeId), 'check', id] as const
const comparisonKey = (storeId: string, id: string) => [...checkKey(storeId, id), 'comparison'] as const

export const wzScanUrl = (storeId: string, checkId: string, wzId: string) =>
  `/api${path(storeId)}/${checkId}/wz/${wzId}/scan`

export function useBakeryBons(storeId: string, supplierId: string | null) {
  return useQuery({
    queryKey: [...bakeryKey(storeId), 'bons', supplierId],
    queryFn: () => api<BakeryBon[]>(`${path(storeId)}/deliveries?supplierId=${supplierId}`),
    enabled: supplierId !== null,
  })
}

export function useBakeryRecentSuppliers(storeId: string) {
  return useQuery({
    queryKey: [...bakeryKey(storeId), 'recent-suppliers'],
    queryFn: () => api<BakeryRecentSupplier[]>(`${path(storeId)}/recent-suppliers`),
  })
}

export function useBakeryChecks(storeId: string, supplierId: string | null) {
  return useQuery({
    queryKey: [...bakeryKey(storeId), 'list', supplierId],
    queryFn: () => api<BakeryCheckSummary[]>(`${path(storeId)}?supplierId=${supplierId}`),
    enabled: supplierId !== null,
  })
}

export function useBakeryCheck(storeId: string, id: string) {
  return useQuery({
    queryKey: checkKey(storeId, id),
    queryFn: () => api<BakeryCheck>(`${path(storeId)}/${id}`),
  })
}

export function useBakeryComparison(storeId: string, id: string) {
  return useQuery({
    queryKey: comparisonKey(storeId, id),
    queryFn: () => api<BakeryComparison>(`${path(storeId)}/${id}/comparison`),
  })
}

export function useInvoiceCandidates(storeId: string, id: string, query: string, enabled: boolean) {
  return useQuery({
    queryKey: [...checkKey(storeId, id), 'invoice-candidates', query],
    queryFn: () =>
      api<BakeryInvoiceCandidate[]>(`${path(storeId)}/${id}/invoice-candidates?query=${encodeURIComponent(query)}`),
    enabled,
  })
}

export function useBakerySupplierArticles(storeId: string, supplierId: string, enabled: boolean) {
  return useQuery({
    queryKey: [...bakeryKey(storeId), 'supplier-articles', supplierId],
    queryFn: () => api<BakerySupplierArticles>(`${path(storeId)}/suppliers/${supplierId}/articles`),
    enabled,
  })
}

export function useSaveHiddenArticles(storeId: string, supplierId: string) {
  return useMutation({
    mutationFn: (hiddenProductIds: string[]) =>
      api<BakerySupplierArticles>(`${path(storeId)}/suppliers/${supplierId}/articles`, {
        method: 'PUT',
        json: { hiddenProductIds },
      }),
  })
}

export function useBakeryReturnRule(storeId: string, supplierId: string, enabled: boolean) {
  return useQuery({
    queryKey: [...bakeryKey(storeId), 'return-rule', supplierId],
    queryFn: () => api<BakeryReturnRule>(`${path(storeId)}/suppliers/${supplierId}/return-rule`),
    enabled,
  })
}

/** Ustawienie dotyczy wszystkich weryfikacji dostawcy; po zapisie odświeżają się same (query-client). */
export function useSaveReturnRule(storeId: string, supplierId: string) {
  return useMutation({
    mutationFn: (rule: BakeryReturnRule) =>
      api<BakeryReturnRule>(`${path(storeId)}/suppliers/${supplierId}/return-rule`, { method: 'PUT', json: rule }),
  })
}

/** Wyjątek jednego WZ: jak rozliczono jego zwrot (`null` = według dnia z ustawień dostawcy). */
export function useSetWzReturn(storeId: string, checkId: string, wzId: string) {
  return useMutation({
    mutationFn: (settlement: BakeryReturnSettlement | null) =>
      api<BakeryWz>(`${path(storeId)}/${checkId}/wz/${wzId}/return`, { method: 'PUT', json: { settlement } }),
  })
}

export const fetchBakeryArticle = (storeId: string, itm8: string) =>
  api<BakeryArticle>(`${path(storeId)}/articles/${itm8}`)

export function useCreateBakeryCheck(storeId: string) {
  return useMutation({
    mutationFn: (payload: { supplierId: string; documentId: string | null }) =>
      api<BakeryCheck>(path(storeId), { method: 'POST', json: payload }),
  })
}

export function useDeleteBakeryCheck(storeId: string) {
  return useMutation({
    mutationFn: (id: string) => api<void>(`${path(storeId)}/${id}`, { method: 'DELETE' }),
  })
}

export function useRestoreBakeryCheck(storeId: string) {
  return useMutation({
    mutationFn: (id: string) => api<BakeryCheck>(`${path(storeId)}/${id}/restore`, { method: 'POST' }),
  })
}

export type CheckLink = { kind: 'documents' | 'invoices'; id: string }

export function useAttachToCheck(storeId: string, checkId: string) {
  return useMutation({
    mutationFn: ({ kind, id }: CheckLink) =>
      api<BakeryCheck>(`${path(storeId)}/${checkId}/${kind}`, { method: 'POST', json: { id } }),
  })
}

export function useDetachFromCheck(storeId: string, checkId: string) {
  return useMutation({
    mutationFn: ({ kind, id }: CheckLink) =>
      api<void>(`${path(storeId)}/${checkId}/${kind}/${id}`, { method: 'DELETE' }),
  })
}

export function useSyncWz(storeId: string, checkId: string) {
  return useMutation({
    mutationFn: () => api<BakeryCheck>(`${path(storeId)}/${checkId}/wz/sync`, { method: 'POST' }),
  })
}

export function useAddWz(storeId: string, checkId: string) {
  return useMutation({
    mutationFn: () => api<BakeryWz>(`${path(storeId)}/${checkId}/wz`, { method: 'POST' }),
  })
}

export type WzPayload = {
  number: string | null
  deliveryDate: string | null
  lines: {
    productId: string
    quantity: number | null
    scannedQuantity: number | null
    returnQuantity: number | null
    scannedReturnQuantity: number | null
    manual: boolean
  }[]
}

/**
 * Zapis kafelka idzie sam, zaraz po wpisaniu, więc kolejne zapisy jednego WZ czekają na poprzedni (`scope`), a zamiast
 * unieważniać wszystko odświeża tylko podsumowanie. Ekran trzyma ilości u siebie, więc pisanie nie jest przerywane.
 */
export function useSaveWz(storeId: string, checkId: string, wzId: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (payload: WzPayload) =>
      api<BakeryWz>(`${path(storeId)}/${checkId}/wz/${wzId}`, { method: 'PUT', json: payload }),
    scope: { id: `bakery-wz-${wzId}` },
    meta: { invalidates: false },
    onSuccess: () => queryClient.invalidateQueries({ queryKey: comparisonKey(storeId, checkId) }),
  })
}

export function useDeleteWz(storeId: string, checkId: string) {
  return useMutation({
    mutationFn: (wzId: string) => api<void>(`${path(storeId)}/${checkId}/wz/${wzId}`, { method: 'DELETE' }),
  })
}

export function useRestoreWz(storeId: string, checkId: string) {
  return useMutation({
    mutationFn: (wzId: string) => api<BakeryWz>(`${path(storeId)}/${checkId}/wz/${wzId}/restore`, { method: 'POST' }),
  })
}

export function useAttachWzScan(storeId: string, checkId: string, wzId: string) {
  return useMutation({
    mutationFn: (file: File) => {
      const form = new FormData()
      form.append('file', file, file.name)
      return api<BakeryWz>(`${path(storeId)}/${checkId}/wz/${wzId}/scan`, { method: 'PUT', formData: form })
    },
    meta: { invalidates: false },
  })
}

export function useDetachWzScan(storeId: string, checkId: string, wzId: string) {
  return useMutation({
    mutationFn: () => api<void>(`${path(storeId)}/${checkId}/wz/${wzId}/scan`, { method: 'DELETE' }),
    meta: { invalidates: false },
  })
}

export function useRestoreWzScan(storeId: string, checkId: string, wzId: string) {
  return useMutation({
    mutationFn: (scanId: string) =>
      api<BakeryWz>(`${path(storeId)}/${checkId}/wz/${wzId}/scan/restore`, { method: 'POST', json: { id: scanId } }),
    meta: { invalidates: false },
  })
}

export function useReadWzScan(storeId: string, checkId: string, wzId: string) {
  return useMutation({
    mutationFn: () => api<BakeryScanReading>(`${path(storeId)}/${checkId}/wz/${wzId}/scan/read`, { method: 'POST' }),
    meta: { invalidates: false },
  })
}

/**
 * Artykuł pozycji skanu (`null` = bez artykułu); serwer zapamiętuje nazwę z WZ dla dostawcy i przypina ją na pozycjach
 * o tej nazwie w innych WZ weryfikacji, więc weryfikacja jest odświeżana (kafelki biorą zmienione WZ z serwera).
 */
export function useAssignScanLine(storeId: string, checkId: string, wzId: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: ({ lineId, productId }: { lineId: string; productId: string | null }) =>
      api<BakeryWz>(`${path(storeId)}/${checkId}/wz/${wzId}/scan/lines/${lineId}`, {
        method: 'PUT',
        json: { productId },
      }),
    meta: { invalidates: false },
    onSuccess: () => queryClient.invalidateQueries({ queryKey: checkKey(storeId, checkId) }),
  })
}

/** Skan kilku WZ w jednym pliku: serwer rozdziela strony na kafelki po numerach WZ i od razu je czyta. */
export function useReadMultiScan(storeId: string, checkId: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (file: File) => {
      const form = new FormData()
      form.append('file', file, file.name)
      return api<BakeryMultiScanResult>(`${path(storeId)}/${checkId}/scans`, { method: 'POST', formData: form })
    },
    meta: { invalidates: false },
    onSuccess: (result) => {
      queryClient.setQueryData(checkKey(storeId, checkId), result.check)
      void queryClient.invalidateQueries({ queryKey: comparisonKey(storeId, checkId) })
    },
  })
}

const mailsKey = (storeId: string, checkId: string) => [...checkKey(storeId, checkId), 'mails'] as const

/** Korespondencja z piekarnią: wysłane z aplikacji i odebrane na skrzynce ofert. */
export function useBakeryMails(storeId: string, checkId: string) {
  return useQuery({
    queryKey: mailsKey(storeId, checkId),
    queryFn: () => api<BakeryCorrespondence>(`${path(storeId)}/${checkId}/mails`),
  })
}

export function useRefreshBakeryMails(storeId: string, checkId: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: () => api<BakeryCorrespondence>(`${path(storeId)}/${checkId}/mails/refresh`, { method: 'POST' }),
    meta: { invalidates: false },
    onSuccess: (result) => queryClient.setQueryData(mailsKey(storeId, checkId), result),
  })
}

export function useBakeryMail(storeId: string, checkId: string, mail: BakeryMailItem | null) {
  return useQuery({
    queryKey: [...mailsKey(storeId, checkId), mail?.id, mail?.outgoing],
    queryFn: () => api<BakeryMailMessage>(`${path(storeId)}/${checkId}/mails/${mail?.id}?outgoing=${mail?.outgoing}`),
    enabled: mail !== null,
  })
}

export const fetchBakeryMailDraft = (storeId: string, checkId: string, invoiceId: string) =>
  api<BakeryMailDraft>(`${path(storeId)}/${checkId}/invoices/${invoiceId}/mail-draft`)

export type BakeryMailPayload = {
  to: string
  subject: string
  body: string
  invoiceId: string | null
  replyToId: string | null
}

/** Mail do piekarni; z fakturą stawia ją w „czeka na korektę”, więc odświeża weryfikację i korespondencję. */
export function useSendBakeryMail(storeId: string, checkId: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (payload: BakeryMailPayload) =>
      api<BakeryMailItem>(`${path(storeId)}/${checkId}/mails`, { method: 'POST', json: payload }),
    meta: { invalidates: false },
    onSuccess: () => queryClient.invalidateQueries({ queryKey: checkKey(storeId, checkId) }),
  })
}

export function useSetBakeryEmail(storeId: string, checkId: string, supplierId: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (email: string | null) =>
      api<void>(`${path(storeId)}/suppliers/${supplierId}/email`, { method: 'PUT', json: { email } }),
    meta: { invalidates: false },
    onSuccess: () => queryClient.invalidateQueries({ queryKey: checkKey(storeId, checkId) }),
  })
}

/** Zamknięcie sprawy korekty faktury (`closed` = false otwiera ją z powrotem). */
export function useCloseCorrection(storeId: string, checkId: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: ({ invoiceId, closed }: { invoiceId: string; closed: boolean }) =>
      api<void>(`${path(storeId)}/${checkId}/invoices/${invoiceId}/correction/closed`, {
        method: closed ? 'POST' : 'DELETE',
      }),
    meta: { invalidates: false },
    onSuccess: () => queryClient.invalidateQueries({ queryKey: checkKey(storeId, checkId) }),
  })
}
