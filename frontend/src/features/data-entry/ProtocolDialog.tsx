import { useState } from 'react'
import { CircleCheckIcon, FileOutputIcon, SettingsIcon, TriangleAlertIcon } from 'lucide-react'
import { Link } from 'react-router'
import { toast } from 'sonner'

import { SegmentedField } from '@/components/form/segmented-field'
import { SavedFolder } from '@/components/SavedFolder'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { isActive, useAgentComputers } from '@/features/agent-macros/api'
import { RemoteMacroButton, RemoteMacroStatus, useRemoteMacro } from '@/features/agent-macros/RemoteMacro'
import { useCan } from '@/features/auth/api'
import { storeSettingsPaths } from '@/features/store-settings/paths'
import { ApiError, downloadPostedFile, fetchPostedFile } from '@/lib/api'
import { confirmSave } from '@/lib/cancel-window'
import { PROTOCOLS, useProtoFolder, useProtoSettings } from '@/lib/proto-files'
import { ensureFolderAccess, saveToFolder } from '@/lib/saved-folders'
import type { AgentComputer, ProtocolKind } from '@/lib/types'

export type ProtocolLine = { ean: string; quantity: number }

/** Zapisane protokoły w tej przeglądarce (per sklep): rodzaj, artykuły z ilościami i chwila zapisu. */
type SavedProtocol = { kind: ProtocolKind; signature: string; savedAt: number }

const SAVED_KEY = (storeId: string) => `intermanage.savedProtocols.${storeId}`
/** Tyle ostatnich zapisów pamiętamy; starsze niż tydzień i tak nie wracają. */
const SAVED_LIMIT = 50
const SAVED_DAYS = 7

/** Artykuły z ilościami bez względu na kolejność wierszy: ten sam protokół = ten sam podpis. */
function signatureOf(lines: ProtocolLine[]) {
  return lines
    .map((line) => `${line.ean.replace(/^0+/, '')}:${line.quantity}`)
    .sort()
    .join('|')
}

function readSaved(storeId: string): SavedProtocol[] {
  try {
    const value = JSON.parse(localStorage.getItem(SAVED_KEY(storeId)) ?? '[]') as SavedProtocol[]
    const after = Date.now() - SAVED_DAYS * 24 * 60 * 60 * 1000
    return Array.isArray(value) ? value.filter((entry) => entry.savedAt > after) : []
  } catch {
    return []
  }
}

function rememberSaved(storeId: string, entry: SavedProtocol) {
  try {
    const next = [entry, ...readSaved(storeId)].slice(0, SAVED_LIMIT)
    localStorage.setItem(SAVED_KEY(storeId), JSON.stringify(next))
  } catch {
    // Pełna albo wyłączona pamięć przeglądarki: bez ostrzeżenia przy ponownym zapisie.
  }
}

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

const savedWhen = (savedAt: number) =>
  new Date(savedAt).toLocaleString('pl-PL', { day: 'numeric', month: 'numeric', hour: '2-digit', minute: '2-digit' })

type Props = {
  storeId: string
  /** Artykuły z EAN-em i ilością różną od 0 (ze znakiem). */
  lines: ProtocolLine[]
  /** Artykuły pominięte, bo nie mają EAN-u albo ilości. */
  skipped: number
  open: boolean
  onOpenChange: (open: boolean) => void
}

/**
 * Wybór protokołu (PROTO1-PROTO6) z artykułów tabeli. Plik zapisuje się w folderze plików PROTO wybranym raz w
 * przeglądarce, skąd program sklepu sam go wczytuje; bez folderu (albo w przeglądarce bez tej funkcji) się pobiera.
 */
