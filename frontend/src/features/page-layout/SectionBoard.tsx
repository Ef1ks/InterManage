import { useState } from 'react'
import {
  closestCorners,
  DndContext,
  type DragEndEvent,
  type DragOverEvent,
  DragOverlay,
  KeyboardSensor,
  PointerSensor,
  useDroppable,
  useSensor,
  useSensors,
} from '@dnd-kit/core'
import { rectSortingStrategy, SortableContext, sortableKeyboardCoordinates, useSortable } from '@dnd-kit/sortable'
import { CSS } from '@dnd-kit/utilities'
import {
  ArrowDownIcon,
  ArrowUpIcon,
  EyeOffIcon,
  GripVerticalIcon,
  PencilIcon,
  PlusIcon,
  Trash2Icon,
} from 'lucide-react'

import { TextField } from '@/components/form'
import type { NavItem } from '@/components/layout/navigation'
import { Button } from '@/components/ui/button'
import type { LayoutSection } from '@/features/page-layout/types'
import { cn } from '@/lib/utils'

export type Tile = NavItem & { hidden: boolean }

const SECTION = 'section:'

/** Kafelki kategorii w sekcjach, jak na jej stronie: przeciąga się je w sekcji i między sekcjami. */
export function SectionBoard({
  sections,
  tileOf,
  onChange,
  onEdit,
}: {
  sections: LayoutSection[]
  tileOf: (key: string) => Tile | null
  onChange: (sections: LayoutSection[]) => void
  onEdit: (key: string, section: number) => void
}) {
  const sensors = useSensors(
    useSensor(PointerSensor, { activationConstraint: { distance: 4 } }),
    useSensor(KeyboardSensor, { coordinateGetter: sortableKeyboardCoordinates }),
  )
  // W trakcie przeciągania kafelek przechodzi między sekcjami tylko tutaj; do szkicu trafia po upuszczeniu.
  const [drag, setDrag] = useState<{ key: string; sections: LayoutSection[] } | null>(null)
  const shown = drag?.sections ?? sections

  const sectionOf = (list: LayoutSection[], id: string) =>
    id.startsWith(SECTION) ? Number(id.slice(SECTION.length)) : list.findIndex((section) => section.items.includes(id))

  const place = (list: LayoutSection[], key: string, overId: string) => {
    const from = sectionOf(list, key)
    const to = sectionOf(list, overId)
    if (from === -1 || to === -1 || key === overId) return list
    const overIndex = list[to].items.indexOf(overId)
    const index = overIndex === -1 ? list[to].items.filter((item) => item !== key).length : overIndex
    return list.map((section, position) => {
      const items = section.items.filter((item) => item !== key)
      return position === to ? { ...section, items: items.toSpliced(index, 0, key) } : { ...section, items }
    })
  }

  const onDragOver = ({ active, over }: DragOverEvent) => {
    if (!over || !drag) return
    const key = String(active.id)
    const overId = String(over.id)
    if (sectionOf(drag.sections, key) === sectionOf(drag.sections, overId)) return
    setDrag({ key, sections: place(drag.sections, key, overId) })
  }
  const onDragEnd = ({ active, over }: DragEndEvent) => {
    if (drag && over) {
      const next = place(drag.sections, String(active.id), String(over.id))
      if (JSON.stringify(next) !== JSON.stringify(sections)) onChange(next)
    }
    setDrag(null)
  }

  const swap = (index: number, other: number) =>
    onChange(sections.map((section, i) => (i === index ? sections[other] : i === other ? sections[index] : section)))
  const dragged = drag && tileOf(drag.key)

  return (
    <DndContext
      sensors={sensors}
      collisionDetection={closestCorners}
      onDragStart={({ active }) => setDrag({ key: String(active.id), sections })}
      onDragOver={onDragOver}
      onDragEnd={onDragEnd}
      onDragCancel={() => setDrag(null)}
    >
      <div className="grid gap-6">
        {shown.map((section, index) => (
          <section key={index} aria-label={section.title ?? `Sekcja ${index + 1}`} className="grid gap-3">
            <div className="flex items-center gap-1">
              <TextField
                label="Nazwa sekcji"
                maxLength={60}
                className="max-w-sm flex-1"
                value={section.title ?? ''}
                onChange={(event) =>
                  onChange(
                    sections.map((item, i) =>
                      i === index ? { ...item, title: event.target.value || undefined } : item,
                    ),
                  )
                }
              />
              <Button
                variant="ghost"
                size="icon"
                aria-label="Przesuń sekcję wyżej"
                disabled={index === 0}
                onClick={() => swap(index, index - 1)}
              >
                <ArrowUpIcon />
              </Button>
              <Button
                variant="ghost"
                size="icon"
                aria-label="Przesuń sekcję niżej"
                disabled={index === shown.length - 1}
                onClick={() => swap(index, index + 1)}
              >
                <ArrowDownIcon />
              </Button>
              {section.items.length === 0 && (
                <Button
                  variant="ghost"
                  size="icon"
                  aria-label="Usuń pustą sekcję"
                  onClick={() => onChange(sections.filter((_, i) => i !== index))}
                >
                  <Trash2Icon />
                </Button>
              )}
            </div>
            <SectionTiles index={index} items={section.items}>
              {section.items.map((key) => {
                const tile = tileOf(key)
                return tile && <SortableTile key={key} tile={tile} onEdit={() => onEdit(key, index)} />
              })}
            </SectionTiles>
          </section>
        ))}
        <div>
          <Button variant="outline" onClick={() => onChange([...sections, { title: 'Nowa sekcja', items: [] }])}>
            <PlusIcon />
            Dodaj sekcję
          </Button>
        </div>
      </div>
      <DragOverlay>{dragged && <TileCard tile={dragged} className="shadow-lg" />}</DragOverlay>
    </DndContext>
  )
}

