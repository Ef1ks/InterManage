import { useState } from 'react'
import { CircleCheckIcon } from 'lucide-react'

import { SegmentedField } from '@/components/form/segmented-field'
import { Button } from '@/components/ui/button'
import { DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { isActive } from '@/features/agent-macros/api'
import { RemoteMacroButton, RemoteMacroStatus, useRemoteMacro } from '@/features/agent-macros/RemoteMacro'
import type { AgentComputer } from '@/lib/types'

/** Wydruk protokołu z Mercalys: liczba kopii, `0` = bez wydruku; zapamiętany w przeglądarce. */
type Copies = '0' | '1' | '2' | '3'
const COPIES_KEY = 'intermanage.protocolCopies'
const COPIES_OPTIONS: { value: Copies; label: string }[] = [
  { value: '0', label: 'Bez wydruku' },
  { value: '1', label: '1 kopia' },
  { value: '2', label: '2 kopie' },
  { value: '3', label: '3 kopie' },
]

function readCopies(): Copies {
  const value = localStorage.getItem(COPIES_KEY)
  return COPIES_OPTIONS.some((option) => option.value === value) ? (value as Copies) : '1'
}

/**
 * Zapisany protokół i jego makro. Osobny stan dla każdego pliku (`key`), więc wynik poprzedniego makra nie zostaje przy
 * nowym protokole.
 */
export function SavedProtocolPanel({
  storeId,
  saved,
  computers,
  onClose,
}: {
  storeId: string
  saved: { fileName: string; label: string }
  computers: AgentComputer[]
  onClose: () => void
}) {
  const [copies, setCopies] = useState<Copies>(readCopies)
  const remote = useRemoteMacro(storeId, {
    matches: (job) => job.kind === 'PROTOCOL' && job.reference === saved.fileName,
  })
  // Makro się nie udało (np. nikt go nie podjął): ten sam plik można zlecić jeszcze raz.
  const canRetry = remote.job !== null && !isActive(remote.job) && remote.job.status !== 'DONE'

  const runMacro = (agentId?: string) => {
    localStorage.setItem(COPIES_KEY, copies)
    void remote.run({ macro: 'protocol', fileName: saved.fileName, copies: Number(copies), agentId })
  }

  return (
    <>
      <DialogHeader>
        <DialogTitle>Wprowadzić protokół w Mercalys?</DialogTitle>
        <DialogDescription>
          Protokół „{saved.label}” jest zapisany w folderze. Komputer sklepu może go teraz utworzyć w Protokół -
          obsługa, wczytać plik, zakończyć i wydrukować.
        </DialogDescription>
      </DialogHeader>
      <p className="flex items-center gap-2 text-sm text-muted-foreground">
        <CircleCheckIcon aria-hidden className="size-4 shrink-0 text-success" />
        <span className="truncate">{saved.fileName}</span>
      </p>
      {remote.job ? (
        <RemoteMacroStatus job={remote.job} onCancel={remote.cancel} onClose={remote.close} />
      ) : (
        <div className="space-y-2">
          <p className="text-sm font-medium">Wydruk po zakończeniu</p>
          <SegmentedField label="Wydruk po zakończeniu" options={COPIES_OPTIONS} value={copies} onChange={setCopies} />
        </div>
      )}
      <div className="flex flex-wrap justify-end gap-2">
        <Button variant="outline" onClick={onClose}>
          {remote.job ? 'Zamknij' : 'Nie teraz'}
        </Button>
        {(!remote.job || canRetry) && (
          <RemoteMacroButton
            computers={computers}
            label={canRetry ? 'Spróbuj ponownie' : 'Wprowadź w Mercalys'}
            busy={remote.busy}
            disabled={remote.busy}
            onRun={runMacro}
          />
        )}
      </div>
    </>
  )
}
