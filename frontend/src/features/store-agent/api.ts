import { useEffect } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'

import { api } from '@/lib/api'
import { BACKGROUND, BACKGROUND_STALE, livePoll } from '@/lib/poll'
import { setAgentStatus } from '@/lib/store-agent'
import type {
  AgentFeature,
  AgentFeatureKey,
  AgentMacroComputerChoice,
  AgentStatus,
  PortalSettings,
  PortalTaskKind,
  StoreAgents,
} from '@/lib/types'

export const agentsKey = (storeId: string) => ['stores', storeId, 'agents'] as const
const statusKey = (storeId: string) => [...agentsKey(storeId), 'status'] as const

/**
 * Stan agenta bieżącego sklepu (w `AppLayout`): przy wiadomości `agent` odświeża się od razu, a na wszelki wypadek
 * co minutę. Ustawia stan w `lib/store-agent`, z którego korzysta zapis do folderu i pilnowanie folderów.
 */
export function useAgentStatus(storeId: string | undefined) {
  const query = useQuery({
    queryKey: statusKey(storeId ?? ''),
    queryFn: () => api<AgentStatus>(`/stores/${storeId}/agents/status`),
    enabled: !!storeId,
    // Wiadomość `agent` (online, offline, zmiana roli) odświeża od razu.
    refetchInterval: livePoll(60_000),
    staleTime: BACKGROUND_STALE,
    meta: BACKGROUND,
  })
  useEffect(() => {
    setAgentStatus(storeId ?? null, query.data ?? null)
  }, [storeId, query.data])
  return query
}

export function useStoreAgents(storeId: string, enabled = true) {
  return useQuery({
    queryKey: [...agentsKey(storeId), 'list'],
    queryFn: () => api<StoreAgents>(`/stores/${storeId}/agents`),
    enabled,
    refetchInterval: 15_000,
  })
}

function useAgentMutation<T>(storeId: string, request: (value: T) => Promise<StoreAgents>) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: request,
    onSuccess: (data) => {
      queryClient.setQueryData([...agentsKey(storeId), 'list'], data)
      void queryClient.invalidateQueries({ queryKey: statusKey(storeId) })
    },
    meta: { invalidates: false },
  })
}

const featuresKey = (storeId: string) => [...agentsKey(storeId), 'features'] as const

/** Co agent robi w sklepie (funkcje do włączenia i wyłączenia). */
export function useAgentFeatures(storeId: string) {
  return useQuery({
    queryKey: featuresKey(storeId),
    queryFn: () => api<AgentFeature[]>(`/stores/${storeId}/agents/features`),
  })
}

export function useSetAgentFeature(storeId: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: ({ feature, enabled }: { feature: AgentFeatureKey; enabled: boolean }) =>
      api<AgentFeature[]>(`/stores/${storeId}/agents/features/${feature}`, { method: 'PUT', json: { enabled } }),
    // Stan agenta i przełącznik na stronie ITM8 z cadencier zależą od tych ustawień.
    onSuccess: (data) => queryClient.setQueryData(featuresKey(storeId), data),
  })
}

const macroComputersKey = (storeId: string) => [...agentsKey(storeId), 'macro-computers'] as const

/** Komputer wybrany dla każdego rodzaju makra. */
export function useAgentMacroComputers(storeId: string) {
  return useQuery({
    queryKey: macroComputersKey(storeId),
    queryFn: () => api<AgentMacroComputerChoice[]>(`/stores/${storeId}/agents/macro-computers`),
  })
}

export function useSetAgentMacroComputer(storeId: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: ({ kind, agentId }: AgentMacroComputerChoice) =>
      api<AgentMacroComputerChoice[]>(`/stores/${storeId}/agents/macro-computers/${kind}`, {
        method: 'PUT',
        json: { agentId },
      }),
    onSuccess: (data) => queryClient.setQueryData(macroComputersKey(storeId), data),
    meta: { invalidates: false },
  })
}

