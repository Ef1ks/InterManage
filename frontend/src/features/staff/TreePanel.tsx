import { useMemo, useState, type ReactNode } from 'react'
import {
  type CollisionDetection,
  DndContext,
  type DragEndEvent,
  type DragMoveEvent,
  DragOverlay,
  type DragStartEvent,
  PointerSensor,
  useDraggable,
  useDroppable,
  useSensor,
  useSensors,
} from '@dnd-kit/core'
import {
  ArrowDownIcon,
  ArrowUpIcon,
  CornerDownRightIcon,
  CrownIcon,
  EllipsisIcon,
  GripVerticalIcon,
  SendIcon,
  StarIcon,
  UserRoundPlusIcon,
} from 'lucide-react'
import { Link } from 'react-router'
import { toast } from 'sonner'

import { SegmentedField } from '@/components/form'
import { FullPageMessage } from '@/components/FullPageMessage'
import { LoadingPanel } from '@/components/LoadingPanel'
import { Button } from '@/components/ui/button'
import { DropdownMenu, DropdownMenuContent, DropdownMenuItem, DropdownMenuTrigger } from '@/components/ui/dropdown-menu'
import { staffPaths } from '@/features/staff/api'
import { peopleWord } from '@/features/staff/shifts'
import {
  buildTree,
  dropPlace,
  type DropZone,
  type LeaderRole,
  moveNode,
  moveToTop,
  setLeader,
  shiftNode,
  togglePinned,
  type TreeItem,
} from '@/features/staff/tree'
import { useStaffTree, useTreeSave } from '@/features/staff/tree-api'
import { MoveDialog, PersonDialog } from '@/features/staff/TreeDialogs'
import { IncomingSchemas, OutgoingSchemas, SendSchemaDialog } from '@/features/staff/TreeOffers'
import type { StaffTree, StaffTreeNode, StaffTreePerson, StoreSummary } from '@/lib/types'
import { cn } from '@/lib/utils'

type View = 'departments' | 'all'

/** Miejsce upuszczenia: wiersz drzewa, dół najwyższego poziomu albo miejsce na lidera lub zastępcę. */
type Target =
  { type: 'node'; node: StaffTreeNode } | { type: 'bottom' } | { type: 'slot'; departmentId: string; role: LeaderRole }

type Dragged = { type: 'node'; node: StaffTreeNode } | { type: 'person'; person: StaffTreePerson }

type Marker = { id: string; zone: DropZone } | null

/** Ta sama wiadomość dla każdej zmiany drzewa, więc „Cofnij” dotyczy zawsze ostatniej. */
const TOAST_ID = 'staff-tree'

/**
 * Drzewo zespołu sklepu: kto jest nad kim. Działy i stanowiska przestawia się przeciągnięciem albo z menu wiersza,
 * a osobę przeciąga się na miejsce lidera lub zastępcy (albo wybiera z listy). Każda zmiana zapisuje się od razu.
 */
export function TreePanel({ store }: { store: StoreSummary }) {
  const { data, isError, refetch } = useStaffTree(store.id)
  if (isError) {
    return (
      <FullPageMessage
        title="Nie udało się wczytać drzewa"
        action={{ label: 'Spróbuj ponownie', onClick: () => void refetch() }}
        inline
      />
    )
  }
  if (!data) return <LoadingPanel className="h-96 rounded-xl" />
  return <Tree storeId={store.id} data={data} />
}

