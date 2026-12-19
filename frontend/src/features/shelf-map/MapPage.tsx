import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import {
  AlignHorizontalJustifyStartIcon,
  AlignHorizontalSpaceAroundIcon,
  ArrowLeftRightIcon,
  BoxIcon,
  ClipboardPasteIcon,
  CopyIcon,
  CopyPlusIcon,
  Columns3Icon,
  LayersIcon,
  MaximizeIcon,
  MinusIcon,
  PencilIcon,
  PlusIcon,
  Redo2Icon,
  RotateCcwIcon,
  RotateCwIcon,
  RouteIcon,
  SaveIcon,
  SquareDashedIcon,
  Trash2Icon,
  Undo2Icon,
  XIcon,
} from 'lucide-react'
import { useSearchParams } from 'react-router'
import { toast } from 'sonner'

import { LoadingPanel } from '@/components/LoadingPanel'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { useCan } from '@/features/auth/api'
import { useChangeEffect } from '@/lib/use-change-effect'
import { cn } from '@/lib/utils'

import {
  useRestoreShelfMap,
  useSaveShelfMap,
  useShelfMap,
  useShelfProductActions,
  useSwapActions,
  type AisleSegment,
  type MapElement,
  type MapElementKind,
  type MapElementView,
} from './api'
import { holdsProducts, KIND_LABELS, shelfLabel, showError } from './format'
import { snap } from './geometry'
import {
  arrangeInAisle,
  assignAisle,
  copy,
  paste,
  patchWithChildren,
  swapPlaces,
  type Clipboard,
  type Draft,
} from './layout-tools'
import { MapCanvas, type MapCanvasHandle } from './MapCanvas'
import { PrintLabelsButton } from './PrintLabelsButton'
import { ShelfPanel } from './ShelfPanel'

const DEFAULTS: Record<MapElementKind, { length: number; width: number; shelfCount: number }> = {
  AISLE: { length: 1200, width: 220, shelfCount: 0 },
  ZONE: { length: 500, width: 400, shelfCount: 0 },
  RACK: { length: 300, width: 60, shelfCount: 5 },
  PALLET: { length: 120, width: 80, shelfCount: 1 },
  SPLIT_PALLET: { length: 120, width: 80, shelfCount: 4 },
}

const ADD_BUTTONS: { kind: MapElementKind; icon: typeof BoxIcon }[] = [
  { kind: 'AISLE', icon: RouteIcon },
  { kind: 'RACK', icon: Columns3Icon },
  { kind: 'PALLET', icon: BoxIcon },
  { kind: 'SPLIT_PALLET', icon: LayersIcon },
  { kind: 'ZONE', icon: SquareDashedIcon },
]

const ZONE_COLORS = ['#38bdf8', '#34d399', '#fbbf24', '#f87171', '#a78bfa', '#94a3b8']
const HISTORY = 60

/**
 * Mapa sklepu: podgląd z alertami dat ważności i półkami do sprzątania, a dla osób z edycją kreator układu. Zmiany
 * układu czekają w szkicu (z cofaniem Ctrl+Z) i zapisują się naraz przyciskiem „Zapisz mapę”.
 */
