import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'

import { meQueryKey } from '@/features/auth/api'
import { api, ApiError } from '@/lib/api'

export type AdminSession = { userId: string; username: string }
export type AdminLoginStep = 'CODE' | 'ENROLL'
export type AdminEnrollment = { secret: string; uri: string; qrSvg: string; account: string }

export const adminSessionKey = ['admin', 'session'] as const

/** Sesja panelu: `null`, gdy trzeba się zalogować (hasło i kod z aplikacji). */
export function useAdminSession() {
  return useQuery({
    queryKey: adminSessionKey,
    queryFn: async (): Promise<AdminSession | null> => {
      try {
        return await api<AdminSession>('/admin/session')
      } catch (error) {
        if (error instanceof ApiError && (error.status === 401 || error.status === 403)) return null
        throw error
      }
    },
    staleTime: 60_000,
  })
}

export function useAdminLogin() {
  return useMutation({
    mutationFn: (request: { username: string; password: string }) =>
      api<{ next: AdminLoginStep }>('/admin/auth/login', { method: 'POST', json: request }),
    meta: { invalidates: false },
  })
}

/** Kod QR do połączenia aplikacji uwierzytelniającej (pierwsze logowanie). */
export function useAdminEnrollment(enabled: boolean) {
  return useQuery({
    queryKey: ['admin', 'enrollment'],
    queryFn: () => api<AdminEnrollment>('/admin/auth/enrollment', { method: 'POST' }),
    enabled,
    // POST z zapisem przy pierwszym razie: pobierany raz, bez odświeżania (serwer i tak oddaje ten sam sekret).
    staleTime: Infinity,
    refetchOnWindowFocus: false,
    refetchOnReconnect: false,
    retry: false,
  })
}

export function useAdminCode() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (code: string) => api('/admin/auth/code', { method: 'POST', json: { code } }),
    meta: { invalidates: false },
    // Sesja panelu właśnie powstała: zapamiętany brak sesji i konta (sprzed logowania) znika, a panel (CodeStep przechodzi do niego sam)
    // pobiera ją od nowa. Kodu QR nie ruszamy: po kodzie ciasteczko po haśle znika, więc ponowne pobranie dałoby 401.
    onSuccess: () => {
      queryClient.removeQueries({ queryKey: adminSessionKey })
      queryClient.removeQueries({ queryKey: meQueryKey })
    },
  })
}

export function useAdminLogout() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: () => api('/admin/auth/logout', { method: 'POST' }),
    meta: { invalidates: false },
    onSettled: () => {
      queryClient.clear()
      queryClient.setQueryData(adminSessionKey, null)
    },
  })
}
