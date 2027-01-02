import { useState } from 'react'
import { Link } from 'react-router'
import { DownloadIcon, FilesIcon, SettingsIcon } from 'lucide-react'
import { toast } from 'sonner'

import { SelectField } from '@/components/form'
import { Button } from '@/components/ui/button'
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog'
import { useCanAny, useMe } from '@/features/auth/api'
import { formatMoney } from '@/features/documents/format'
import { useSaveSupplierTaskAnswers, useSupplierTaskFiles } from '@/features/sales/supplier-tasks-api'
import { turnoverSettingsPath } from '@/features/sales/TurnoverFileDialog'
import { ApiError, saveBlob } from '@/lib/api'
import { decodeBase64 } from '@/lib/base64'
import { todayIso } from '@/lib/dates'
import type { SupplierTaskAnswer, SupplierTaskFilesResult, SupplierTaskQuestion, SupplierTaskTarget } from '@/lib/types'

const MONTH_NAMES = [
  'Styczeń',
  'Luty',
  'Marzec',
  'Kwiecień',
  'Maj',
  'Czerwiec',
  'Lipiec',
  'Sierpień',
  'Wrzesień',
  'Październik',
  'Listopad',
  'Grudzień',
]
const ALL_YEAR = 'rok'
const SKIP = 'skip'

const errorMessage = (error: unknown, fallback: string) => (error instanceof ApiError ? error.message : fallback)
const questionKey = (question: SupplierTaskQuestion) => `${question.nip}|${question.code}`
/** Wartość na liście wyboru: miejsce zadania w `targets` pytania. */
const targetValue = (question: SupplierTaskQuestion, target: SupplierTaskTarget) =>
  String(
    question.targets.findIndex(
      (other) => other.supplierNumber === target.supplierNumber && other.taskName === target.taskName,
    ),
  )
const codeLabel = (code: string, name: string | null) => (code ? `${code} ${name ?? ''}`.trim() : 'bez nomenklatury')

/**
 * Pliki zakupów dla dostawców z listy zadań właściciela: osobny plik na dostawcę, kwoty netto po miesiącach. Najpierw
 * pytania o nomenklaturę spoza listy, żeby żaden rejon nie został pominięty.
 */