export function MapPage({ storeId }: { storeId: string }) {
  const map = useShelfMap(storeId)
  const save = useSaveShelfMap(storeId)
  const restore = useRestoreShelfMap(storeId)
  const actions = useShelfProductActions(storeId)
  const swap = useSwapActions(storeId)
  // Zamiana miejscami: wybrany pierwszy element, czeka na klik w drugi.
  const [swapFrom, setSwapFrom] = useState<string | null>(null)
  const canEdit = useCan('SHELF_MAP', 'EDIT')
  const [params, setParams] = useSearchParams()
  const [draft, setDraft] = useState<Draft | null>(null)
  const [dirty, setDirty] = useState(false)
  const [editing, setEditing] = useState(false)
  const [selectedId, setSelectedId] = useState<string | null>(null)
  const past = useRef<Draft[]>([])
  const future = useRef<Draft[]>([])
  const before = useRef<Draft | null>(null)
  const canvas = useRef<MapCanvasHandle>(null)
  const dragged = useRef<{ ids: string[]; fromShelfId: string } | null>(null)
  const [pendingMove, setPendingMove] = useState<{ ids: string[]; fromShelfId: string; elementId: string } | null>(null)
  // Liczby kroków cofania w stanie (refy nie odświeżają przycisków).
  const [history, setHistory] = useState({ past: 0, future: 0 })
  const syncHistory = () => setHistory({ past: past.current.length, future: future.current.length })

  // Szkic idzie za mapą z serwera, dopóki nie ma niezapisanych zmian.
  useEffect(() => {
    if (map.data && !dirty) setDraft({ elements: map.data.elements, segments: map.data.segments })
  }, [map.data, dirty])

  useEffect(() => {
    if (!dirty) return
    const warn = (event: BeforeUnloadEvent) => event.preventDefault()
    window.addEventListener('beforeunload', warn)
    return () => window.removeEventListener('beforeunload', warn)
  }, [dirty])

  const shelfId = params.get('polka')
  const shelfElement = useMemo(
    () => draft?.elements.find((element) => element.shelves.some((shelf) => shelf.id === shelfId)) ?? null,
    [draft, shelfId],
  )
  useEffect(() => {
    if (shelfElement && !selectedId) setSelectedId(shelfElement.id)
  }, [shelfElement, selectedId])

  const selected = draft?.elements.find((element) => element.id === selectedId) ?? null

  const setShelf = (id: string | null) =>
    setParams(
      (current) => {
        const next = new URLSearchParams(current)
        if (id) next.set('polka', id)
        else next.delete('polka')
        return next
      },
      { replace: true },
    )

  // Klik w pas półki na regale otwiera tę półkę, klik w resztę elementu pierwszą.
  const select = (id: string | null, shelf?: string) => {
    if (swapFrom) {
      const target = draft?.elements.find((candidate) => candidate.id === id)
      if (!target || !holdsProducts(target.kind) || target.id === swapFrom) {
        if (!target) setSwapFrom(null)
        else if (target.id !== swapFrom) toast.info('Miejscem zamienia się tylko z regałem albo paletą')
        return
      }
      swapWith(swapFrom, target.id)
      return
    }
    setSelectedId(id)
    const element = draft?.elements.find((candidate) => candidate.id === id)
    const chosen = shelf && element?.shelves.some((candidate) => candidate.id === shelf) ? shelf : undefined
    setShelf(chosen ?? (element && element.shelves.length > 0 ? element.shelves[0].id : null))
  }

  /** Zmiana szkicu z wpisem do historii. */
  const apply = useCallback(
    (change: (current: Draft) => Draft) => {
      setDraft((current) => {
        if (!current) return current
        past.current = [...past.current.slice(-HISTORY), current]
        future.current = []
        return change(current)
      })
      setDirty(true)
      setTimeout(syncHistory)
    },
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [setDraft],
  )

  const patchElement = (id: string, patch: Partial<MapElement>) =>
    apply((current) => patchWithChildren(current, id, patch))

  // Przeciąganie: zmiany bez historii, jeden wpis na koniec.
  const onCanvasChange = (id: string, patch: Partial<MapElement>) => {
    setDraft((current) => {
      if (!current) return current
      if (!before.current) before.current = current
      return patchWithChildren(current, id, patch)
    })
    setDirty(true)
  }
  const onCanvasCommit = () => {
    const start = before.current
    before.current = null
    if (!start) return
    past.current = [...past.current.slice(-HISTORY), start]
    future.current = []
    // Regał przesunięty w alejkę należy do niej.
    setDraft((current) => (current && selectedId ? assignAisle(current, selectedId) : current))
    syncHistory()
  }

  const undo = () => {
    const previous = past.current.pop()
    if (!previous || !draft) return
    future.current.push(draft)
    setDraft(previous)
    setDirty(true)
    syncHistory()
  }
  const redo = () => {
    const next = future.current.pop()
    if (!next || !draft) return
    past.current.push(draft)
    setDraft(next)
    setDirty(true)
    syncHistory()
  }

  const add = (kind: MapElementKind) => {
    if (!draft) return
    const point = canvas.current?.centerPoint() ?? { x: 500, y: 500 }
    const size = DEFAULTS[kind]
    const sameKind = draft.elements.filter((element) => element.kind === kind).length
    const id = crypto.randomUUID()
    const element: MapElementView = {
      id,
      kind,
      name: kind === 'AISLE' ? `Alejka ${sameKind + 1}` : `${KIND_LABELS[kind]} ${sameKind + 1}`,
      x: snap(point.x - size.length / 2),
      y: snap(point.y - size.width / 2),
      length: size.length,
      width: size.width,
      rotation: 0,
      shelfCount: size.shelfCount,
      color: kind === 'ZONE' ? ZONE_COLORS[sameKind % ZONE_COLORS.length] : null,
      aisleId: null,
      segmentId: null,
      routeOrder: kind === 'AISLE' ? draft.elements.filter((e) => e.kind === 'AISLE').length + 1 : 0,
      code: null,
      shelves: [],
    }
    apply((current) => assignAisle({ ...current, elements: [...current.elements, element] }, id))
    setSelectedId(id)
  }

  const removeElement = (id: string) =>
    apply((current) => ({
      elements: current.elements
        .filter((element) => element.id !== id)
        .map((element) => (element.aisleId === id ? { ...element, aisleId: null, segmentId: null } : element)),
      segments: current.segments.filter((segment) => segment.aisleId !== id),
    }))

  // Kopiowanie: Ctrl+C / Ctrl+V jak w Canvie, kolejne wklejenia stają dalej w rzędzie; Ctrl+D = kopia od razu.
  const clipboard = useRef<Clipboard | null>(null)
  const pasteStep = useRef(1)
  const [hasClipboard, setHasClipboard] = useState(false)

  const copySelected = () => {
    if (!draft || !selected) return
    clipboard.current = copy(draft, selected.id)
    pasteStep.current = 1
    setHasClipboard(true)
    toast.success(
      selected.kind === 'AISLE'
        ? `Skopiowano ${selected.name} z regałami i paletami (${clipboard.current!.elements.length - 1})`
        : `Skopiowano ${selected.name}`,
    )
  }

  const pasteClipboard = (source: Clipboard | null = clipboard.current) => {
    if (!draft || !source) return
    const step = pasteStep.current
    let pastedId = ''
    apply((current) => {
      const result = paste(current, source, step)
      pastedId = result.rootId
      return result.draft
    })
    pasteStep.current = step + 1
    setTimeout(() => pastedId && setSelectedId(pastedId))
  }

  const duplicate = () => {
    if (!draft || !selected) return
    clipboard.current = copy(draft, selected.id)
    pasteStep.current = 1
    setHasClipboard(true)
    pasteClipboard(clipboard.current)
  }

  const swapWith = (firstId: string, secondId: string) => {
    setSwapFrom(null)
    const names = (draft?.elements ?? [])
      .filter((element) => element.id === firstId || element.id === secondId)
      .map((element) => element.name)
      .join(' ↔ ')
    // W edycji zamiana idzie do szkicu (zapis z „Zapisz mapę”), poza edycją od razu na serwer.
    if (editing) {
      apply((current) => swapPlaces(current, firstId, secondId))
      toast.success(`Zamieniono miejscami: ${names}`)
      return
    }
    swap.elements.mutate(
      { first: firstId, second: secondId },
      {
        onSuccess: () =>
          toast.success(`Zamieniono miejscami: ${names}`, {
            action: {
              label: 'Cofnij',
              onClick: () => swap.elements.mutate({ first: firstId, second: secondId }, { onError: showError }),
            },
          }),
        onError: showError,
      },
    )
  }

  const startSwap = (id: string) => {
    if (!editing && dirty) return
    setSwapFrom(id)
  }

  // Esc przerywa wybór drugiego elementu (też poza edycją).
  useEffect(() => {
    if (!swapFrom) return
    const onKey = (event: KeyboardEvent) => {
      if (event.key === 'Escape') {
        event.stopImmediatePropagation()
        setSwapFrom(null)
      }
    }
    window.addEventListener('keydown', onKey, true)
    return () => window.removeEventListener('keydown', onKey, true)
  }, [swapFrom])

  const arrange = (aisleId: string, gap: number | null) => apply((current) => arrangeInAisle(current, aisleId, gap))

  const onSave = () => {
    if (!draft) return
    save.mutate(
      {
        elements: draft.elements.map(({ shelves: _shelves, ...element }) => element),
        segments: draft.segments,
      },
      {
        onSuccess: (result) => {
          setDirty(false)
          setDraft({ elements: result.elements, segments: result.segments })
          past.current = []
          future.current = []
          syncHistory()
          const at = result.removedAt
          toast.success('Zapisano mapę', {
            action: at
              ? {
                  label: 'Przywróć usunięte',
                  onClick: () => restore.mutate(at, { onError: showError }),
                }
              : undefined,
          })
        },
        onError: showError,
      },
    )
  }

  const discard = () => {
    setDirty(false)
    past.current = []
    future.current = []
    syncHistory()
    if (map.data) setDraft({ elements: map.data.elements, segments: map.data.segments })
  }

  // Skróty w trybie edycji (poza polami tekstowymi).
  useEffect(() => {
    if (!editing) return
    const onKey = (event: KeyboardEvent) => {
      const target = event.target as HTMLElement
      if (target.closest('input, textarea, select, [contenteditable="true"], [role="dialog"]')) return
      const mod = event.ctrlKey || event.metaKey
      if (mod && event.key.toLowerCase() === 'c' && selected) {
        event.preventDefault()
        copySelected()
      } else if (mod && event.key.toLowerCase() === 'v' && clipboard.current) {
        event.preventDefault()
        pasteClipboard()
      } else if (mod && event.key.toLowerCase() === 'd' && selected) {
        event.preventDefault()
        duplicate()
      } else if (mod && event.key.toLowerCase() === 'z' && !event.shiftKey) {
        event.preventDefault()
        undo()
      } else if (mod && (event.key.toLowerCase() === 'y' || (event.key.toLowerCase() === 'z' && event.shiftKey))) {
        event.preventDefault()
        redo()
      } else if (selected && (event.key === 'Delete' || event.key === 'Backspace')) {
        event.preventDefault()
        removeElement(selected.id)
        setSelectedId(null)
      } else if (selected && event.key.toLowerCase() === 'r' && !mod) {
        patchElement(selected.id, { rotation: (selected.rotation + 90) % 360 })
      } else if (selected && event.key.startsWith('Arrow')) {
        event.preventDefault()
        const step = event.shiftKey ? 50 : 10
        const dx = event.key === 'ArrowLeft' ? -step : event.key === 'ArrowRight' ? step : 0
        const dy = event.key === 'ArrowUp' ? -step : event.key === 'ArrowDown' ? step : 0
        patchElement(selected.id, { x: selected.x + dx, y: selected.y + dy })
      } else if (event.key === 'Escape') {
        setSelectedId(null)
      }
    }
    window.addEventListener('keydown', onKey)
    return () => window.removeEventListener('keydown', onKey)
  })

  const onDropProduct = (elementId: string) => {
    const drag = dragged.current
    const element = draft?.elements.find((candidate) => candidate.id === elementId)
    if (!drag || !element || element.shelves.length === 0) return
    if (element.shelves.length === 1) moveProducts(drag.ids, drag.fromShelfId, element.shelves[0].id)
    else setPendingMove({ ...drag, elementId })
  }

  const moveProducts = (ids: string[], fromShelfId: string, target: string) =>
    actions.move.mutate(
      { ids, shelfId: target },
      {
        onSuccess: (result) => {
          setPendingMove(null)
          toast.success(`Przeniesiono: ${result.ids.length}`, {
            action: { label: 'Cofnij', onClick: () => actions.move.mutate({ ids: result.ids, shelfId: fromShelfId }) },
          })
        },
        onError: showError,
      },
    )

  if (map.isLoading || !draft) return <LoadingPanel className="h-[70vh] rounded-xl" />
  if (map.isError) return <p className="text-sm text-destructive">Nie udało się wczytać mapy.</p>

  const pendingElement = pendingMove && draft.elements.find((element) => element.id === pendingMove.elementId)

  return (
    <div className="flex min-h-0 flex-1 flex-col gap-3">
      <div className="flex flex-wrap items-center gap-2" role="toolbar" aria-label="Mapa">
        {!editing && draft.elements.length > 0 && <PrintLabelsButton storeId={storeId} label="Drukuj kody" />}
        {canEdit && !editing && (
          <Button variant="outline" onClick={() => setEditing(true)}>
            <PencilIcon data-icon="inline-start" />
            Edytuj układ
          </Button>
        )}
        {editing && (
          <>
            {ADD_BUTTONS.map(({ kind, icon: Icon }) => (
              <Button key={kind} variant="outline" size="sm" onClick={() => add(kind)}>
                <Icon data-icon="inline-start" />
                {KIND_LABELS[kind]}
              </Button>
            ))}
            <span className="mx-1 h-6 w-px bg-border" aria-hidden />
            <Button
              variant="ghost"
              size="icon-sm"
              onClick={undo}
              disabled={history.past === 0}
              aria-label="Cofnij (Ctrl+Z)"
              title="Cofnij (Ctrl+Z)"
            >
              <Undo2Icon />
            </Button>
            <Button
              variant="ghost"
              size="icon-sm"
              onClick={redo}
              disabled={history.future === 0}
              aria-label="Ponów (Ctrl+Y)"
              title="Ponów (Ctrl+Y)"
            >
              <Redo2Icon />
            </Button>
            <span className="mx-1 h-6 w-px bg-border" aria-hidden />
            <Button
              variant="ghost"
              size="sm"
              onClick={copySelected}
              disabled={!selected}
              title="Kopiuj zaznaczony (Ctrl+C)"
            >
              <CopyIcon data-icon="inline-start" />
              Kopiuj
            </Button>
            <Button
              variant="ghost"
              size="sm"
              onClick={() => pasteClipboard()}
              disabled={!hasClipboard}
              title="Wklej obok (Ctrl+V)"
            >
              <ClipboardPasteIcon data-icon="inline-start" />
              Wklej
            </Button>
          </>
        )}
        <div className="ml-auto flex items-center gap-1">
          <Button variant="ghost" size="icon-sm" onClick={() => canvas.current?.zoom(1 / 1.3)} aria-label="Oddal">
            <MinusIcon />
          </Button>
          <Button variant="ghost" size="icon-sm" onClick={() => canvas.current?.zoom(1.3)} aria-label="Przybliż">
            <PlusIcon />
          </Button>
          <Button variant="ghost" size="sm" onClick={() => canvas.current?.fit()}>
            <MaximizeIcon data-icon="inline-start" />
            Całość
          </Button>
          {editing && (
            <>
              {dirty && <Badge variant="outline">Niezapisane zmiany</Badge>}
              <Button variant="outline" size="sm" onClick={() => (dirty ? discard() : setEditing(false))}>
                <XIcon data-icon="inline-start" />
                {dirty ? 'Odrzuć zmiany' : 'Zakończ edycję'}
              </Button>
              <Button size="sm" onClick={onSave} disabled={!dirty} loading={save.isPending}>
                <SaveIcon data-icon="inline-start" />
                Zapisz mapę
              </Button>
            </>
          )}
        </div>
      </div>

      <div className="grid min-h-[32rem] flex-1 gap-3 lg:min-h-0 lg:grid-cols-[minmax(0,1fr)_24rem]">
        <div className="relative min-h-[28rem] overflow-hidden rounded-xl border bg-card">
          <MapCanvas
            ref={canvas}
            elements={draft.elements}
            selectedId={selectedId}
            editing={editing}
            highlightShelfElement={shelfElement?.id}
            selectedShelfId={shelfId}
            onSelect={select}
            onChange={onCanvasChange}
            onCommit={onCanvasCommit}
            onDropProduct={editing ? undefined : onDropProduct}
          />
          {swapFrom && (
            <div className="absolute inset-x-3 top-3 flex flex-wrap items-center gap-2 rounded-lg bg-sky-200 px-3 py-2 text-sm text-sky-950 shadow-sm dark:bg-sky-900 dark:text-sky-50">
              <ArrowLeftRightIcon className="size-4 shrink-0" aria-hidden />
              <span className="flex-1">
                Kliknij regał albo paletę, z którą{' '}
                <strong>{draft.elements.find((element) => element.id === swapFrom)?.name}</strong> zamienia się
                miejscem.
              </span>
              <Button size="xs" variant="outline" onClick={() => setSwapFrom(null)}>
                Anuluj (Esc)
              </Button>
            </div>
          )}
          {draft.elements.length === 0 && (
            <div className="pointer-events-none absolute inset-0 grid place-items-center p-6 text-center">
              <div className="max-w-sm">
                <p className="font-medium">Mapa jest pusta</p>
                <p className="mt-1 text-sm text-muted-foreground">
                  {canEdit
                    ? 'Kliknij „Edytuj układ”, dodaj alejki, a w nich regały i palety. Kółkiem myszy przybliżasz, przeciągnięciem tła przesuwasz widok.'
                    : 'Układ sklepu przygotowuje kierownik.'}
                </p>
              </div>
            </div>
          )}
        </div>
        <aside className="min-h-0 overflow-y-auto rounded-xl border bg-card p-4">
          {!selected ? (
            <MapOverview elements={draft.elements} onSelect={select} />
          ) : editing ? (
            <Inspector
              element={selected}
              draft={draft}
              onPatch={(patch) => patchElement(selected.id, patch)}
              onSegments={(segments) => apply((current) => ({ ...current, segments }))}
              onRemove={() => {
                removeElement(selected.id)
                setSelectedId(null)
              }}
              onDuplicate={duplicate}
              onSwap={() => startSwap(selected.id)}
              onArrange={(gap) => arrange(selected.id, gap)}
            />
          ) : (
            <div className="grid gap-3">
              <div>
                <p className="text-xs text-muted-foreground">{KIND_LABELS[selected.kind]}</p>
                <h2 className="text-lg font-semibold tracking-tight">
                  {selected.name}
                  {selected.code && (
                    <span className="ml-2 rounded-md bg-muted px-1.5 py-0.5 align-middle font-mono text-sm font-normal tabular-nums">
                      {selected.code}
                    </span>
                  )}
                </h2>
                {selected.aisleId && (
                  <p className="text-sm text-muted-foreground">
                    {draft.elements.find((element) => element.id === selected.aisleId)?.name}
                    {selected.segmentId &&
                      ` · ${draft.segments.find((segment) => segment.id === selected.segmentId)?.name ?? ''}`}
                  </p>
                )}
              </div>
              {holdsProducts(selected.kind) && (
                <Button
                  variant="outline"
                  size="sm"
                  className="justify-self-start"
                  onClick={() => startSwap(selected.id)}
                  loading={swap.elements.isPending}
                  title="Paleta albo regał przejechał na miejsce innego: towar i kody jadą razem z nimi"
                >
                  <ArrowLeftRightIcon data-icon="inline-start" />
                  Zamień miejscem z…
                </Button>
              )}
              {holdsProducts(selected.kind) ? (
                <ShelfPanel
                  storeId={storeId}
                  element={selected}
                  elements={draft.elements}
                  shelfId={selected.shelves.some((shelf) => shelf.id === shelfId) ? shelfId : null}
                  onShelf={setShelf}
                  onDragProducts={(drag) => {
                    dragged.current = drag
                  }}
                />
              ) : (
                <p className="text-sm text-muted-foreground">
                  {selected.kind === 'AISLE'
                    ? `Regały i palety w tej alejce: ${draft.elements.filter((e) => e.aisleId === selected.id).length}. Kody do naklejenia drukuje przycisk niżej.`
                    : 'Strefa opisuje miejsce na mapie, produkty stoją na regałach i paletach.'}
                </p>
              )}
              {selected.kind === 'AISLE' && (
                <PrintLabelsButton
                  storeId={storeId}
                  elementIds={[selected.id]}
                  label="Drukuj kody alejki"
                  size="sm"
                  className="justify-self-start"
                />
              )}
            </div>
          )}
        </aside>
      </div>

      <Dialog open={pendingMove !== null} onOpenChange={(open) => !open && setPendingMove(null)}>
        <DialogContent className="sm:max-w-sm">
          <DialogHeader>
            <DialogTitle>Na którą półkę?</DialogTitle>
            <DialogDescription>
              {pendingElement?.name}: przenosisz {pendingMove?.ids.length} produktów.
            </DialogDescription>
          </DialogHeader>
          <div className="grid grid-cols-3 gap-2">
            {pendingElement?.shelves.map((shelf) => (
              <Button
                key={shelf.id}
                variant="outline"
                onClick={() => pendingMove && moveProducts(pendingMove.ids, pendingMove.fromShelfId, shelf.id)}
              >
                {shelfLabel(pendingElement.kind, shelf.position)}
              </Button>
            ))}
          </div>
        </DialogContent>
      </Dialog>
    </div>
  )
}