export function useAddAgent(storeId: string) {
  return useAgentMutation(storeId, (name: string) =>
    api<StoreAgents>(`/stores/${storeId}/agents`, { method: 'POST', json: { name } }),
  )
}

export function useRemoveAgent(storeId: string) {
  return useAgentMutation(storeId, (id: string) =>
    api<StoreAgents>(`/stores/${storeId}/agents/${id}`, { method: 'DELETE' }),
  )
}

export function useRestoreAgent(storeId: string) {
  return useAgentMutation(storeId, (id: string) =>
    api<StoreAgents>(`/stores/${storeId}/agents/${id}/restore`, { method: 'POST' }),
  )
}

export function useAgentPreferred(storeId: string) {
  return useAgentMutation(storeId, ({ id, preferred }: { id: string; preferred: boolean }) =>
    api<StoreAgents>(`/stores/${storeId}/agents/${id}/preferred`, { method: 'PUT', json: { preferred } }),
  )
}

/** Wyłącza komputer na jakiś czas albo włącza go z powrotem. */
export function useAgentPaused(storeId: string) {
  return useAgentMutation(storeId, ({ id, paused }: { id: string; paused: boolean }) =>
    api<StoreAgents>(`/stores/${storeId}/agents/${id}/paused`, { method: 'PUT', json: { paused } }),
  )
}

/** Powolny komputer (np. maszyna wirtualna): makra czekają na nim dłużej. */
export function useAgentSlow(storeId: string) {
  return useAgentMutation(storeId, ({ id, slow }: { id: string; slow: boolean }) =>
    api<StoreAgents>(`/stores/${storeId}/agents/${id}/slow`, { method: 'PUT', json: { slow } }),
  )
}

/** ID AnyDeska w grupach po trzy cyfry, jak w samym AnyDesku. */
export const formatAnydeskId = (id: string) => id.replace(/(\d{3})(?=\d)/g, '$1 ')

/**
 * „Połącz zdalnie”: komputer sklepu uruchamia RetiloDesk (przez RetiloDo). Odpowiedź ma ID AnyDeska albo `null`,
 * gdy komputer pozna je dopiero po uruchomieniu (wtedy pojawi się w liście agentów).
 */
export function useRemoteHelp(storeId: string) {
  return useMutation({
    mutationFn: (agentId: string) =>
      api<{ anydeskId: string | null }>(`/stores/${storeId}/agents/${agentId}/remote-help`, { method: 'POST' }),
    meta: { invalidates: false },
  })
}

export function useAgentEnabled(storeId: string) {
  return useAgentMutation(storeId, (enabled: boolean) =>
    api<StoreAgents>(`/stores/${storeId}/agents/settings`, { method: 'PUT', json: { enabled } }),
  )
}

const portalKey = (storeId: string) => ['stores', storeId, 'portal'] as const

/** Raporty z portalu przez agenta: logowanie sklepu (bez hasła) i ostatnie sprawdzenia. */
export function usePortalSettings(storeId: string) {
  return useQuery({
    queryKey: portalKey(storeId),
    queryFn: () => api<PortalSettings>(`/stores/${storeId}/portal`),
    // Sprawdzenie trwa kilka minut: lista odświeża się sama, gdy coś czeka albo trwa.
    refetchInterval: (query) =>
      query.state.data?.tasks.some((task) => task.status === 'WAITING' || task.status === 'RUNNING') ? 15_000 : false,
  })
}

export function useSavePortalSettings(storeId: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (request: {
      login: string
      password: string
      enabled: boolean
      sowaLogin: string
      sowaPassword: string
    }) => api<PortalSettings>(`/stores/${storeId}/portal`, { method: 'PUT', json: request }),
    onSuccess: (data) => queryClient.setQueryData(portalKey(storeId), data),
    meta: { invalidates: false },
  })
}

export function useCheckPortal(storeId: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (kind: PortalTaskKind) =>
      api<PortalSettings>(`/stores/${storeId}/portal/check/${kind}`, { method: 'POST' }),
    onSuccess: (data) => queryClient.setQueryData(portalKey(storeId), data),
    meta: { invalidates: false },
  })
}
