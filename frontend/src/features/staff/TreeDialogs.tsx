import { useState } from 'react'
import { CheckIcon, UserRoundXIcon } from 'lucide-react'

import { FormActions, SearchableSelectField, TextField } from '@/components/form'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { departmentOf, type LeaderRole, parentsFor } from '@/features/staff/tree'
import { matchesSearch } from '@/lib/search'
import type { StaffTreeNode, StaffTreePerson } from '@/lib/types'
import { cn } from '@/lib/utils'

/** Wybór lidera albo zastępcy: najpierw osoby z działu, potem reszta sklepu. Klik w osobę zapisuje. */
export function PersonDialog({
  department,
  role,
  nodes,
  people,
  open,
  onClose,
  onChoose,
}: {
  department: StaffTreeNode | undefined
  role: LeaderRole
  nodes: StaffTreeNode[]
  people: StaffTreePerson[]
  open: boolean
  onClose: () => void
  onChoose: (personId: string | null) => void
}) {
  return (
    <Dialog open={open} onOpenChange={(next) => !next && onClose()}>
      <DialogContent className="gap-4 p-6 sm:max-w-md">
        {department && (
          <PersonList
            key={`${department.id}:${role}`}
            department={department}
            role={role}
            nodes={nodes}
            people={people}
            onChoose={(personId) => {
              onChoose(personId)
              onClose()
            }}
          />
        )}
      </DialogContent>
    </Dialog>
  )
}

function PersonList({
  department,
  role,
  nodes,
  people,
  onChoose,
}: {
  department: StaffTreeNode
  role: LeaderRole
  nodes: StaffTreeNode[]
  people: StaffTreePerson[]
  onChoose: (personId: string | null) => void
}) {
  const [query, setQuery] = useState('')
  const chosen = role === 'leader' ? department.leaderId : department.deputyId
  const own = new Set(
    nodes
      .filter((node) => node.kind === 'POSITION' && departmentOf(nodes, node).id === department.id)
      .map((node) => node.id),
  )
  const found = people.filter((person) => matchesSearch([person.name, person.positionName], query))
  const groups = [
    { title: department.name, people: found.filter((person) => own.has(person.positionId)) },
    { title: 'Pozostali', people: found.filter((person) => !own.has(person.positionId)) },
  ].filter((group) => group.people.length > 0)

  return (
    <>
      <DialogHeader>
        <DialogTitle className="text-lg">
          {role === 'leader' ? 'Lider' : 'Zastępca lidera'}: {department.name}
        </DialogTitle>
        <DialogDescription>Jedna osoba może prowadzić kilka działów. Uprawnienia się nie zmieniają.</DialogDescription>
      </DialogHeader>
      <TextField
        label="Szukaj osoby"
        autoComplete="off"
        autoFocus
        value={query}
        onChange={(event) => setQuery(event.target.value)}
        onKeyDown={(event) => {
          if (event.key === 'Enter' && query.trim() && groups[0]) onChoose(groups[0].people[0].id)
        }}
      />
      <div className="-mx-2 max-h-80 overflow-y-auto overscroll-contain">
        {groups.length === 0 && (
          <p className="px-2 py-6 text-center text-sm text-muted-foreground">
            {people.length === 0 ? 'Sklep nie ma jeszcze pracowników.' : 'Nie ma takiej osoby.'}
          </p>
        )}
        {groups.map((group) => (
          <section key={group.title} aria-label={group.title} className="mb-2">
            <h3 className="px-2 py-1 text-xs font-medium text-muted-foreground">{group.title}</h3>
            <ul>
              {group.people.map((person) => (
                <li key={person.id}>
                  <button
                    type="button"
                    aria-pressed={person.id === chosen}
                    onClick={() => onChoose(person.id)}
                    className={cn(
                      'flex min-h-11 w-full items-center gap-3 rounded-lg px-2 py-1.5 text-left outline-none hover:bg-muted focus-visible:ring-3 focus-visible:ring-ring/50',
                      person.id === chosen && 'bg-muted',
                    )}
                  >
                    <span className="min-w-0 flex-1">
                      <span className="block truncate text-sm font-medium">{person.name}</span>
                      <span className="block truncate text-xs text-muted-foreground">{person.positionName}</span>
                    </span>
                    {person.id === chosen && <CheckIcon className="size-4 shrink-0" />}
                  </button>
                </li>
              ))}
            </ul>
          </section>
        ))}
      </div>
      {chosen && (
        <Button variant="outline" size="lg" onClick={() => onChoose(null)}>
          <UserRoundXIcon />
          {role === 'leader' ? 'Dział bez lidera' : 'Dział bez zastępcy'}
        </Button>
      )}
    </>
  )
}

const TOP = 'top'

/** „Przenieś pod…”: nowy przełożony działu albo stanowiska z listy. */
export function MoveDialog({
  node,
  nodes,
  open,
  onClose,
  onChoose,
}: {
  node: StaffTreeNode | undefined
  nodes: StaffTreeNode[]
  open: boolean
  onClose: () => void
  onChoose: (parentId: string | null) => void
}) {
  return (
    <Dialog open={open} onOpenChange={(next) => !next && onClose()}>
      <DialogContent className="gap-5 p-6 sm:max-w-md">
        {node && <MoveForm key={node.id} node={node} nodes={nodes} onClose={onClose} onChoose={onChoose} />}
      </DialogContent>
    </Dialog>
  )
}

function MoveForm({
  node,
  nodes,
  onClose,
  onChoose,
}: {
  node: StaffTreeNode
  nodes: StaffTreeNode[]
  onClose: () => void
  onChoose: (parentId: string | null) => void
}) {
  const [parent, setParent] = useState(node.parentId ?? TOP)
  const options = [
    ...(node.kind === 'DEPARTMENT' ? [{ value: TOP, label: 'Najwyższy poziom' }] : []),
    ...parentsFor(nodes, node).map((candidate) => ({
      value: candidate.id,
      label: candidate.kind === 'DEPARTMENT' && node.kind === 'POSITION' ? `Dział ${candidate.name}` : candidate.name,
    })),
  ]
  return (
    <>
      <DialogHeader>
        <DialogTitle className="text-lg">Przenieś: {node.name}</DialogTitle>
        <DialogDescription>
          {node.kind === 'DEPARTMENT'
            ? 'Dział przechodzi razem ze wszystkim, co jest pod nim.'
            : 'Stanowisko zostaje w swoim dziale. Do innego działu przeniesiesz je w „Działy i stanowiska”.'}
        </DialogDescription>
      </DialogHeader>
      <SearchableSelectField label="Stoi pod" options={options} value={parent} onChange={setParent} />
      <FormActions>
        <Button variant="outline" size="lg" onClick={onClose}>
          Anuluj
        </Button>
        <Button
          size="lg"
          onClick={() => {
            onChoose(parent === TOP ? null : parent)
            onClose()
          }}
        >
          Przenieś
        </Button>
      </FormActions>
    </>
  )
}