function MapOverview({ elements, onSelect }: { elements: MapElementView[]; onSelect: (id: string) => void }) {
  const aisles = elements.filter((element) => element.kind === 'AISLE').sort((a, b) => a.routeOrder - b.routeOrder)
  const alerts = elements.reduce(
    (sum, element) => sum + element.shelves.reduce((count, shelf) => count + shelf.alertCount, 0),
    0,
  )
  return (
    <div className="grid gap-4">
      <div>
        <h2 className="text-lg font-semibold tracking-tight">Kolejność obchodu</h2>
        <p className="text-sm text-muted-foreground">
          Kliknij regał albo paletę na mapie, żeby zobaczyć produkty na półkach.
          {alerts > 0 && ` Krótkie daty: ${alerts}.`}
        </p>
      </div>
      {aisles.length === 0 ? (
        <p className="text-sm text-muted-foreground">Na mapie nie ma jeszcze alejek.</p>
      ) : (
        <ol className="grid gap-1">
          {aisles.map((aisle) => {
            const inside = elements.filter((element) => element.aisleId === aisle.id)
            const count = inside.reduce(
              (sum, element) => sum + element.shelves.reduce((c, shelf) => c + shelf.alertCount, 0),
              0,
            )
            return (
              <li key={aisle.id}>
                <button
                  type="button"
                  onClick={() => onSelect(aisle.id)}
                  className="flex w-full items-center gap-3 rounded-lg px-2 py-1.5 text-left text-sm hover:bg-muted"
                >
                  <span className="grid size-6 place-items-center rounded-full bg-muted text-xs font-semibold tabular-nums">
                    {aisle.routeOrder}
                  </span>
                  <span className="flex-1 truncate font-medium">{aisle.name}</span>
                  <span className="text-xs text-muted-foreground tabular-nums">{inside.length} el.</span>
                  {count > 0 && (
                    <Badge className="bg-red-200 text-red-950 dark:bg-red-900/70 dark:text-red-50">{count}</Badge>
                  )}
                </button>
              </li>
            )
          })}
        </ol>
      )}
      <div className="grid gap-1.5 text-xs text-muted-foreground">
        <Legend className="bg-red-300 dark:bg-red-800" label="Krótka data, towar leży na półce" />
        <Legend className="bg-amber-300 dark:bg-amber-700" label="Krótka data, do sprawdzenia" />
        <Legend className="bg-zinc-300 dark:bg-zinc-600" label="Krótka data, prawdopodobnie zeszło" />
      </div>
    </div>
  )
}