function Tree({ storeId, data }: { storeId: string; data: StaffTree }) {
  const { save, current } = useTreeSave(storeId)
  const [view, setView] = useState<View>('all')
  const [dragged, setDragged] = useState<Dragged | null>(null)
  const [marker, setMarker] = useState<Marker>(null)
  const [picking, setPicking] = useState<{ departmentId: string; role: LeaderRole } | null>(null)
  const [moving, setMoving] = useState<string | null>(null)
  const [sending, setSending] = useState<{ departmentId: string | null } | null>(null)
  const sensors = useSensors(useSensor(PointerSensor, { activationConstraint: { distance: 5 } }))

  const { nodes } = data
  const tree = useMemo(() => buildTree(nodes), [nodes])
  const people = useMemo(() => new Map(data.people.map((person) => [person.id, person])), [data.people])
  const peopleAt = useMemo(() => {
    const result = new Map<string, StaffTreePerson[]>()
    data.people.forEach((person) => result.set(person.positionId, [...(result.get(person.positionId) ?? []), person]))
    return result
  }, [data.people])
  const pinnedCount = nodes.filter((node) => node.pinned && node.leaderId).length

  const apply = (next: StaffTreeNode[], message: string) => {
    const previous = nodes
    save(next, {
      onSaved: (versionId) =>
        toast.success(message, {
          id: TOAST_ID,
          action: {
            label: 'Cofnij',
            onClick: () => {
              if (current()?.versionId !== versionId) {
                toast.error('Drzewo zmieniło się od tej pory, więc nie da się tego cofnąć', { id: TOAST_ID })
                return
              }
              save(previous, { onFailed: (error) => toast.error(error, { id: TOAST_ID }) })
            },
          },
        }),
      onFailed: (error) => toast.error(error, { id: TOAST_ID }),
    })
  }

  const assign = (departmentId: string, role: LeaderRole, personId: string | null) => {
    const department = nodes.find((node) => node.id === departmentId)
    if (!department || (role === 'leader' ? department.leaderId : department.deputyId) === personId) return
    const name = personId && people.get(personId)?.name
    apply(
      setLeader(nodes, departmentId, role, personId),
      name
        ? `${name}: ${role === 'leader' ? 'lider' : 'zastępca lidera'}, ${department.name}`
        : `${department.name}: bez ${role === 'leader' ? 'lidera' : 'zastępcy'}`,
    )
  }

  /** Gdzie wskaźnik jest w wierszu: górna część = przed, dolna = za, środek = pod spodem. */
  const detect: CollisionDetection = ({ pointerCoordinates, droppableRects, droppableContainers, active }) => {
    if (!pointerCoordinates) return []
    const source = active.data.current as Dragged
    for (const container of droppableContainers) {
      const rect = droppableRects.get(container.id)
      const target = container.data.current as Target
      if (!rect || (source.type === 'person') !== (target.type === 'slot')) continue
      const { x, y } = pointerCoordinates
      if (x < rect.left || x > rect.right || y < rect.top || y > rect.bottom) continue
      const part = (y - rect.top) / rect.height
      return [{ id: container.id, data: { zone: part < 0.3 ? 'before' : part > 0.7 ? 'after' : 'inside' } }]
    }
    return []
  }

  const placeOf = ({ active, over, collisions }: DragMoveEvent | DragEndEvent): Marker => {
    const source = active.data.current as Dragged
    const target = over?.data.current as Target | undefined
    if (!over || !target) return null
    if (target.type !== 'node' || source.type !== 'node') return { id: String(over.id), zone: 'inside' }
    const zone = (collisions?.[0]?.data as { zone?: DropZone } | undefined)?.zone ?? 'inside'
    const place = dropPlace(nodes, source.node, target.node, zone)
    return place && { id: place.targetId, zone: place.zone }
  }

  const onDragMove = (event: DragMoveEvent) => {
    const next = placeOf(event)
    setMarker((shown) => (shown?.id === next?.id && shown?.zone === next?.zone ? shown : next))
  }

  const stop = () => {
    setDragged(null)
    setMarker(null)
  }

  const onDragEnd = (event: DragEndEvent) => {
    const place = placeOf(event)
    const source = event.active.data.current as Dragged
    const target = event.over?.data.current as Target | undefined
    stop()
    if (source.type === 'person') {
      if (target?.type === 'slot') assign(target.departmentId, target.role, source.person.id)
      return
    }
    if (target?.type === 'bottom') {
      apply(moveToTop(nodes, source.node.id), `Przeniesiono: ${source.node.name}`)
      return
    }
    if (!place) {
      if (target?.type === 'node' && target.node.id !== source.node.id && source.node.kind === 'POSITION') {
        toast.info('Stanowisko zostaje w swoim dziale. Do innego działu przeniesiesz je w „Działy i stanowiska”.', {
          id: TOAST_ID,
        })
      }
      return
    }
    apply(moveNode(nodes, source.node.id, place.id, place.zone), `Przeniesiono: ${source.node.name}`)
  }

  const shared: RowActions = {
    canEdit: data.canEdit,
    canSend: data.canSend,
    showPositions: view === 'all',
    marker,
    dragged,
    people,
    peopleAt,
    onPick: (departmentId, role) => setPicking({ departmentId, role }),
    onPin: (node) =>
      apply(togglePinned(nodes, node.id), node.pinned ? `${node.name}: nie na pulpicie` : `${node.name}: na pulpicie`),
    onShift: (node, by) => {
      const next = shiftNode(nodes, node.id, by)
      if (next) apply(next, `Przeniesiono: ${node.name}`)
    },
    canShift: (node, by) => shiftNode(nodes, node.id, by) !== null,
    onMove: (node) => setMoving(node.id),
    onSend: (node) => setSending({ departmentId: node.id }),
  }

  if (nodes.length === 0) {
    return (
      <div className="grid grid-cols-1 gap-4">
        <IncomingSchemas storeId={storeId} data={data} />
        <div className="rounded-2xl border bg-card px-6 py-14 text-center">
          <p className="font-medium">Nie ma jeszcze działów</p>
          <p className="mt-1 text-sm text-muted-foreground">
            Drzewo układa się z działów i stanowisk. Najpierw dodaj je w „Działy i stanowiska”.
          </p>
          <Button className="mt-4" render={<Link to={staffPaths.structure} />} nativeButton={false}>
            Działy i stanowiska
          </Button>
        </div>
      </div>
    )
  }

  const movedNode = nodes.find((node) => node.id === moving)
  const pickedDepartment = nodes.find((node) => node.id === picking?.departmentId)

  return (
    <div className="grid grid-cols-1 gap-4">
      <IncomingSchemas storeId={storeId} data={data} />

      <div className="flex flex-wrap items-center gap-3">
        <SegmentedField
          label="Widok drzewa"
          options={[
            { value: 'all', label: 'Ze stanowiskami' },
            { value: 'departments', label: 'Same działy' },
          ]}
          value={view}
          onChange={setView}
        />
        {data.canSend && (
          <Button variant="outline" className="ml-auto h-10 px-4" onClick={() => setSending({ departmentId: null })}>
            <SendIcon />
            Prześlij schemat
          </Button>
        )}
      </div>

      <p className="max-w-prose text-sm text-pretty text-muted-foreground">
        {data.canEdit
          ? 'Przeciągnij dział za uchwyt i upuść na innym dziale, żeby stał pod nim, albo między działami, żeby zmienić kolejność. Osobę przeciągnij na miejsce lidera albo kliknij to miejsce. '
          : 'Kto jest nad kim w sklepie. '}
        {pinnedCount > 0
          ? 'Na pulpicie są liderzy działów z gwiazdką.'
          : 'Na pulpicie jest pierwszych 5 działów z liderem. Gwiazdką wybierzesz inne.'}
      </p>

      <DndContext
        sensors={sensors}
        collisionDetection={detect}
        onDragStart={({ active }: DragStartEvent) => setDragged(active.data.current as Dragged)}
        onDragMove={onDragMove}
        onDragEnd={onDragEnd}
        onDragCancel={stop}
      >
        <ul className="grid grid-cols-1 gap-2">
          {tree.map((item) => (
            <DepartmentBranch key={item.node.id} item={item} {...shared} />
          ))}
        </ul>
        {dragged?.type === 'node' && dragged.node.kind === 'DEPARTMENT' && (
          <BottomZone active={marker?.id === 'bottom'} />
        )}
        <DragOverlay dropAnimation={null}>
          {dragged && (
            <div className="flex w-max cursor-grabbing items-center gap-2 rounded-lg border bg-popover px-3 py-2 text-sm font-medium shadow-lg">
              <GripVerticalIcon className="size-4 text-muted-foreground" />
              {dragged.type === 'node' ? dragged.node.name : dragged.person.name}
            </div>
          )}
        </DragOverlay>
      </DndContext>

      <OutgoingSchemas storeId={storeId} offers={data.outgoing} canCancel={data.canSend} />

      <PersonDialog
        department={pickedDepartment}
        role={picking?.role ?? 'leader'}
        nodes={nodes}
        people={data.people}
        open={picking !== null}
        onClose={() => setPicking(null)}
        onChoose={(personId) => picking && assign(picking.departmentId, picking.role, personId)}
      />
      <MoveDialog
        node={movedNode}
        nodes={nodes}
        open={moving !== null}
        onClose={() => setMoving(null)}
        onChoose={(parentId) => {
          if (!movedNode || movedNode.parentId === parentId) return
          apply(
            parentId ? moveNode(nodes, movedNode.id, parentId, 'inside') : moveToTop(nodes, movedNode.id),
            `Przeniesiono: ${movedNode.name}`,
          )
        }}
      />
      <SendSchemaDialog
        storeId={storeId}
        nodes={nodes}
        departmentId={sending?.departmentId ?? null}
        open={sending !== null}
        onClose={() => setSending(null)}
      />
    </div>
  )
}

