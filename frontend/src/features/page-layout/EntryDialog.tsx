import { useState } from 'react'
import type { LucideIcon } from 'lucide-react'

import { Form, FormActions, SelectField, SwitchField, TextareaField, TextField } from '@/components/form'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import type { ArrangedGroup } from '@/features/page-layout/arrange'
import { IconPicker } from '@/features/page-layout/IconPicker'
import type { LayoutOverride } from '@/features/page-layout/types'

export type Entry = {
  kind: 'group' | 'item'
  key: string
  /** Nazwa, opis i ikona z aplikacji; puste pole w formularzu wraca do nich. */
  defaults: { label: string; description: string; icon: LucideIcon }
  own: LayoutOverride
  canHide: boolean
  /** Gdzie stoi moduł; kategoria nie ma miejsca do wyboru. */
  place?: { group: string; section: number }
}

type Props = {
  entry: Entry | null
  groups: ArrangedGroup[]
  groupLabel: (group: ArrangedGroup) => string
  onClose: () => void
  onSave: (entry: Entry, own: LayoutOverride, place: Entry['place']) => void
}

/** Nazwa, opis, ikona i miejsce kategorii albo modułu. Trafia do szkicu, zapisuje go dopiero „Zapisz” na stronie. */
export function EntryDialog({ entry, onClose, ...props }: Props) {
  return (
    <Dialog open={entry !== null} onOpenChange={(open) => !open && onClose()}>
      <DialogContent className="gap-5 p-6 sm:max-w-lg">
        {entry && <EntryForm key={entry.key} entry={entry} onClose={onClose} {...props} />}
      </DialogContent>
    </Dialog>
  )
}

function EntryForm({ entry, groups, groupLabel, onClose, onSave }: Props & { entry: Entry }) {
  const { defaults } = entry
  const [label, setLabel] = useState(entry.own.label ?? defaults.label)
  const [description, setDescription] = useState(entry.own.description ?? defaults.description)
  const [icon, setIcon] = useState(entry.own.icon)
  const [hidden, setHidden] = useState(entry.own.hidden === true)
  const [place, setPlace] = useState(entry.place)
  const sections = groups.find((group) => group.key === place?.group)?.sections ?? []

  const changed = (value: string, original: string) => {
    const text = value.trim()
    return text && text !== original ? text : undefined
  }
  const submit = (event: React.FormEvent) => {
    event.preventDefault()
    onSave(
      entry,
      {
        label: changed(label, defaults.label),
        description: changed(description, defaults.description),
        icon,
        hidden: hidden || undefined,
      },
      place,
    )
  }
  const reset = () => {
    setLabel(defaults.label)
    setDescription(defaults.description)
    setIcon(undefined)
  }

  return (
    <>
      <DialogHeader>
        <DialogTitle className="text-lg">{entry.own.label ?? defaults.label}</DialogTitle>
        <DialogDescription>
          {entry.kind === 'group'
            ? 'Nazwa i opis kategorii: w menu i nad jej kafelkami.'
            : 'Ta sama nazwa i opis są w menu, na kafelku i w nagłówku strony.'}
        </DialogDescription>
      </DialogHeader>
      <Form onSubmit={submit}>
        <TextField label="Nazwa" maxLength={60} value={label} onChange={(event) => setLabel(event.target.value)} />
        <TextareaField
          label="Opis"
          rows={3}
          maxLength={300}
          value={description}
          onChange={(event) => setDescription(event.target.value)}
        />
        {place && (
          <div className="grid gap-4 sm:grid-cols-2">
            <SelectField
              label="Kategoria"
              options={groups.map((group) => ({ value: group.key, label: groupLabel(group) }))}
              value={place.group}
              onChange={(group) => setPlace(group === entry.place?.group ? entry.place : { group, section: 0 })}
            />
            <SelectField
              label="Sekcja"
              options={
                sections.length
                  ? sections.map((section, index) => ({ value: String(index), label: section.title ?? 'Bez nazwy' }))
                  : [{ value: '0', label: 'Bez nazwy' }]
              }
              value={String(place.section)}
              onChange={(section) => setPlace({ ...place, section: Number(section) })}
            />
          </div>
        )}
        <IconPicker value={icon} defaultIcon={defaults.icon} onChange={setIcon} />
        {entry.canHide && (
          <SwitchField
            label="Ukryj"
            description="Znika z menu i kafelków. Dostęp się nie zmienia: kto ma uprawnienie, wejdzie z linku."
            checked={hidden}
            onCheckedChange={setHidden}
          />
        )}
        <FormActions>
          <Button type="button" variant="ghost" onClick={reset} className="sm:mr-auto">
            Domyślna nazwa i ikona
          </Button>
          <Button type="button" variant="outline" onClick={onClose}>
            Anuluj
          </Button>
          <Button type="submit">Gotowe</Button>
        </FormActions>
      </Form>
    </>
  )
}
