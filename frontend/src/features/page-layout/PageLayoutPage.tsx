import { useEffect, useState } from 'react'
import { HistoryIcon, PlusIcon, RotateCcwIcon, Trash2Icon } from 'lucide-react'
import { useBlocker, useSearchParams } from 'react-router'
import { toast } from 'sonner'

import { FullPageMessage } from '@/components/FullPageMessage'
import {
  arrangeGroups,
  groupIcon,
  useDefaultItems,
  useLayoutContent,
  withOverride,
} from '@/components/layout/navigation'
import { LoadingPanel } from '@/components/LoadingPanel'
import { PageHeader } from '@/components/PageHeader'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { useCurrentUser } from '@/features/auth/api'
import { useSaveLayout, useUndoLayout } from '@/features/page-layout/api'
import { ALWAYS_VISIBLE_GROUP, ALWAYS_VISIBLE_ITEM, type ArrangedGroup } from '@/features/page-layout/arrange'
import {
  addGroup,
  editGroup,
  editItem,
  editSections,
  moveItem,
  normalized,
  orderGroups,
  removeGroup,
  sameLayout,
} from '@/features/page-layout/draft'
import { type Entry, EntryDialog } from '@/features/page-layout/EntryDialog'
import { GroupList } from '@/features/page-layout/GroupList'
import { HistoryDialog } from '@/features/page-layout/HistoryDialog'
import { SectionBoard } from '@/features/page-layout/SectionBoard'
import { EMPTY_LAYOUT, type LayoutContent, type LayoutOverride } from '@/features/page-layout/types'
import { useStores } from '@/features/settings/api'
import { storeLabel, useCurrentStore } from '@/features/stores/current-store'
import { usePermissionCategories } from '@/features/tools/categories'
import { ApiError } from '@/lib/api'
import type { StoreSummary } from '@/lib/types'
import { isSwitchingWindow } from '@/lib/window-switch'

/** Wygląd i nazwy: menu boczne i kafelki kategorii. Zmiany widać u innych dopiero po zapisie. */
export function PageLayoutPage() {
  const store = useCurrentStore()
  const categories = usePermissionCategories()
  if (!store) {
    return (
      <>
        <PageHeader title="Wygląd i nazwy" />
        <FullPageMessage title="Brak sklepu" description="Wygląd ustawia się w sklepie." inline />
      </>
    )
  }
  // Nazwy części modułów przychodzą z serwera: bez nich edytor wziąłby je za usunięte.
  if (!categories.data) return <LoadingPanel />
  return <LayoutEditor key={store.id} store={store} />
}