type RowActions = {
  canEdit: boolean
  canSend: boolean
  showPositions: boolean
  marker: Marker
  dragged: Dragged | null
  people: Map<string, StaffTreePerson>
  peopleAt: Map<string, StaffTreePerson[]>
  onPick: (departmentId: string, role: LeaderRole) => void
  onPin: (node: StaffTreeNode) => void
  onShift: (node: StaffTreeNode, by: -1 | 1) => void
  canShift: (node: StaffTreeNode, by: -1 | 1) => boolean
  onMove: (node: StaffTreeNode) => void
  onSend: (node: StaffTreeNode) => void
}

/** Linia pokazująca, że upuszczony element stanie przed albo za wierszem. */
function DropLine({ zone }: { zone: DropZone }) {
  if (zone === 'inside') return null
  return (
    <span
      aria-hidden
      className={cn(
        'pointer-events-none absolute inset-x-0 z-10 h-1 rounded-full bg-blue-600 dark:bg-blue-400',
        zone === 'before' ? '-top-1.5' : '-bottom-1.5',
      )}
    />
  )
}

function useTreeRow(node: StaffTreeNode, canEdit: boolean, marker: Marker) {
  const drag = useDraggable({ id: node.id, data: { type: 'node', node } satisfies Dragged, disabled: !canEdit })
  const drop = useDroppable({ id: node.id, data: { type: 'node', node } satisfies Target, disabled: !canEdit })
  return {
    rowRef: drop.setNodeRef,
    zone: marker?.id === node.id ? marker.zone : null,
    dragging: drag.isDragging,
    handle: canEdit && (
      <span
        ref={drag.setNodeRef}
        {...drag.listeners}
        aria-hidden
        title="Przeciągnij, żeby przenieść"
        className="-ml-1 inline-flex size-9 shrink-0 cursor-grab touch-none items-center justify-center rounded-md text-muted-foreground transition-colors hover:bg-muted hover:text-foreground active:cursor-grabbing"
      >
        <GripVerticalIcon className="size-4" />
      </span>
    ),
  }
}

