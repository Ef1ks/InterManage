import { useMutation, useQuery } from '@tanstack/react-query'

import { api } from '@/lib/api'
import type { SupplierTaskAnswer, SupplierTaskFilesResult, SupplierTaskList } from '@/lib/types'

const settingsPath = '/settings/supplier-tasks'
const storePath = (storeId: string) => `/stores/${storeId}/reports/supplier-tasks`

/** Pliki dostawców z listy zadań; `month` puste = cały rok. Niczego nie zapisuje. */
export function useSupplierTaskFiles(storeId: string) {
  return useMutation({
    mutationFn: (request: { year: number; month: number | null; answers: SupplierTaskAnswer[] }) =>
      api<SupplierTaskFilesResult>(`${storePath(storeId)}/files`, { method: 'POST', json: request }),
    meta: { invalidates: false },
  })
}

/** Zapamiętuje odpowiedzi dla wszystkich sklepów (Zarządzanie obrotami). */
export function useSaveSupplierTaskAnswers(storeId: string) {
  return useMutation({
    mutationFn: (answers: SupplierTaskAnswer[]) =>
      api<void>(`${storePath(storeId)}/answers`, { method: 'POST', json: { answers } }),
  })
}

/** Obowiązująca lista zadań dostawców (tylko właściciel); `null`, gdy żadnej nie wgrano. */
export function useSupplierTaskList() {
  return useQuery({
    queryKey: ['settings', 'supplier-tasks'],
    queryFn: async () => (await api<SupplierTaskList | undefined>(settingsPath)) ?? null,
  })
}

export function useSupplierTaskListActions() {
  return {
    upload: useMutation({
      mutationFn: (file: File) => {
        const formData = new FormData()
        formData.append('file', file)
        return api<SupplierTaskList>(settingsPath, { method: 'POST', formData })
      },
    }),
    remove: useMutation({ mutationFn: (id: string) => api<void>(`${settingsPath}/${id}`, { method: 'DELETE' }) }),
    restore: useMutation({
      mutationFn: (id: string) => api<void>(`${settingsPath}/${id}/restore`, { method: 'POST' }),
    }),
  }
}

export function useSupplierTaskAnswers() {
  return useQuery({
    queryKey: ['settings', 'supplier-tasks', 'answers'],
    queryFn: () => api<(SupplierTaskAnswer & { id: string })[]>(`${settingsPath}/answers`),
  })
}

export function useSupplierTaskAnswerActions() {
  return {
    remove: useMutation({
      mutationFn: (id: string) => api<void>(`${settingsPath}/answers/${id}`, { method: 'DELETE' }),
    }),
    restore: useMutation({
      mutationFn: (id: string) => api<void>(`${settingsPath}/answers/${id}/restore`, { method: 'POST' }),
    }),
  }
}