function LayoutEditor({ store }: { store: StoreSummary }) {
  const me = useCurrentUser()
  const saved = useLayoutContent(me)
  const defaultItem = useDefaultItems()
  const [draft, setDraft] = useState<LayoutContent | null>(null)
  const content = draft ?? saved
  const dirty = draft !== null && !sameLayout(draft, saved)
  const [params, setParams] = useSearchParams()
  const [entry, setEntry] = useState<Entry | null>(null)
  const [historyOpen, setHistoryOpen] = useState(false)
  const [confirmAll, setConfirmAll] = useState(false)
  const save = useSaveLayout()
  const undo = useUndoLayout()

  const groups = arrangeGroups(content)
  const selected = groups.find(({ key }) => key === params.get('kategoria')) ?? groups[0]
  const select = (key: string) => setParams({ kategoria: key }, { replace: true })

  const blocker = useBlocker(
    ({ currentLocation, nextLocation }) =>
      dirty && !isSwitchingWindow() && currentLocation.pathname !== nextLocation.pathname,
  )
  useEffect(() => {
    if (!dirty) return
    const warn = (event: BeforeUnloadEvent) => event.preventDefault()
    window.addEventListener('beforeunload', warn)
    return () => window.removeEventListener('beforeunload', warn)
  }, [dirty])

  const tileOf = (key: string) => {
    const item = defaultItem(key)
    const own = content.items[key]
    return item && { ...withOverride(item, own), hidden: own?.hidden === true }
  }
  // Kategoria z jednym modułem (Czat, Dokumenty) ma w menu nazwę i ikonę tego modułu, więc zmienia się moduł.
  const onlyItem = (group: ArrangedGroup) => {
    const keys = group.sections.flatMap((section) => section.items)
    return !group.custom && keys.length === 1 ? tileOf(keys[0]) : null
  }
  const groupLabel = (group: ArrangedGroup) => onlyItem(group)?.label ?? group.label

  const openItem = (key: string, group: string, section: number) => {
    const defaults = defaultItem(key)
    if (!defaults) return
    setEntry({
      kind: 'item',
      key,
      defaults,
      own: content.items[key] ?? {},
      canHide: key !== ALWAYS_VISIBLE_ITEM,
      place: { group, section },
    })
  }
  const openGroup = (key: string) => {
    const group = groups.find((candidate) => candidate.key === key)!
    const single = onlyItem(group)
    if (single) {
      const section = group.sections.findIndex(({ items }) => items.includes(single.key))
      return openItem(single.key, key, section)
    }
    const own = content.groups.find((candidate) => candidate.key === key) ?? { key }
    const base = arrangeGroups(EMPTY_LAYOUT).find((candidate) => candidate.key === key)
    setEntry({
      kind: 'group',
      key,
      defaults: {
        label: base?.label ?? group.label,
        description: base?.description ?? '',
        icon: groupIcon({ key }),
      },
      own,
      canHide: key !== ALWAYS_VISIBLE_GROUP,
    })
  }
  const saveEntry = (target: Entry, own: LayoutOverride, place: Entry['place']) => {
    setEntry(null)
    if (target.kind === 'group') {
      // Własna kategoria nie ma nazwy domyślnej: wyczyszczone pole zostawia dotychczasową.
      const custom = groups.find(({ key }) => key === target.key)?.custom
      return setDraft(editGroup(content, target.key, custom ? { ...own, label: own.label ?? target.own.label } : own))
    }
    const named = editItem(content, target.key, own)
    const from = target.place
    if (!from || !place || (from.group === place.group && from.section === place.section)) return setDraft(named)
    setDraft(moveItem(named, target.key, from.group, { ...place, index: Number.MAX_SAFE_INTEGER }))
  }

  const add = () => {
    const added = addGroup(content, 'Nowa kategoria')
    setDraft(added.content)
    select(added.key)
  }
  const remove = (group: ArrangedGroup) => {
    setDraft(removeGroup(content, group.key))
    toast.success(`Usunięto kategorię: ${group.label}. Jej moduły wróciły na swoje miejsca.`, {
      action: { label: 'Cofnij', onClick: () => setDraft(content) },
    })
  }

  const submit = (storeId: string | null) =>
    save.mutate(
      { storeId, content: normalized(content) },
      {
        onSuccess: ([version]) => {
          setDraft(null)
          setConfirmAll(false)
          toast.success(
            storeId ? `Zapisano wygląd w sklepie ${store.number}` : 'Zapisano wygląd we wszystkich sklepach',
            {
              action: {
                label: 'Cofnij',
                onClick: () =>
                  undo.mutate(version.id, {
                    onSuccess: () => toast.success('Cofnięto zapis. Wrócił poprzedni wygląd.'),
                    onError: (error) => toast.error(messageOf(error, 'Nie udało się cofnąć zapisu')),
                  }),
              },
            },
          )
        },
        onError: (error) => toast.error(messageOf(error, 'Nie udało się zapisać wyglądu')),
      },
    )

  const count = selected.sections.reduce((sum, section) => sum + section.items.length, 0)

  return (
    <>
      <PageHeader
        title="Wygląd i nazwy"
        description={`Menu i kafelki w sklepie ${storeLabel(store)}. Zmiany widać dopiero po zapisie.`}
        actions={
          <>
            <Button variant="outline" onClick={() => setHistoryOpen(true)}>
              <HistoryIcon />
              Historia
            </Button>
            <Button
              variant="outline"
              disabled={sameLayout(content, EMPTY_LAYOUT)}
              onClick={() => setDraft(EMPTY_LAYOUT)}
            >
              <RotateCcwIcon />
              Domyślny wygląd
            </Button>
          </>
        }
      />

      <div className="grid items-start gap-6 lg:grid-cols-[20rem_1fr]">
        <section
          aria-labelledby="layout-menu"
          className="grid gap-3 lg:sticky lg:top-[calc(var(--chrome-top)+1rem)] lg:max-h-[calc(100svh-var(--chrome-top)-2rem)] lg:overflow-y-auto"
        >
          <div className="flex items-center justify-between gap-2">
            <h2 id="layout-menu" className="text-base font-semibold">
              Menu boczne
            </h2>
            <Button variant="outline" size="sm" onClick={add}>
              <PlusIcon />
              Dodaj kategorię
            </Button>
          </div>
          <GroupList
            groups={groups.map((group) => {
              const single = onlyItem(group)
              return {
                key: group.key,
                label: single?.label ?? group.label,
                icon: single?.icon ?? groupIcon(group),
                hidden: group.hidden || single?.hidden === true,
                count: group.sections.reduce((sum, section) => sum + section.items.length, 0),
              }
            })}
            selected={selected.key}
            onSelect={select}
            onOrder={(keys) => setDraft(orderGroups(content, keys))}
            onEdit={openGroup}
          />
        </section>

        <section aria-labelledby="layout-tiles" className="grid min-w-0 gap-4">
          <div className="flex flex-wrap items-start justify-between gap-3">
            <div className="min-w-0">
              <h2 id="layout-tiles" className="text-base font-semibold">
                {groupLabel(selected)}
              </h2>
              <p className="max-w-2xl text-sm text-muted-foreground">
                {count === 0
                  ? 'Kategoria bez modułów nie pokazuje się w menu. Otwórz moduł ołówkiem i wybierz dla niego tę kategorię.'
                  : count === 1
                    ? 'Jeden moduł: menu prowadzi prosto do niego, bez strony z kafelkami.'
                    : selected.description}
              </p>
            </div>
            {selected.custom && (
              <Button variant="outline" onClick={() => remove(selected)}>
                <Trash2Icon />
                Usuń kategorię
              </Button>
            )}
          </div>
          <SectionBoard
            key={selected.key}
            sections={selected.sections}
            tileOf={tileOf}
            onChange={(sections) => setDraft(editSections(content, selected.key, () => sections))}
            onEdit={(key, section) => openItem(key, selected.key, section)}
          />
        </section>
      </div>

      {dirty && (
        <div className="sticky bottom-4 z-10 mt-6 flex flex-wrap items-center gap-2 rounded-2xl glass-float p-3 mr-(--chat-dock,0rem)">
          <p className="mr-auto px-1 font-medium">Niezapisane zmiany</p>
          <Button variant="ghost" disabled={save.isPending} onClick={() => setDraft(null)}>
            Odrzuć
          </Button>
          <Button variant="outline" disabled={save.isPending} onClick={() => setConfirmAll(true)}>
            Nadpisz we wszystkich sklepach
          </Button>
          <Button disabled={save.isPending} onClick={() => submit(store.id)}>
            Zapisz w sklepie {store.number}
          </Button>
        </div>
      )}
      {!dirty && (
        <div className="mt-6">
          <Button variant="outline" onClick={() => setConfirmAll(true)}>
            Ten wygląd we wszystkich sklepach
          </Button>
        </div>
      )}

      <EntryDialog
        entry={entry}
        groups={groups}
        groupLabel={groupLabel}
        onClose={() => setEntry(null)}
        onSave={saveEntry}
      />
      <HistoryDialog
        open={historyOpen}
        onOpenChange={setHistoryOpen}
        onRestore={(version) => {
          setDraft(version.content)
          setHistoryOpen(false)
          toast.success('Wczytano wersję z historii. Sprawdź ją i zapisz.')
        }}
      />
      <ConfirmAllDialog
        open={confirmAll}
        pending={save.isPending}
        onOpenChange={setConfirmAll}
        onConfirm={() => submit(null)}
      />
      <Dialog open={blocker.state === 'blocked'} onOpenChange={(open) => !open && blocker.reset?.()}>
        <DialogContent className="gap-4 p-6 sm:max-w-md">
          <DialogHeader>
            <DialogTitle className="text-lg">Wyjść bez zapisu?</DialogTitle>
            <DialogDescription>Zmiany w menu i na kafelkach nie są jeszcze zapisane.</DialogDescription>
          </DialogHeader>
          <div className="flex flex-col-reverse gap-2 sm:flex-row sm:justify-end">
            <Button variant="outline" onClick={() => blocker.reset?.()}>
              Zostań
            </Button>
            <Button variant="destructive" onClick={() => blocker.proceed?.()}>
              Wyjdź bez zapisu
            </Button>
          </div>
        </DialogContent>
      </Dialog>
    </>
  )
}