function countPeople(item: TreeItem, peopleAt: Map<string, StaffTreePerson[]>): number {
  return item.positions.reduce(
    (sum, position) => sum + (peopleAt.get(position.node.id)?.length ?? 0) + countPeople(position, peopleAt),
    0,
  )
}

function DepartmentBranch({ item, ...actions }: { item: TreeItem } & RowActions) {
  const { node, positions, departments } = item
  const { canEdit, marker, people, peopleAt, showPositions, dragged } = actions
  const { rowRef, zone, dragging, handle } = useTreeRow(node, canEdit, marker)
  const count = countPeople(item, peopleAt)
  const person = (id: string | null) => (id ? people.get(id) : undefined)

  return (
    <li className={cn('transition-opacity duration-150', dragging && 'opacity-40')}>
      <div
        ref={rowRef}
        className={cn(
          'relative flex flex-wrap items-center gap-x-3 gap-y-2 rounded-xl border bg-card px-3 py-2.5',
          zone === 'inside' && 'border-blue-600 bg-blue-100 dark:border-blue-400 dark:bg-blue-950',
        )}
      >
        {zone && <DropLine zone={zone} />}
        <div className="flex min-w-0 flex-1 basis-52 items-center gap-1">
          {handle}
          <div className="min-w-0 flex-1">
            <h2 className="truncate font-medium" title={node.name}>
              {node.name}
            </h2>
            <p className="text-xs text-muted-foreground tabular-nums">
              {count === 0 ? 'nikogo w dziale' : `${count} ${peopleWord(count)}`}
            </p>
          </div>
          <span className="flex shrink-0 items-center sm:hidden">
            <DepartmentButtons node={node} {...actions} />
          </span>
        </div>
        <div className="grid w-full grid-cols-2 gap-2 sm:w-96">
          <LeaderSlot
            departmentId={node.id}
            role="leader"
            person={person(node.leaderId)}
            canEdit={canEdit}
            onPick={actions.onPick}
            target={dragged?.type === 'person'}
            over={marker?.id === `leader:${node.id}`}
          />
          <LeaderSlot
            departmentId={node.id}
            role="deputy"
            person={person(node.deputyId)}
            canEdit={canEdit}
            onPick={actions.onPick}
            target={dragged?.type === 'person'}
            over={marker?.id === `deputy:${node.id}`}
          />
        </div>
        <span className="hidden shrink-0 items-center sm:flex">
          <DepartmentButtons node={node} {...actions} />
        </span>
      </div>
      {((showPositions && positions.length > 0) || departments.length > 0) && (
        <ul className="mt-2 ml-4 grid grid-cols-1 gap-2 border-l pl-4 sm:ml-6 sm:pl-6">
          {showPositions && positions.length > 0 && (
            <li>
              <ul className="grid grid-cols-1 gap-1">
                {positions.map((position) => (
                  <PositionBranch key={position.node.id} item={position} {...actions} />
                ))}
              </ul>
            </li>
          )}
          {departments.map((department) => (
            <DepartmentBranch key={department.node.id} item={department} {...actions} />
          ))}
        </ul>
      )}
    </li>
  )
}

