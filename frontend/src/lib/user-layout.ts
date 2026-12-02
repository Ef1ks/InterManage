import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'

import { api } from '@/lib/api'

/** Układ ekranu zapisany dla konta: JSON układu albo null (domyślny). */
export type UserLayoutResponse = { layoutKey: string; data: string | null; updatedAt: string | null }

const layoutKey = (key: string) => ['user-layout', key] as const

/**
 * Układ ekranu konta (`/api/auth/layouts/{key}`), np. przyciski paska i szerokości kolumn Wprowadzania danych. Zapis
 * podmienia dane od razu (bez unieważniania innych zapytań), a po błędzie wraca poprzedni układ.
 */
export function useUserLayout(key: string) {
  const queryClient = useQueryClient()
  const query = useQuery({
    queryKey: layoutKey(key),
    queryFn: () => api<UserLayoutResponse>(`/auth/layouts/${key}`),
    staleTime: Infinity,
  })
  const save = useMutation({
    mutationFn: (data: string | null) =>
      api<UserLayoutResponse>(`/auth/layouts/${key}`, { method: 'PUT', json: { data } }),
    meta: { invalidates: false },
    onMutate: async (data) => {
      await queryClient.cancelQueries({ queryKey: layoutKey(key) })
      const previous = queryClient.getQueryData<UserLayoutResponse>(layoutKey(key))
      queryClient.setQueryData<UserLayoutResponse>(layoutKey(key), {
        layoutKey: key,
        data,
        updatedAt: previous?.updatedAt ?? null,
      })
      return { previous }
    },
    onError: (_error, _data, context) => queryClient.setQueryData(layoutKey(key), context?.previous),
    onSuccess: (saved) => queryClient.setQueryData(layoutKey(key), saved),
  })
  return {
    data: query.data?.data ?? null,
    loaded: query.isSuccess || query.isError,
    save: save.mutate,
    saveAsync: save.mutateAsync,
    saving: save.isPending,
  }
}
