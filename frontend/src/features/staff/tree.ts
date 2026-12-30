import type { StaffTreeNode } from '@/lib/types'

/*
 * Układ drzewa zespołu: płaska lista węzłów, kolejność rodzeństwa = kolejność na liście. Dział stoi pod dowolnym innym
 * działem, a stanowisko tylko w swoim dziale (wprost albo pod innym stanowiskiem tego działu).
 */

export type TreeItem = { node: StaffTreeNode; positions: TreeItem[]; departments: TreeItem[] }

export type DropZone = 'before' | 'inside' | 'after'

/** Drzewo do wyświetlenia: pod węzłem najpierw stanowiska, potem działy niżej. */
export function buildTree(nodes: StaffTreeNode[], parentId: string | null = null): TreeItem[] {
  const children = new Map<string | null, StaffTreeNode[]>()
  nodes.forEach((node) => children.set(node.parentId, [...(children.get(node.parentId) ?? []), node]))
  const build = (id: string | null): TreeItem[] =>
    (children.get(id) ?? []).map((node) => {
      const below = build(node.id)
      return {
        node,
        positions: below.filter((item) => item.node.kind === 'POSITION'),
        departments: below.filter((item) => item.node.kind === 'DEPARTMENT'),
      }
    })
  return build(parentId)
}

/** Dział węzła: on sam albo dział, w którym stoi stanowisko. */
export function departmentOf(nodes: StaffTreeNode[], node: StaffTreeNode): StaffTreeNode {
  let current = node
  while (current.kind === 'POSITION') {
    const parent = nodes.find((candidate) => candidate.id === current.parentId)
    if (!parent) return current
    current = parent
  }
  return current
}

/** Czy węzeł `id` jest gałęzią `rootId` albo w niej stoi. */
export function inBranch(nodes: StaffTreeNode[], rootId: string, id: string | null): boolean {
  for (let current = id; current !== null;) {
    if (current === rootId) return true
    current = nodes.find((node) => node.id === current)?.parentId ?? null
  }
  return false
}

/** Węzły, pod które wolno przenieść dany węzeł (`null` w wyniku = najwyższy poziom). */
export function parentsFor(nodes: StaffTreeNode[], node: StaffTreeNode): StaffTreeNode[] {
  const department = departmentOf(nodes, node)
  return nodes.filter((candidate) =>
    inBranch(nodes, node.id, candidate.id)
      ? false
      : node.kind === 'DEPARTMENT'
        ? candidate.kind === 'DEPARTMENT'
        : departmentOf(nodes, candidate).id === department.id,
  )
}

/** Miejsce po upuszczeniu `active` na `target`; `null` = tu nie wolno. Dział nad stanowiskiem trafia do jego działu. */
export function dropPlace(
  nodes: StaffTreeNode[],
  active: StaffTreeNode,
  target: StaffTreeNode,
  zone: DropZone,
): { targetId: string; zone: DropZone } | null {
  if (inBranch(nodes, active.id, target.id)) return null
  if (active.kind === 'DEPARTMENT') {
    return target.kind === 'DEPARTMENT'
      ? { targetId: target.id, zone }
      : { targetId: departmentOf(nodes, target).id, zone: 'inside' }
  }
  if (departmentOf(nodes, active).id !== departmentOf(nodes, target).id) return null
  return { targetId: target.id, zone: target.kind === 'DEPARTMENT' ? 'inside' : zone }
}

export function moveNode(nodes: StaffTreeNode[], id: string, targetId: string, zone: DropZone): StaffTreeNode[] {
  const node = nodes.find((candidate) => candidate.id === id)
  const target = nodes.find((candidate) => candidate.id === targetId)
  if (!node || !target) return nodes
  const rest = nodes.filter((candidate) => candidate.id !== id)
  if (zone === 'inside') return [...rest, { ...node, parentId: targetId }]
  const index = rest.indexOf(target) + (zone === 'after' ? 1 : 0)
  return [...rest.slice(0, index), { ...node, parentId: target.parentId }, ...rest.slice(index)]
}

/** Dział na samym dole najwyższego poziomu. */
export function moveToTop(nodes: StaffTreeNode[], id: string): StaffTreeNode[] {
  const node = nodes.find((candidate) => candidate.id === id)
  return node ? [...nodes.filter((candidate) => candidate.id !== id), { ...node, parentId: null }] : nodes
}

/** Zamiana miejsc z sąsiadem tego samego rodzaju; `null` = węzeł jest już skrajny. */
export function shiftNode(nodes: StaffTreeNode[], id: string, by: -1 | 1): StaffTreeNode[] | null {
  const node = nodes.find((candidate) => candidate.id === id)
  if (!node) return null
  const siblings = nodes.filter((other) => other.parentId === node.parentId && other.kind === node.kind)
  const neighbour = siblings[siblings.indexOf(node) + by]
  return neighbour ? moveNode(nodes, id, neighbour.id, by < 0 ? 'before' : 'after') : null
}

export type LeaderRole = 'leader' | 'deputy'

/** Lider albo zastępca działu; ta sama osoba nie zostaje w obu miejscach. */
export function setLeader(
  nodes: StaffTreeNode[],
  departmentId: string,
  role: LeaderRole,
  personId: string | null,
): StaffTreeNode[] {
  return nodes.map((node) => {
    if (node.id !== departmentId) return node
    const next = {
      ...node,
      leaderId: role === 'leader' ? personId : node.leaderId,
      deputyId: role === 'deputy' ? personId : node.deputyId,
    }
    if (next.leaderId !== null && next.leaderId === next.deputyId) {
      if (role === 'leader') next.deputyId = null
      else next.leaderId = null
    }
    return next
  })
}

export const togglePinned = (nodes: StaffTreeNode[], id: string): StaffTreeNode[] =>
  nodes.map((node) => (node.id === id ? { ...node, pinned: !node.pinned } : node))