function Legend({ className, label }: { className: string; label: string }) {
  return (
    <div className="flex items-center gap-2">
      <span className={cn('size-3 rounded-sm', className)} aria-hidden />
      {label}
    </div>
  )
}

const fieldClass =
  'h-8 w-full rounded-lg border border-input bg-background px-2 text-sm dark:bg-input/30 focus-visible:ring-3 focus-visible:ring-ring/50 outline-none'

function NumberField({
  label,
  value,
  onCommit,
  min,
  max,
  suffix,
}: {
  label: string
  value: number
  onCommit: (value: number) => void
  min?: number
  max?: number
  suffix?: string
}) {
  const [text, setText] = useState(String(value))
  useChangeEffect(() => setText(String(value)), [value])
  const commit = () => {
    const number = Number(text.replace(',', '.'))
    if (!Number.isFinite(number)) return setText(String(value))
    const clamped = Math.min(max ?? Infinity, Math.max(min ?? -Infinity, Math.round(number)))
    if (clamped !== value) onCommit(clamped)
    else setText(String(value))
  }
  return (
    <label className="grid gap-1 text-xs text-muted-foreground">
      {label}
      <span className="relative">
        <input
          inputMode="numeric"
          value={text}
          onChange={(event) => setText(event.target.value)}
          onBlur={commit}
          onKeyDown={(event) => event.key === 'Enter' && commit()}
          className={cn(fieldClass, 'text-foreground tabular-nums', suffix && 'pr-9')}
        />
        {suffix && <span className="absolute top-1/2 right-2 -translate-y-1/2 text-xs">{suffix}</span>}
      </span>
    </label>
  )
}

