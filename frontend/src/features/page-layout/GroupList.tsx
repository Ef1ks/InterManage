import {
  closestCenter,
  DndContext,
  type DragEndEvent,
  KeyboardSensor,
  PointerSensor,
  useSensor,
  useSensors,
} from '@dnd-kit/core'
import {
  arrayMove,
  SortableContext,
  sortableKeyboardCoordinates,
  useSortable,
  verticalListSortingStrategy,
} from '@dnd-kit/sortable'
import { CSS } from '@dnd-kit/utilities'
import { EyeOffIcon, GripVerticalIcon, LayoutDashboardIcon, type LucideIcon, PencilIcon } from 'lucide-react'

import { Button } from '@/components/ui/button'
import { Card } from '@/components/ui/card'
import { cn } from '@/lib/utils'

export type GroupRowData = { key: string; label: string; icon: LucideIcon; hidden: boolean; count: number }

/** Menu boczne do ułożenia: przeciąganie zmienia kolejność, kliknięcie otwiera moduły kategorii obok. */
export function GroupList({
  groups,
  selected,
  onSelect,
  onOrder,
  onEdit,
}: {
  groups: GroupRowData[]
  selected: string
  onSelect: (key: string) => void
  onOrder: (keys: string[]) => void
  onEdit: (key: string) => void
}) {
  const sensors = useSensors(
    useSensor(PointerSensor, { activationConstraint: { distance: 4 } }),
    useSensor(KeyboardSensor, { coordinateGetter: sortableKeyboardCoordinates }),
  )
  const keys = groups.map((group) => group.key)
  const onDragEnd = ({ active, over }: DragEndEvent) => {
    if (!over || active.id === over.id) return
    onOrder(arrayMove(keys, keys.indexOf(String(active.id)), keys.indexOf(String(over.id))))
  }

  return (
    <Card className="gap-0 py-0">
      <ul className="divide-y">
        <li className="flex items-center gap-3 px-3 py-2 text-muted-foreground">
          <span aria-hidden className="size-8 shrink-0" />
          <LayoutDashboardIcon aria-hidden className="size-4" />
          <span>Pulpit</span>
          <span className="ml-auto text-sm">zawsze na górze</span>
        </li>
        <DndContext sensors={sensors} collisionDetection={closestCenter} onDragEnd={onDragEnd}>
          <SortableContext items={keys} strategy={verticalListSortingStrategy}>
            {groups.map((group) => (
              <GroupRow
                key={group.key}
                group={group}
                selected={group.key === selected}
                onSelect={() => onSelect(group.key)}
                onEdit={() => onEdit(group.key)}
              />
            ))}
          </SortableContext>
        </DndContext>
      </ul>
    </Card>
  )
}

function GroupRow({
  group,
  selected,
  onSelect,
  onEdit,
}: {
  group: GroupRowData
  selected: boolean
  onSelect: () => void
  onEdit: () => void
}) {
  const { attributes, listeners, setNodeRef, setActivatorNodeRef, transform, transition, isDragging } = useSortable({
    id: group.key,
  })
  const Icon = group.icon
  return (
    <li
      ref={setNodeRef}
      style={{ transform: CSS.Translate.toString(transform), transition }}
      className={cn(
        'flex items-center gap-1 bg-card px-3 py-1.5',
        selected && 'bg-muted',
        isDragging && 'relative z-10 rounded-lg shadow-md',
      )}
    >
      <button
        type="button"
        ref={setActivatorNodeRef}
        aria-label={`Przenieś: ${group.label}`}
        title="Przeciągnij, żeby zmienić miejsce"
        className="inline-flex size-8 shrink-0 cursor-grab touch-none items-center justify-center rounded-md text-muted-foreground transition-colors outline-none hover:bg-foreground/5 hover:text-foreground focus-visible:ring-3 focus-visible:ring-ring/50 active:cursor-grabbing"
        {...attributes}
        {...listeners}
      >
        <GripVerticalIcon className="size-4" />
      </button>
      <button
        type="button"
        aria-pressed={selected}
        onClick={onSelect}
        className="flex min-w-0 flex-1 items-center gap-3 rounded-md px-2 py-1.5 text-left outline-none focus-visible:ring-3 focus-visible:ring-ring/50"
      >
        <Icon aria-hidden className="size-4 shrink-0 text-muted-foreground" />
        <span className={cn('truncate font-medium', group.hidden && 'text-muted-foreground line-through')}>
          {group.label}
        </span>
        {group.hidden && <EyeOffIcon aria-label="Ukryta" className="size-4 shrink-0 text-muted-foreground" />}
        <span className="ml-auto text-sm text-muted-foreground tabular-nums">{group.count}</span>
      </button>
      <Button variant="ghost" size="icon-sm" aria-label={`Zmień nazwę i ikonę: ${group.label}`} onClick={onEdit}>
        <PencilIcon />
      </Button>
    </li>
  )
}