const messageOf = (error: unknown, fallback: string) => (error instanceof ApiError ? error.message : fallback)

/** Nadpisanie jest jednorazowe: potem każdy sklep można dalej zmieniać osobno. */
function ConfirmAllDialog({
  open,
  pending,
  onOpenChange,
  onConfirm,
}: {
  open: boolean
  pending: boolean
  onOpenChange: (open: boolean) => void
  onConfirm: () => void
}) {
  const stores = useStores()
  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent className="gap-4 p-6 sm:max-w-md">
        <DialogHeader>
          <DialogTitle className="text-lg">Nadpisać wygląd we wszystkich sklepach?</DialogTitle>
          <DialogDescription>
            Te sklepy stracą własny wygląd i dostaną ten. Zaczną od niego też nowe sklepy. Zapis da się cofnąć w
            Historii.
          </DialogDescription>
        </DialogHeader>
        {stores.data ? (
          <ul className="max-h-60 overflow-y-auto rounded-xl border px-3 py-1">
            {stores.data.map((store) => (
              <li key={store.id} className="py-1.5">
                {storeLabel(store)}
                {!store.active && <span className="text-muted-foreground"> · nieaktywny</span>}
              </li>
            ))}
          </ul>
        ) : stores.isError ? (
          <p className="text-sm text-destructive">Nie udało się pobrać listy sklepów.</p>
        ) : (
          <LoadingPanel />
        )}
        <div className="flex flex-col-reverse gap-2 sm:flex-row sm:justify-end">
          <Button variant="outline" onClick={() => onOpenChange(false)}>
            Anuluj
          </Button>
          <Button disabled={pending || !stores.data} onClick={onConfirm}>
            Nadpisz wszędzie
          </Button>
        </div>
      </DialogContent>
    </Dialog>
  )
}