function SectionTiles({ index, items, children }: { index: number; items: string[]; children: React.ReactNode }) {
  const { setNodeRef } = useDroppable({ id: `${SECTION}${index}` })
  return (
    <SortableContext items={items} strategy={rectSortingStrategy}>
      <div
        ref={setNodeRef}
        className={cn(
          'grid min-h-20 gap-3 sm:grid-cols-2 xl:grid-cols-3',
          items.length === 0 && 'rounded-xl border border-dashed',
        )}
      >
        {items.length === 0 && (
          <p className="col-span-full self-center text-center text-sm text-muted-foreground">
            Przeciągnij tu kafelek. Pusta sekcja nie pokazuje się na stronie.
          </p>
        )}
        {children}
      </div>
    </SortableContext>
  )
}

function SortableTile({ tile, onEdit }: { tile: Tile; onEdit: () => void }) {
  const { attributes, listeners, setNodeRef, setActivatorNodeRef, transform, transition, isDragging } = useSortable({
    id: tile.key,
  })
  return (
    <div
      ref={setNodeRef}
      style={{ transform: CSS.Translate.toString(transform), transition }}
      className={cn(isDragging && 'opacity-40')}
    >
      <TileCard
        tile={tile}
        className="h-full"
        handle={
          <button
            type="button"
            ref={setActivatorNodeRef}
            aria-label={`Przenieś: ${tile.label}`}
            title="Przeciągnij, żeby zmienić miejsce"
            className="inline-flex size-8 cursor-grab touch-none items-center justify-center rounded-md text-muted-foreground transition-colors outline-none hover:bg-muted hover:text-foreground focus-visible:ring-3 focus-visible:ring-ring/50 active:cursor-grabbing"
            {...attributes}
            {...listeners}
          >
            <GripVerticalIcon className="size-4" />
          </button>
        }
        edit={
          <Button variant="ghost" size="icon-sm" aria-label={`Zmień: ${tile.label}`} onClick={onEdit}>
            <PencilIcon />
          </Button>
        }
      />
    </div>
  )
}

function TileCard({
  tile,
  handle,
  edit,
  className,
}: {
  tile: Tile
  handle?: React.ReactNode
  edit?: React.ReactNode
  className?: string
}) {
  return (
    <div className={cn('flex flex-col gap-3 rounded-xl border bg-card p-4', className)}>
      <div className="flex items-start justify-between gap-2">
        <span className="flex size-10 items-center justify-center rounded-lg bg-muted text-foreground">
          <tile.icon aria-hidden className="size-5" />
        </span>
        <span className="flex items-center">
          {edit}
          {handle}
        </span>
      </div>
      <div className={cn('min-w-0', tile.hidden && 'opacity-60')}>
        <h3 className="font-semibold">{tile.label}</h3>
        <p className="mt-0.5 line-clamp-3 text-sm text-muted-foreground">{tile.description}</p>
      </div>
      {tile.hidden && (
        <p className="mt-auto flex items-center gap-1.5 text-sm font-medium">
          <EyeOffIcon aria-hidden className="size-4" />
          Ukryty
        </p>
      )}
    </div>
  )
}