function DepartmentButtons({ node, canEdit, onPin, ...actions }: { node: StaffTreeNode } & RowActions) {
  return (
    <>
      <Button
        variant="ghost"
        size="icon-lg"
        disabled={!canEdit}
        aria-pressed={node.pinned}
        aria-label={`Lider działu ${node.name} na pulpicie`}
        title={node.pinned ? 'Lider jest na pulpicie. Kliknij, żeby go zdjąć' : 'Pokaż lidera na pulpicie'}
        onClick={() => onPin(node)}
        className={cn('disabled:opacity-100', node.pinned ? 'text-amber-500' : 'text-muted-foreground')}
      >
        <StarIcon className={cn(node.pinned && 'fill-current')} />
      </Button>
      {(canEdit || actions.canSend) && <RowMenu node={node} canEdit={canEdit} onPin={onPin} {...actions} />}
    </>
  )
}

/** To samo, co przeciąganie, dla klawiatury i telefonu. */
function RowMenu({ node, canEdit, canSend, onShift, canShift, onMove, onSend }: { node: StaffTreeNode } & RowActions) {
  return (
    <DropdownMenu>
      <DropdownMenuTrigger
        render={
          <Button
            variant="ghost"
            size="icon-lg"
            aria-label={`Więcej: ${node.name}`}
            className="text-muted-foreground"
          />
        }
      >
        <EllipsisIcon />
      </DropdownMenuTrigger>
      <DropdownMenuContent align="end">
        {canEdit && (
          <>
            <DropdownMenuItem disabled={!canShift(node, -1)} onClick={() => onShift(node, -1)}>
              <ArrowUpIcon />
              Wyżej
            </DropdownMenuItem>
            <DropdownMenuItem disabled={!canShift(node, 1)} onClick={() => onShift(node, 1)}>
              <ArrowDownIcon />
              Niżej
            </DropdownMenuItem>
            <DropdownMenuItem onClick={() => onMove(node)}>
              <CornerDownRightIcon />
              Przenieś pod…
            </DropdownMenuItem>
          </>
        )}
        {canSend && node.kind === 'DEPARTMENT' && (
          <DropdownMenuItem onClick={() => onSend(node)}>
            <SendIcon />
            Prześlij tę gałąź
          </DropdownMenuItem>
        )}
      </DropdownMenuContent>
    </DropdownMenu>
  )
}

