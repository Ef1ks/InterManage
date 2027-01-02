import { useState } from 'react'
import { FileOutputIcon, SettingsIcon, TriangleAlertIcon } from 'lucide-react'
import { Link } from 'react-router'
import { toast } from 'sonner'

import { SavedFolder } from '@/components/SavedFolder'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { useAgentComputers } from '@/features/agent-macros/api'
import { useCan, useCanAny } from '@/features/auth/api'
import { storeSettingsPaths } from '@/features/store-settings/paths'
import { useIssueTransfer } from '@/features/transfers/api'
import { IssueTransferForm } from '@/features/transfers/IssueTransferForm'
import { useIssuedToast } from '@/features/transfers/use-issued-toast'
import { ApiError, downloadPostedFile, fetchPostedFile } from '@/lib/api'
import { confirmSave } from '@/lib/cancel-window'
import { isMacroProtocolFile, PROTOCOLS, useProtoFolder, useProtoSettings } from '@/lib/proto-files'
import { ensureFolderAccess, saveToFolder } from '@/lib/saved-folders'
import type { ProtocolKind } from '@/lib/types'

import { SavedProtocolPanel } from './SavedProtocolPanel'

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
  const canRunMacro = useCanAny(['DATA_ENTRY', 'BASE_DELIVERY', 'PROTOCOL_ENTRY'])
  const { data: computers = [] } = useAgentComputers(storeId, open && canRunMacro)
  const macroReady = canRunMacro && computers.length > 0
  const visible = PROTOCOLS.filter((protocol) => !settings?.hiddenProtocols.includes(protocol.kind))
  // MM idzie do konkretnego sklepu, więc zamiast pliku powstaje od razu całe wydanie.
  const canIssue = useCan('TRANSFERS', 'EDIT')
  const [issuing, setIssuing] = useState(false)
  const { issue, dialog: existingDialog } = useIssueTransfer(storeId)
  const issued = useIssuedToast()
  const negative = lines.some((line) => line.quantity < 0)

  const start = (kind: ProtocolKind, number: number, label: string) => {
    if (kind !== 'TRANSFER') {
      void generate(kind, number, label)
      return
    }
    setRepeat(null)
    setIssuing(true)
  }

  const choose = (kind: ProtocolKind, number: number, label: string) => {
    const signature = signatureOf(lines)
    const earlier = readSaved(storeId).find((entry) => entry.kind === kind && entry.signature === signature)
    if (earlier) {
      setRepeat({ kind, number, label, savedAt: earlier.savedAt })
      return
    }
    start(kind, number, label)
  }

  const close = (next: boolean) => {
    if (!next) {
      setRepeat(null)
      setSaved(null)
      setIssuing(false)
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
        if (macroReady && isMacroProtocolFile(fileName)) {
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
        ) : issuing ? (
          <>
            <DialogHeader>
              <DialogTitle>MM do innego sklepu</DialogTitle>
              <DialogDescription>
                {lines.length} {lines.length === 1 ? 'artykuł' : 'artykułów'} z ilością.
                {skipped > 0 && ` Bez EAN-u albo ilości: ${skipped}, nie trafią na MM.`}
              </DialogDescription>
            </DialogHeader>
            {negative && (
              <p
                role="alert"
                className="flex gap-2 rounded-lg bg-amber-200 p-3 text-sm text-amber-950 dark:bg-amber-900/70 dark:text-amber-100"
              >
                <TriangleAlertIcon aria-hidden className="mt-0.5 size-4 shrink-0" />
                MM to wydanie towaru, a w tabeli są ilości ujemne. Przyjęcie, wycofanie i poprawki MM są w Zakupach, w
                „MM między sklepami”.
              </p>
            )}
            {existingDialog}
            <IssueTransferForm
              storeId={storeId}
              pending={issue.isPending}
              disabled={negative}
              onCancel={() => setIssuing(false)}
              onIssue={(target, copies) =>
                issue.mutate(
                  {
                    storeId: target.id,
                    copies,
                    lines: lines.map(({ ean, quantity }) => ({ code: ean, quantity })),
                  },
                  {
                    onSuccess: (note) => {
                      rememberSaved(storeId, {
                        kind: 'TRANSFER',
                        signature: signatureOf(lines),
                        savedAt: Date.now(),
                      })
                      issued(note)
                      close(false)
                    },
                    onError: (error) =>
                      toast.error(error instanceof ApiError ? error.message : 'Nie udało się utworzyć MM'),
                  },
                )
              }
            />
          </>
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
                  <Button size="sm" onClick={() => start(repeat.kind, repeat.number, repeat.label)}>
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
                    disabled={pending !== null || lines.length === 0 || (protocol.kind === 'TRANSFER' && !canIssue)}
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

            {!canIssue && visible.some(({ kind }) => kind === 'TRANSFER') && (
              <p className="text-sm text-muted-foreground">MM tworzy osoba z edycją „MM między sklepami”.</p>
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

function useCanEditProtoSettings() {
  const dataEntry = useCan('DATA_ENTRY', 'EDIT')
  const documents = useCan('DOCUMENTS', 'EDIT')
  const deliOrders = useCan('DELI_ORDERS', 'EDIT')
  return dataEntry || documents || deliOrders
}