function Inspector({
  element,
  draft,
  onPatch,
  onSegments,
  onRemove,
  onDuplicate,
  onSwap,
  onArrange,
}: {
  element: MapElementView
  draft: Draft
  onPatch: (patch: Partial<MapElement>) => void
  onSegments: (segments: AisleSegment[]) => void
  onRemove: () => void
  onDuplicate: () => void
  onSwap: () => void
  onArrange: (gap: number | null) => void
}) {
  const [name, setName] = useState(element.name)
  useChangeEffect(() => setName(element.name), [element.id, element.name])
  const aisles = draft.elements.filter((candidate) => candidate.kind === 'AISLE')
  const aisleSegments = draft.segments
    .filter((segment) => segment.aisleId === (element.kind === 'AISLE' ? element.id : element.aisleId))
    .sort((a, b) => a.position - b.position)
  const products = element.shelves.reduce((sum, shelf) => sum + shelf.productCount, 0)

  return (
    <div className="grid gap-4">
      <div className="flex items-start justify-between gap-2">
        <div>
          <p className="text-xs text-muted-foreground">{KIND_LABELS[element.kind]}</p>
          <h2 className="text-lg font-semibold tracking-tight">{element.name}</h2>
        </div>
        <div className="flex flex-wrap justify-end gap-1.5">
          {holdsProducts(element.kind) && (
            <Button variant="outline" size="sm" onClick={onSwap} title="Zamień miejscem z innym regałem albo paletą">
              <ArrowLeftRightIcon data-icon="inline-start" />
              Zamień
            </Button>
          )}
          <Button variant="outline" size="sm" onClick={onDuplicate} title="Kopia obok (Ctrl+D)">
            <CopyPlusIcon data-icon="inline-start" />
            Duplikuj
          </Button>
          <Button variant="destructive" size="sm" onClick={onRemove} title="Usuń (Delete)">
            <Trash2Icon data-icon="inline-start" />
            Usuń
          </Button>
        </div>
      </div>
      {products > 0 && (
        <p className="rounded-lg bg-amber-100 p-2 text-xs text-amber-950 dark:bg-amber-950/60 dark:text-amber-100">
          Na półkach stoi {products} produktów. Usunięcie elementu zdejmie je razem z nim (po zapisie da się
          przywrócić).
        </p>
      )}
      <label className="grid gap-1 text-xs text-muted-foreground">
        Nazwa
        <input
          value={name}
          maxLength={60}
          onChange={(event) => setName(event.target.value)}
          onBlur={() => name.trim() && name.trim() !== element.name && onPatch({ name: name.trim() })}
          onKeyDown={(event) => event.key === 'Enter' && (event.target as HTMLInputElement).blur()}
          className={cn(fieldClass, 'text-foreground')}
        />
      </label>
      <div className="grid grid-cols-2 gap-2">
        <NumberField
          label="Długość"
          value={element.length}
          min={10}
          max={100000}
          suffix="cm"
          onCommit={(length) => onPatch({ length })}
        />
        <NumberField
          label="Szerokość"
          value={element.width}
          min={10}
          max={100000}
          suffix="cm"
          onCommit={(width) => onPatch({ width })}
        />
      </div>
      <div className="grid gap-1 text-xs text-muted-foreground">
        Obrót
        <div className="flex items-center gap-1">
          <Button
            variant="outline"
            size="icon-sm"
            onClick={() => onPatch({ rotation: (element.rotation + 345) % 360 })}
            aria-label="Obróć w lewo o 15°"
          >
            <RotateCcwIcon />
          </Button>
          <Button
            variant="outline"
            size="icon-sm"
            onClick={() => onPatch({ rotation: (element.rotation + 15) % 360 })}
            aria-label="Obróć w prawo o 15°"
          >
            <RotateCwIcon />
          </Button>
          <Button variant="outline" size="sm" onClick={() => onPatch({ rotation: (element.rotation + 90) % 360 })}>
            90° (R)
          </Button>
          <span className="ml-auto text-sm text-foreground tabular-nums">{element.rotation}°</span>
        </div>
      </div>
      {(element.kind === 'RACK' || element.kind === 'SPLIT_PALLET') && (
        <NumberField
          label={element.kind === 'RACK' ? 'Liczba półek' : 'Liczba części'}
          value={element.shelfCount}
          min={1}
          max={30}
          onCommit={(shelfCount) => onPatch({ shelfCount })}
        />
      )}
      {element.kind === 'ZONE' && (
        <div className="grid gap-1 text-xs text-muted-foreground">
          Kolor
          <div className="flex gap-1.5">
            {ZONE_COLORS.map((color) => (
              <button
                key={color}
                type="button"
                aria-label={`Kolor ${color}`}
                onClick={() => onPatch({ color })}
                className={cn(
                  'size-7 rounded-md border-2',
                  element.color === color ? 'border-foreground' : 'border-transparent',
                )}
                style={{ background: color }}
              />
            ))}
          </div>
        </div>
      )}
      {element.kind === 'AISLE' && (
        <>
          <NumberField
            label="Numer w obchodzie"
            value={element.routeOrder}
            min={0}
            max={999}
            onCommit={(routeOrder) => onPatch({ routeOrder })}
          />
          <div className="grid gap-1.5">
            <span className="text-xs text-muted-foreground">Regały i palety w alejce</span>
            <div className="flex flex-wrap gap-1.5">
              <Button variant="outline" size="sm" onClick={() => onArrange(null)} title="Jeden rząd, równe przerwy">
                <AlignHorizontalSpaceAroundIcon data-icon="inline-start" />
                Ułóż równo
              </Button>
              <Button variant="outline" size="sm" onClick={() => onArrange(0)} title="Jeden rząd, bez przerw">
                <AlignHorizontalJustifyStartIcon data-icon="inline-start" />
                Dosuń do siebie
              </Button>
            </div>
          </div>
          <SegmentsEditor aisle={element} segments={aisleSegments} all={draft.segments} onChange={onSegments} />
        </>
      )}
      {holdsProducts(element.kind) && (
        <>
          <label className="grid gap-1 text-xs text-muted-foreground">
            Alejka
            <select
              value={element.aisleId ?? ''}
              onChange={(event) => onPatch({ aisleId: event.target.value || null, segmentId: null })}
              className={cn(fieldClass, 'text-foreground')}
            >
              <option value="">Bez alejki (poza obchodem)</option>
              {aisles.map((aisle) => (
                <option key={aisle.id} value={aisle.id}>
                  {aisle.name}
                </option>
              ))}
            </select>
          </label>
          {element.aisleId && aisleSegments.length > 0 && (
            <label className="grid gap-1 text-xs text-muted-foreground">
              Odcinek alejki
              <select
                value={element.segmentId ?? ''}
                onChange={(event) => onPatch({ segmentId: event.target.value || null })}
                className={cn(fieldClass, 'text-foreground')}
              >
                <option value="">Bez odcinka</option>
                {aisleSegments.map((segment) => (
                  <option key={segment.id} value={segment.id}>
                    {segment.name}
                  </option>
                ))}
              </select>
            </label>
          )}
          {element.aisleId && (
            <NumberField
              label="Kolejność w alejce"
              value={element.routeOrder}
              min={0}
              max={999}
              onCommit={(routeOrder) => onPatch({ routeOrder })}
            />
          )}
        </>
      )}
      <p className="text-xs text-muted-foreground">
        Przeciągnij element, żeby go przesunąć: sam wyrówna się do krawędzi i środków innych (różowe linie, Alt
        wyłącza). Róg zmienia rozmiar, strzałki przesuwają o 10 cm (z Shift o 50 cm), Ctrl+C / Ctrl+V kopiuje obok.
      </p>
    </div>
  )
}