function LeaderSlot({
  departmentId,
  role,
  person,
  canEdit,
  onPick,
  target,
  over,
}: {
  departmentId: string
  role: LeaderRole
  person: StaffTreePerson | undefined
  canEdit: boolean
  onPick: (departmentId: string, role: LeaderRole) => void
  /** Trwa przeciąganie osoby: miejsce się podświetla. */
  target: boolean
  over: boolean
}) {
  const { setNodeRef } = useDroppable({
    id: `${role}:${departmentId}`,
    data: { type: 'slot', departmentId, role } satisfies Target,
    disabled: !canEdit,
  })
  const label = role === 'leader' ? 'Lider' : 'Zastępca'
  const Icon = person || !canEdit ? CrownIcon : UserRoundPlusIcon
  return (
    <button
      ref={setNodeRef}
      type="button"
      disabled={!canEdit}
      onClick={() => onPick(departmentId, role)}
      title={person?.name}
      className={cn(
        'flex min-h-11 min-w-0 items-center gap-2 rounded-lg border px-2.5 py-1 text-left transition-[background-color,border-color] duration-150 outline-none focus-visible:ring-3 focus-visible:ring-ring/50',
        canEdit && 'hover:bg-muted',
        person ? 'bg-background' : 'border-dashed',
        target && 'border-dashed border-blue-600 dark:border-blue-400',
        over && 'border-solid bg-blue-200 dark:bg-blue-900',
      )}
    >
      <Icon
        aria-hidden
        className={cn(
          'size-4 shrink-0',
          person && role === 'leader' ? 'text-amber-600 dark:text-amber-400' : 'text-muted-foreground',
        )}
      />
      <span className="min-w-0">
        <span className="block text-xs text-muted-foreground">{label}</span>
        <span className={cn('block text-sm wrap-break-word', person ? 'font-medium' : 'text-muted-foreground')}>
          {person?.name ?? (canEdit ? 'Wybierz' : 'brak')}
        </span>
      </span>
    </button>
  )
}

function PositionBranch({ item, ...actions }: { item: TreeItem } & RowActions) {
  const { node, positions } = item
  const { canEdit, marker, peopleAt } = actions
  const { rowRef, zone, dragging, handle } = useTreeRow(node, canEdit, marker)
  const people = peopleAt.get(node.id) ?? []
  return (
    <li className={cn('transition-opacity duration-150', dragging && 'opacity-40')}>
      <div
        ref={rowRef}
        className={cn(
          'relative flex items-start gap-1 rounded-lg px-1',
          zone === 'inside' && 'bg-blue-200 dark:bg-blue-900',
        )}
      >
        {zone && <DropLine zone={zone} />}
        {handle}
        <div className="flex min-h-9 min-w-0 flex-1 flex-wrap items-center gap-x-2 gap-y-1 py-1.5">
          <span className="mr-1 text-sm font-medium">{node.name}</span>
          {people.length === 0 ? (
            <span className="text-sm text-muted-foreground">nikogo</span>
          ) : (
            people.map((person) => <PersonChip key={person.id} person={person} canEdit={canEdit} />)
          )}
        </div>
        {canEdit && <RowMenu node={node} {...actions} />}
      </div>
      {positions.length > 0 && (
        <ul className="mt-1 ml-4 grid grid-cols-1 gap-1 border-l pl-3">
          {positions.map((position) => (
            <PositionBranch key={position.node.id} item={position} {...actions} />
          ))}
        </ul>
      )}
    </li>
  )
}

/** Osoba na stanowisku; myszą można ją przeciągnąć na miejsce lidera albo zastępcy dowolnego działu. */
function PersonChip({ person, canEdit }: { person: StaffTreePerson; canEdit: boolean }) {
  const { setNodeRef, listeners, isDragging } = useDraggable({
    id: `person:${person.id}`,
    data: { type: 'person', person } satisfies Dragged,
    disabled: !canEdit,
  })
  return (
    <span
      ref={setNodeRef}
      {...listeners}
      title={canEdit ? 'Przeciągnij na miejsce lidera albo zastępcy' : undefined}
      className={cn(
        'rounded-md bg-muted px-2 py-0.5 text-sm select-none',
        canEdit && 'cursor-grab active:cursor-grabbing',
        isDragging && 'opacity-40',
      )}
    >
      {person.name}
    </span>
  )
}

function BottomZone({ active }: { active: boolean }): ReactNode {
  const { setNodeRef } = useDroppable({ id: 'bottom', data: { type: 'bottom' } satisfies Target })
  return (
    <div
      ref={setNodeRef}
      className={cn(
        'rounded-xl border border-dashed border-blue-600 px-4 py-4 text-center text-sm dark:border-blue-400',
        active && 'bg-blue-200 dark:bg-blue-900',
      )}
    >
      Upuść tutaj, żeby dział stał na najwyższym poziomie, na końcu
    </div>
  )
}
