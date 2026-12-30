import { useRef } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'

import { teamKey } from '@/features/staff-team/api'
import { api, ApiError } from '@/lib/api'
import type { StaffTree, StaffTreeNode } from '@/lib/types'

const treeKey = (storeId: string) => ['staff', storeId, 'tree'] as const
const treePath = (storeId: string, suffix = '') => `/stores/${storeId}/staff${suffix}`

export function useStaffTree(storeId: string) {
  return useQuery({
    queryKey: treeKey(storeId),
    queryFn: () => api<StaffTree>(treePath(storeId, '/tree')),
  })
}

/** Zmiana zrobiona na układzie, którego zapis się nie udał: nie wolno jej wysłać na nowy układ. */
class SkippedChange extends Error {}

/**
 * Zapis całego układu po każdej zmianie: od razu na ekranie, a na serwer po kolei. Każdy zapis podaje wersję, na
 * której powstał, więc zmiana innej osoby w międzyczasie daje błąd i świeże drzewo, zamiast ją nadpisać.
 */
export function useTreeSave(storeId: string) {
  const client = useQueryClient()
  const key = treeKey(storeId)
  const waiting = useRef(0)
  const generation = useRef(0)

  const mutation = useMutation({
    scope: { id: `staff-tree-${storeId}` },
    meta: { invalidates: false },
    mutationFn: ({ nodes, generation: made }: { nodes: StaffTreeNode[]; generation: number }) => {
      if (made !== generation.current) throw new SkippedChange()
      return api<StaffTree>(treePath(storeId, '/tree'), {
        method: 'PUT',
        json: {
          versionId: client.getQueryData<StaffTree>(key)?.versionId ?? null,
          nodes: nodes.map(({ kind, id, parentId, leaderId, deputyId, pinned }) => ({
            kind,
            id,
            parentId,
            leaderId,
            deputyId,
            pinned,
          })),
        },
      })
    },
    onSuccess: (saved) => {
      // Następna zmiana jest już na ekranie i czeka w kolejce: bierze tylko nową wersję, bez cofania widoku.
      client.setQueryData<StaffTree>(key, (current) =>
        waiting.current > 1 && current ? { ...current, versionId: saved.versionId } : saved,
      )
      void client.invalidateQueries({ queryKey: teamKey(storeId) })
    },
    onError: async (error) => {
      if (error instanceof SkippedChange) return
      generation.current += 1
      await client.invalidateQueries({ queryKey: key })
    },
    onSettled: () => {
      waiting.current -= 1
    },
  })

  const save = (
    nodes: StaffTreeNode[],
    options: { onSaved?: (versionId: string | null) => void; onFailed: (message: string) => void },
  ) => {
    waiting.current += 1
    void client.cancelQueries({ queryKey: key })
    client.setQueryData<StaffTree>(key, (current) => current && { ...current, nodes })
    mutation.mutateAsync({ nodes, generation: generation.current }).then(
      (saved) => options.onSaved?.(saved.versionId),
      (error: unknown) => {
        if (error instanceof SkippedChange) return
        options.onFailed(error instanceof ApiError ? error.message : 'Nie udało się zapisać drzewa')
      },
    )
  }
  const current = () => client.getQueryData<StaffTree>(key)
  return { save, current }
}

export type TreeOfferAction =
  | { type: 'offer'; storeIds: string[]; departmentId: string | null }
  | { type: 'accept' | 'reject' | 'undo' | 'cancel'; offerId: string }

/** Schematy między sklepami zaprzyjaźnionymi; każda akcja zwraca całe drzewo tego sklepu. */
export function useTreeOffer(storeId: string) {
  const client = useQueryClient()
  return useMutation({
    mutationFn: (action: TreeOfferAction) => {
      const base = treePath(storeId, '/tree-offers')
      if (action.type === 'offer') {
        return api<StaffTree>(base, {
          method: 'POST',
          json: { storeIds: action.storeIds, departmentId: action.departmentId },
        })
      }
      return action.type === 'cancel'
        ? api<StaffTree>(`${base}/${action.offerId}`, { method: 'DELETE' })
        : api<StaffTree>(`${base}/${action.offerId}/${action.type}`, { method: 'POST' })
    },
    onSuccess: (tree) => client.setQueryData(treeKey(storeId), tree),
  })
}