export function SupplierTaskFilesDialog({ storeId }: { storeId: string }) {
  const [currentYear, currentMonth] = todayIso().split('-').map(Number)
  const [open, setOpen] = useState(false)
  // W styczniu bieżący rok nie ma jeszcze zakończonego miesiąca.
  const lastYear = currentMonth > 1 ? currentYear : currentYear - 1
  const [year, setYear] = useState(lastYear)
  const [month, setMonth] = useState(ALL_YEAR)
  const [result, setResult] = useState<SupplierTaskFilesResult | null>(null)
  const [choices, setChoices] = useState<Record<string, string>>({})
  // Odpowiedzi bez prawa do zapamiętania: obowiązują do zamknięcia okna.
  const [given, setGiven] = useState<SupplierTaskAnswer[]>([])
  const prepare = useSupplierTaskFiles(storeId)
  const save = useSaveSupplierTaskAnswers(storeId)
  const canRemember = useCanAny(['REPORT_SUPPLIER_TURNOVER', 'REPORT_LOYALTY'], 'EDIT')
  const { data: me } = useMe()

  const questions = result?.questions ?? []
  const unanswered = questions.some((question) => !choices[questionKey(question)])
  const finishedMonths = year === currentYear ? currentMonth - 1 : 12

  const reset = () => {
    setResult(null)
    setChoices({})
  }

  const submit = async () => {
    const answers = questions.map((question): SupplierTaskAnswer => {
      const choice = choices[questionKey(question)]
      const target = choice === SKIP ? null : question.targets[Number(choice)]
      return {
        nip: question.nip,
        supplierName: question.supplierName,
        code: question.code,
        supplierNumber: target?.supplierNumber ?? null,
        taskName: target?.taskName ?? null,
      }
    })
    try {
      if (canRemember && answers.length > 0) await save.mutateAsync(answers)
      const all = canRemember ? [] : [...given, ...answers]
      setGiven(all)
      const prepared = await prepare.mutateAsync({
        year,
        month: month === ALL_YEAR ? null : Number(month),
        answers: all,
      })
      setResult(prepared)
      setChoices(
        Object.fromEntries(
          prepared.questions
            .filter((question) => question.suggestion)
            .map((question) => [questionKey(question), targetValue(question, question.suggestion!)]),
        ),
      )
    } catch (error) {
      toast.error(errorMessage(error, 'Nie udało się przygotować plików'), { duration: 10_000 })
    }
  }

  const download = (content: string, fileName: string, type: string) =>
    saveBlob(new Blob([decodeBase64(content)], { type }), fileName)

  return (
    <>
      <Button variant="outline" onClick={() => setOpen(true)}>
        <FilesIcon />
        Pliki dla dostawców
      </Button>
      <Dialog
        open={open}
        onOpenChange={(next) => {
          setOpen(next)
          if (!next) {
            reset()
            setGiven([])
          }
        }}
      >
        <DialogContent className="gap-5 p-6 sm:max-w-3xl">
          <DialogHeader>
            <DialogTitle className="text-lg">Pliki dla dostawców</DialogTitle>
            <DialogDescription>
              Osobny plik dla każdego dostawcy z listy zadań, od którego sklep kupował w wybranym okresie. Kwoty to
              zakup netto po miesiącach, pomniejszony o korekty wystawione w danym miesiącu. Trwający miesiąc zostaje
              pusty do jego zakończenia.
            </DialogDescription>
          </DialogHeader>

          <div className="grid gap-3 sm:grid-cols-2">
            <SelectField
              label="Rok"
              options={[0, 1, 2].map((back) => String(lastYear - back)).map((value) => ({ value, label: value }))}
              value={String(year)}
              onChange={(value) => {
                setYear(Number(value))
                setMonth(ALL_YEAR)
                reset()
              }}
            />
            <SelectField
              label="Okres"
              options={[
                { value: ALL_YEAR, label: 'Cały rok' },
                ...MONTH_NAMES.slice(0, finishedMonths).map((label, index) => ({ value: String(index + 1), label })),
              ]}
              value={month}
              onChange={(value) => {
                setMonth(value)
                reset()
              }}
            />
          </div>

          {questions.length > 0 && (
            <Questions
              questions={questions}
              choices={choices}
              remember={canRemember}
              onChange={(key, choice) => setChoices((current) => ({ ...current, [key]: choice }))}
            />
          )}

          {result && questions.length === 0 && (
            <section className="grid gap-3 text-sm">
              {result.files.length === 0 ? (
                <p className="rounded-lg border border-dashed px-4 py-6 text-center text-muted-foreground">
                  W tym okresie nie było zakupu od dostawców z listy.
                </p>
              ) : (
                <>
                  <p>
                    Dostawcy: <span className="font-medium tabular-nums">{result.files.length}</span>, razem{' '}
                    <span className="font-medium tabular-nums">{formatMoney(result.total)}</span>.
                  </p>
                  <ul className="max-h-[45vh] divide-y overflow-y-auto rounded-lg border">
                    {result.files.map((file) => (
                      <li key={file.supplierNumber} className="flex items-center gap-3 px-3 py-2">
                        <div className="min-w-0 flex-1">
                          <p className="truncate font-medium">{file.supplierName}</p>
                          <p className="text-xs text-muted-foreground">
                            <span className="tabular-nums">{file.supplierNumber}</span> ·{' '}
                            {file.rows.map((row) => row.taskName).join(', ')}
                          </p>
                        </div>
                        <span className="tabular-nums">{formatMoney(file.total)}</span>
                        <Button
                          variant="ghost"
                          size="icon-sm"
                          aria-label={`Pobierz plik: ${file.supplierName}`}
                          onClick={() => download(file.content, file.fileName, 'text/csv')}
                        >
                          <DownloadIcon />
                        </Button>
                      </li>
                    ))}
                  </ul>
                </>
              )}
              {result.excluded.length > 0 && (
                <details>
                  <summary className="cursor-pointer font-medium">
                    Nie liczymy (zapisana odpowiedź): <span className="tabular-nums">{result.excluded.length}</span>
                  </summary>
                  <ul className="mt-2 max-h-40 list-disc overflow-y-auto pl-5 text-muted-foreground">
                    {result.excluded.map((item) => (
                      <li key={`${item.supplierName}|${item.code}`}>
                        {item.supplierName}, {codeLabel(item.code, item.codeName)}:{' '}
                        <span className="tabular-nums">{formatMoney(item.amount)}</span>
                      </li>
                    ))}
                  </ul>
                </details>
              )}
            </section>
          )}

          <DialogFooter>
            {me?.owner && (
              <Button variant="ghost" className="sm:mr-auto" render={<Link to={turnoverSettingsPath} />}>
                <SettingsIcon />
                Lista zadań
              </Button>
            )}
            <Button variant="outline" onClick={() => setOpen(false)}>
              Zamknij
            </Button>
            {result?.archive && result.archiveName ? (
              <Button onClick={() => download(result.archive!, result.archiveName!, 'application/zip')}>
                <DownloadIcon />
                Pobierz wszystkie w ZIP ({result.files.length})
              </Button>
            ) : (
              <Button
                disabled={questions.length > 0 && unanswered}
                loading={prepare.isPending || save.isPending}
                onClick={() => void submit()}
              >
                {questions.length === 0
                  ? 'Przygotuj pliki'
                  : canRemember
                    ? 'Zapamiętaj i przygotuj pliki'
                    : 'Przygotuj z tymi odpowiedziami'}
              </Button>
            )}
          </DialogFooter>
        </DialogContent>
      </Dialog>
    </>
  )
}