export function ProtocolDialog({ storeId, lines, skipped, open, onOpenChange }: Props) {
  const { data: settings } = useProtoSettings(storeId)
  const folder = useProtoFolder(storeId)
  const canEditSettings = useCanEditProtoSettings()
  const [pending, setPending] = useState<ProtocolKind | null>(null)
  // Ten sam protokół z tymi samymi artykułami był już zapisany: pytanie przed ponownym zapisem.
  const [repeat, setRepeat] = useState<{ kind: ProtocolKind; number: number; label: string; savedAt: number } | null>(
    null,
  )
  // Po zapisie w folderze: pytanie, czy wprowadzić protokół w Mercalys na komputerze sklepu i ile kopii wydrukować.
  const [saved, setSaved] = useState<{ fileName: string; label: string } | null>(null)
  const canRunMacro = useCan('DATA_ENTRY', 'VIEW')
  const { data: computers = [] } = useAgentComputers(storeId, open && canRunMacro)
  const macroReady = canRunMacro && computers.length > 0
  const visible = PROTOCOLS.filter((protocol) => !settings?.hiddenProtocols.includes(protocol.kind))

  const choose = (kind: ProtocolKind, number: number, label: string) => {
    const signature = signatureOf(lines)
    const earlier = readSaved(storeId).find((entry) => entry.kind === kind && entry.signature === signature)
    if (earlier) {
      setRepeat({ kind, number, label, savedAt: earlier.savedAt })
      return
    }
    void generate(kind, number, label)
  }

  const close = (next: boolean) => {
    if (!next) {
      setRepeat(null)
      setSaved(null)
    }
    onOpenChange(next)
  }

  const generate = async (kind: ProtocolKind, number: number, label: string) => {
    setRepeat(null)
    setPending(kind)
    try {
      // Zgoda na zapis w folderze tylko zaraz po kliknięciu, zanim cokolwiek pójdzie do serwera.
      const folderReady = await ensureFolderAccess(folder.key)
      // Program sklepu wczytuje plik od razu, więc 2 s na „Cofnij” w toaście „Zapisane”.
      if (!(await confirmSave())) return
      const path = `/stores/${storeId}/data-entry/protocols/${kind}`
      const fallbackName = `PROTO${number}.Traite0`
      if (!folderReady) {
        await downloadPostedFile(path, { lines }, fallbackName)
        toast.success('Pobrano protokół', { description: 'Folder protokołów nie jest wybrany w tej przeglądarce.' })
      } else {
        const { fileName, blob } = await fetchPostedFile(path, { lines }, fallbackName)
        await saveToFolder(folder.key, fileName, blob)
        toast.success('Zapisano protokół')
        rememberSaved(storeId, { kind, signature: signatureOf(lines), savedAt: Date.now() })
        // Plik w folderze: makro na komputerze sklepu może go wczytać do Mercalys (tylko plik ze znacznikiem).
        if (macroReady && /^PROTO[1-6]_\d{8}_\d{6}_IM[A-Z0-9]{6}_/.test(fileName)) {
          setSaved({ fileName, label })
          return
        }
        onOpenChange(false)
        return
      }
      rememberSaved(storeId, { kind, signature: signatureOf(lines), savedAt: Date.now() })
      onOpenChange(false)
    } catch (error) {
      toast.error(error instanceof ApiError ? error.message : 'Nie udało się wygenerować protokołu')
    } finally {
      setPending(null)
    }
  }

  return (
    <Dialog open={open} onOpenChange={close}>
      <DialogContent className="gap-5 p-6 sm:max-w-lg">
        {saved ? (
          <SavedProtocolPanel
            key={saved.fileName}
            storeId={storeId}
            saved={saved}
            computers={computers}
            onClose={() => close(false)}
          />
        ) : (
          <>
            <DialogHeader>
              <DialogTitle>Wygeneruj protokół</DialogTitle>
              <DialogDescription>
                {lines.length} {lines.length === 1 ? 'artykuł' : 'artykułów'} z ilością (ujemne ze znakiem minus).
                {skipped > 0 && ` Bez EAN-u albo ilości: ${skipped}, nie trafią do pliku.`}
              </DialogDescription>
            </DialogHeader>

            {repeat && (
              <div
                role="alert"
                className="space-y-3 rounded-lg border border-amber-300 bg-amber-100 p-3 text-sm text-amber-950 dark:border-amber-800 dark:bg-amber-950/60 dark:text-amber-100"
              >
                <p className="flex gap-2">
                  <TriangleAlertIcon aria-hidden className="mt-0.5 size-4 shrink-0" />
                  <span>
                    Ten protokół ({repeat.label}) z tymi samymi artykułami i ilościami zapisano już{' '}
                    {savedWhen(repeat.savedAt)}. Ponowny zapis wprowadzi te ilości do programu sklepu drugi raz. Zapisać
                    ponownie?
                  </span>
                </p>
                <div className="flex justify-end gap-2">
                  <Button variant="outline" size="sm" onClick={() => setRepeat(null)}>
                    Nie zapisuj
                  </Button>
                  <Button size="sm" onClick={() => void generate(repeat.kind, repeat.number, repeat.label)}>
                    Zapisz ponownie
                  </Button>
                </div>
              </div>
            )}

            {visible.length === 0 ? (
              <p className="text-sm text-muted-foreground">Wszystkie protokoły są ukryte w ustawieniach sklepu.</p>
            ) : (
              <div className="grid gap-2 sm:grid-cols-2">
                {visible.map((protocol) => (
                  <Button
                    key={protocol.kind}
                    variant="outline"
                    size="xl"
                    className="h-auto justify-start gap-3 py-3"
                    loading={pending === protocol.kind}
                    disabled={pending !== null || lines.length === 0}
                    onClick={() => choose(protocol.kind, protocol.number, protocol.label)}
                  >
                    <span className="flex items-center gap-2">
                      <FileOutputIcon aria-hidden />
                      {protocol.label}
                    </span>
                  </Button>
                ))}
              </div>
            )}

            <SavedFolder folder={folder} />

            {canEditSettings && (
              <Link
                to={storeSettingsPaths.protoFiles}
                className="inline-flex items-center gap-1.5 text-sm text-muted-foreground underline-offset-4 hover:text-foreground hover:underline"
              >
                <SettingsIcon aria-hidden className="size-4" />
                Folder i widoczne protokoły w ustawieniach sklepu
              </Link>
            )}
          </>
        )}
      </DialogContent>
    </Dialog>
  )
}

/**
 * Zapisany protokół i jego makro. Osobny stan dla każdego pliku (`key`), więc wynik poprzedniego makra nie zostaje przy
 * nowym protokole.
 */
function SavedProtocolPanel({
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

function useCanEditProtoSettings() {
  const dataEntry = useCan('DATA_ENTRY', 'EDIT')
  const documents = useCan('DOCUMENTS', 'EDIT')
  const deliOrders = useCan('DELI_ORDERS', 'EDIT')
  return dataEntry || documents || deliOrders
}