/** Odcinki alejki: długa alejka podzielona np. na dostawców, każdy odcinek wysyła się na kolektor osobno. */
function SegmentsEditor({
  aisle,
  segments,
  all,
  onChange,
}: {
  aisle: MapElementView
  segments: AisleSegment[]
  all: AisleSegment[]
  onChange: (segments: AisleSegment[]) => void
}) {
  const rename = (id: string, name: string) =>
    onChange(all.map((segment) => (segment.id === id ? { ...segment, name } : segment)))
  return (
    <div className="grid gap-2">
      <div className="flex items-center justify-between">
        <span className="text-xs text-muted-foreground">Odcinki alejki</span>
        <Button
          variant="outline"
          size="xs"
          onClick={() =>
            onChange([
              ...all,
              {
                id: crypto.randomUUID(),
                aisleId: aisle.id,
                name: `${aisle.name} – odcinek ${segments.length + 1}`,
                position: segments.length + 1,
              },
            ])
          }
        >
          <PlusIcon data-icon="inline-start" />
          Odcinek
        </Button>
      </div>
      {segments.length === 0 ? (
        <p className="text-xs text-muted-foreground">
          Długą alejkę podziel na odcinki (np. jeden pas = jeden dostawca). Regał przypisujesz do odcinka w jego
          ustawieniach.
        </p>
      ) : (
        <ul className="grid gap-1.5">
          {segments.map((segment) => (
            <li key={segment.id} className="flex items-center gap-1.5">
              <span className="w-5 text-center text-xs text-muted-foreground tabular-nums">{segment.position}</span>
              <SegmentName value={segment.name} onCommit={(name) => rename(segment.id, name)} />
              <Button
                variant="ghost"
                size="icon-xs"
                aria-label="Usuń odcinek"
                onClick={() =>
                  onChange(
                    all
                      .filter((candidate) => candidate.id !== segment.id)
                      .map((candidate) =>
                        candidate.aisleId === aisle.id && candidate.position > segment.position
                          ? { ...candidate, position: candidate.position - 1 }
                          : candidate,
                      ),
                  )
                }
              >
                <XIcon />
              </Button>
            </li>
          ))}
        </ul>
      )}
    </div>
  )
}

function SegmentName({ value, onCommit }: { value: string; onCommit: (name: string) => void }) {
  const [text, setText] = useState(value)
  useChangeEffect(() => setText(value), [value])
  return (
    <input
      value={text}
      maxLength={60}
      onChange={(event) => setText(event.target.value)}
      onBlur={() => text.trim() && text.trim() !== value && onCommit(text.trim())}
      className={cn(fieldClass, 'h-7')}
      aria-label="Nazwa odcinka"
    />
  )
}