function Questions({
  questions,
  choices,
  remember,
  onChange,
}: {
  questions: SupplierTaskQuestion[]
  choices: Record<string, string>
  remember: boolean
  onChange: (key: string, choice: string) => void
}) {
  const bySupplier = new Map<string, SupplierTaskQuestion[]>()
  for (const question of questions) {
    bySupplier.set(question.nip, [...(bySupplier.get(question.nip) ?? []), question])
  }
  return (
    <section className="grid gap-3 rounded-xl border border-amber-300 bg-amber-100 p-4 text-sm text-amber-950 dark:border-amber-800 dark:bg-amber-950/60 dark:text-amber-100">
      <div>
        <h3 className="font-semibold">Do którego zadania doliczyć ten zakup?</h3>
        <p>
          Lista zadań nie przypisuje tej nomenklatury do jednego zadania dostawcy.
          {remember && ' Odpowiedzi zapamiętamy dla wszystkich sklepów i następnym razem zapytamy tylko o nowe.'}
        </p>
      </div>
      <ul className="grid max-h-[45vh] gap-2 overflow-y-auto">
        {[...bySupplier.values()].map((items) => (
          <li key={items[0].nip} className="grid gap-2 rounded-lg bg-background/70 px-3 py-2.5 text-foreground">
            <p className="font-medium">
              {items[0].supplierName}{' '}
              <span className="text-xs font-normal text-muted-foreground tabular-nums">NIP {items[0].nip}</span>
            </p>
            {items.map((question) => {
              const key = questionKey(question)
              const severalNumbers = new Set(question.targets.map((target) => target.supplierNumber)).size > 1
              return (
                <div key={key} className="grid items-center gap-2 sm:grid-cols-[1fr_auto_18rem]">
                  <span className="min-w-0 truncate">{codeLabel(question.code, question.codeName)}</span>
                  <span className="font-medium tabular-nums sm:text-right">{formatMoney(question.amount)}</span>
                  <SelectField
                    label="Zadanie"
                    options={[
                      ...question.targets.map((target) => ({
                        value: targetValue(question, target),
                        label: severalNumbers ? `${target.supplierNumber} ${target.taskName}` : target.taskName,
                      })),
                      { value: SKIP, label: 'Nie liczyć' },
                    ]}
                    value={choices[key] ?? ''}
                    onChange={(choice) => onChange(key, choice)}
                    error={choices[key] ? undefined : 'Wybierz zadanie'}
                  />
                </div>
              )
            })}
          </li>
        ))}
      </ul>
    </section>
  )
}
