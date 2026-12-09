import { useRef, useState, type ReactNode } from 'react'
import { Link, useNavigate } from 'react-router'
import { FileCheck2Icon, FileUpIcon, SettingsIcon, XIcon } from 'lucide-react'
import { toast } from 'sonner'

import { FileDropZone } from '@/components/FileDropZone'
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
import { useCan, useMe } from '@/features/auth/api'
import { formatMoney } from '@/features/documents/format'
import { useFillTurnoverFile, useTurnoverCategoryActions, useTurnoverRuleActions } from '@/features/sales/api'
import { ApiError, saveBlob } from '@/lib/api'
import { todayIso } from '@/lib/dates'
import type { TurnoverAnswer, TurnoverFileResult, TurnoverQuestion } from '@/lib/types'

export const turnoverSettingsPath = '/ustawienia/obroty-z-dostawcami'

const MONTHS = ['sty', 'lut', 'mar', 'kwi', 'maj', 'cze', 'lip', 'sie', 'wrz', 'paz', 'lis', 'gru']
const monthFormat = new Intl.DateTimeFormat('pl-PL', { month: 'long', year: 'numeric' })

/** RRRR-MM miesiąca {@code back} miesięcy przed bieżącym. */
function monthBack(back: number) {
  const [year, month] = todayIso().split('-').map(Number)
  const date = new Date(Date.UTC(year, month - 1 - back, 1))
  return date.toISOString().slice(0, 7)
}

const monthLabel = (month: string) => {
  const label = monthFormat.format(new Date(`${month}-01T12:00:00`))
  return label.charAt(0).toUpperCase() + label.slice(1)
}

/** Miesiąc z nagłówka szablonu ("lis.26" = 2026-11), jak `TurnoverCsv.parseMonth`. */
async function monthOfFile(file: File): Promise<string | null> {
  const bytes = new Uint8Array(await file.slice(0, 4096).arrayBuffer())
  let text: string
  try {
    text = new TextDecoder('utf-8', { fatal: true }).decode(bytes)
  } catch {
    text = new TextDecoder('windows-1250').decode(bytes)
  }
  const match =
    /(?:^|[;,\r\n])\s*(sty|lut|mar|kwi|maj|cze|lip|sie|wrz|pa[źz]|lis|gru)[a-ząćęłńóśźż]*\.?\s*[-./]?\s*(\d{4}|\d{2})\s*(?=[;,\r\n]|$)/i.exec(
      text,
    )
  if (!match) return null
  const month = MONTHS.indexOf(match[1].toLowerCase().replace('ź', 'z')) + 1
  const year = match[2].length === 2 ? 2000 + Number(match[2]) : Number(match[2])
  return `${year}-${String(month).padStart(2, '0')}`
}

function decodeBase64(content: string) {
  const binary = atob(content)
  const bytes = new Uint8Array(binary.length)
  for (let i = 0; i < binary.length; i++) bytes[i] = binary.charCodeAt(i)
  return bytes
}

/**
 * Plik obrotów z dostawcami dla portalu: wgrany szablon CSV (dostawcy z NIP-em, kolumny kategorii) wraca uzupełniony
 * zakupem netto sklepu w miesiącu, w kategoriach z Ustawień. Przyjęcia PZ z miesiąca i korekty z datą w miesiącu.
 */
export function TurnoverFileDialog({ storeId }: { storeId: string }) {
  const [open, setOpen] = useState(false)
  const [file, setFile] = useState<File | null>(null)
  const [month, setMonth] = useState(() => monthBack(1))
  const [result, setResult] = useState<TurnoverFileResult | null>(null)
  // Odpowiedzi na pytania (NIP|kod → id kolumny albo `skip`), wstępnie z podpowiedzi; zostają przy zmianie pliku.
  const [answers, setAnswers] = useState<Record<string, TurnoverAnswer>>({})
  const questions = result?.questions ?? []
  const unanswered = questions.some((question) => !answers[question.key])
  const fill = useFillTurnoverFile(storeId)
  const { fromTemplate } = useTurnoverCategoryActions()
  const rules = useTurnoverRuleActions(storeId)
  // Odpowiedzi są wspólne dla sklepów, więc zapamiętuje je tylko SALES:EDIT; inni wybierają dla tego pliku.
  const canRemember = useCan('SALES', 'EDIT')
  const portalInput = useRef<HTMLInputElement>(null)
  const { data: me } = useMe()
  const navigate = useNavigate()

  const months = Array.from({ length: 13 }, (_, index) => monthBack(index))
  const options = [...new Set([month, ...months])]
    .sort()
    .reverse()
    .map((value) => ({ value, label: monthLabel(value) }))

  const pick = async (picked: File) => {
    setFile(picked)
    setResult(null)
    const fromFile = await monthOfFile(picked).catch(() => null)
    if (fromFile && fromFile <= monthBack(0)) setMonth(fromFile)
  }

  const submit = async () => {
    if (!file) return
    // Kolumny pliku, których nie ma jeszcze na liście kategorii, dopisują się same (nazwa z pliku); zostaje tylko
    // wpisać im numery nomenklatury w Ustawieniach. Kategorie zmienia tylko właściciel.
    if (me?.owner) {
      const added = await fromTemplate.mutateAsync(file).catch(() => [])
      if (added.length > 0) {
        toast.info(
          `Dopisano ${added.length} ${added.length === 1 ? 'kolumnę' : added.length < 5 ? 'kolumny' : 'kolumn'} z pliku do kategorii`,
          {
            description: 'Wpisz im numery nomenklatury w Kategorie i nomenklatura.',
            duration: 10_000,
            action: { label: 'Otwórz', onClick: () => navigate(turnoverSettingsPath) },
          },
        )
      }
    }
    // Odpowiedzi z okna: zapamiętane (wtedy przy następnym pliku nie ma pytań) albo tylko dla tego pliku.
    const asked = questions.filter((question) => answers[question.key])
    if (canRemember && asked.length > 0) {
      const saved = await rules.save
        .mutateAsync({
          month,
          answers: asked.map((question) => ({
            nip: question.nip,
            supplierName: question.supplier.replace(/ \(NIP \d+\)$/, ''),
            code: question.code,
            categoryId: answers[question.key] === 'skip' ? null : answers[question.key],
          })),
        })
        .then(() => true)
        .catch((error: unknown) => {
          toast.error(error instanceof ApiError ? error.message : 'Nie udało się zapisać odpowiedzi')
          return false
        })
      if (!saved) return
    }
    fill.mutate(
      { file, month, answers: Object.fromEntries(asked.map((question) => [question.key, answers[question.key]])) },
      {
        onSuccess: (filled) => {
          setResult(filled)
          setAnswers((current) => {
            const next = { ...current }
            for (const question of filled.questions) {
              const preset = question.answer ?? question.suggestion
              if (!next[question.key] && preset) next[question.key] = preset
            }
            return next
          })
          // Nomenklatura spoza zwykłej kolumny dostawcy: najpierw odpowiedź, plik dopiero potem.
          if (filled.needsChoice) return
          saveBlob(new Blob([decodeBase64(filled.content)], { type: 'text/csv' }), filled.fileName)
        },
        onError: (error) =>
          toast.error(error instanceof ApiError ? error.message : 'Nie udało się uzupełnić pliku', {
            duration: 10_000,
          }),
      },
    )
  }

  const close = (next: boolean) => {
    setOpen(next)
    if (!next) {
      setFile(null)
      setResult(null)
      setAnswers({})
    }
  }

  // Plik już uzupełniony w portalu: odpowiedzi dla wszystkich jego dostawców naraz (z zakupu tego sklepu).
  const learn = (picked: File | undefined) => {
    if (!picked) return
    void monthOfFile(picked)
      .catch(() => null)
      .then((fromFile) =>
        rules.fromFile.mutate(
          { file: picked, month: fromFile },
          {
            onSuccess: (learned) => {
              setResult(null)
              toast.success(`Zapamiętano, gdzie liczyć ${learned.suppliers} dostawców`, {
                description:
                  learned.unmatched.length > 0
                    ? `Bez zgodności z zakupem (zapytamy przy uzupełnianiu): ${learned.unmatched.join('; ')}`
                    : undefined,
                duration: learned.unmatched.length > 0 ? 20_000 : 6_000,
              })
            },
            onError: (error) =>
              toast.error(error instanceof ApiError ? error.message : 'Nie udało się odczytać pliku', {
                duration: 10_000,
              }),
          },
        ),
      )
  }

  return (
    <>
      <Button variant="outline" onClick={() => setOpen(true)}>
        <FileUpIcon />
        Uzupełnij plik obrotów
      </Button>
      <Dialog open={open} onOpenChange={close}>
        <DialogContent className="gap-5 p-6 sm:max-w-2xl">
          <DialogHeader>
            <DialogTitle className="text-lg">Uzupełnij plik obrotów</DialogTitle>
            <DialogDescription>
              Wgraj szablon CSV z portalu. Przy każdym dostawcy (po NIP-ie) wpiszemy zakup netto z miesiąca w jego
              kategoriach: przyjęcia z tego miesiąca i korekty wystawione w tym miesiącu (obniżają miesiąc korekty,
              kwota może wyjść na minus). Plik wraca w formacie szablonu, gotowy do wgrania na portal.
            </DialogDescription>
          </DialogHeader>

          {file ? (
            <div className="flex items-center gap-3 rounded-lg border bg-card px-3 py-2 text-sm">
              <p className="min-w-0 flex-1 truncate font-medium">{file.name}</p>
              <Button
                variant="ghost"
                size="icon-sm"
                aria-label={`Usuń plik ${file.name}`}
                disabled={fill.isPending}
                onClick={() => {
                  setFile(null)
                  setResult(null)
                }}
              >
                <XIcon />
              </Button>
            </div>
          ) : (
            <FileDropZone
              className="min-h-28 py-5"
              accept={['.csv']}
              onFile={(picked) => void pick(picked)}
              onReject={(fileName) => toast.error(`${fileName} to nie plik CSV`)}
              title="Przeciągnij szablon obrotów z portalu"
              hint="albo kliknij, żeby wybrać plik (.csv)"
            />
          )}

          <SelectField
            label="Miesiąc"
            options={options}
            value={month}
            onChange={(value) => {
              setMonth(value)
              setResult(null)
            }}
            hint="Podpowiadamy miesiąc z nagłówka pliku."
            className="sm:max-w-xs"
          />

          {result && questions.length > 0 && (
            <TurnoverQuestions
              questions={questions}
              columns={result.columns}
              answers={answers}
              remember={canRemember}
              onChange={(key, answer) => setAnswers((current) => ({ ...current, [key]: answer }))}
            />
          )}
          {result && !result.needsChoice && <TurnoverFileSummary result={result} owner={me?.owner ?? false} />}

          <DialogFooter>
            <div className="flex flex-wrap gap-1 sm:mr-auto">
              {me?.owner && (
                <Button variant="ghost" render={<Link to={turnoverSettingsPath} />}>
                  <SettingsIcon />
                  Kategorie i nomenklatura
                </Button>
              )}
              {canRemember && (
                <>
                  <input
                    ref={portalInput}
                    type="file"
                    accept=".csv"
                    className="sr-only"
                    onChange={(event) => {
                      learn(event.target.files?.[0])
                      event.target.value = ''
                    }}
                  />
                  <Button
                    variant="ghost"
                    loading={rules.fromFile.isPending}
                    onClick={() => portalInput.current?.click()}
                  >
                    <FileCheck2Icon />
                    Naucz z pliku z portalu
                  </Button>
                </>
              )}
            </div>
            <Button variant="outline" onClick={() => close(false)}>
              Zamknij
            </Button>
            <Button
              disabled={!file || (result?.needsChoice === true && unanswered)}
              loading={fill.isPending || fromTemplate.isPending || rules.save.isPending}
              onClick={() => void submit()}
            >
              {result?.needsChoice
                ? canRemember
                  ? 'Zapamiętaj i pobierz'
                  : 'Pobierz z tymi odpowiedziami'
                : result
                  ? 'Pobierz ponownie'
                  : 'Uzupełnij i pobierz'}
            </Button>
          </DialogFooter>
        </DialogContent>
      </Dialog>
    </>
  )
}

function TurnoverFileSummary({ result, owner }: { result: TurnoverFileResult; owner: boolean }) {
  return (
    <div className="grid gap-3 rounded-xl border bg-muted/40 p-4 text-sm">
      <p>
        <span className="font-medium">{monthLabel(result.month)}:</span> uzupełniono{' '}
        <span className="font-medium tabular-nums">{result.filledSuppliers}</span> z{' '}
        <span className="tabular-nums">{result.suppliers}</span> dostawców, razem{' '}
        <span className="font-medium tabular-nums">{formatMoney(result.total)}</span>.
      </p>
      {result.uncategorized !== 0 && (
        <p className="text-muted-foreground">
          Zakup tych dostawców spoza kolumn pliku (nomenklatura bez kategorii):{' '}
          <span className="tabular-nums">{formatMoney(result.uncategorized)}</span>.
        </p>
      )}
      <Problems
        title="Kolumny bez nomenklatury (zostały puste)"
        items={result.unmappedColumns}
        action={
          owner && (
            <Link to={turnoverSettingsPath} className="text-sm font-medium underline underline-offset-4">
              Przypisz w ustawieniach
            </Link>
          )
        }
      />
      <Problems title="Dostawcy spoza listy dostawców sklepu (NIP-u nie znaleziono)" items={result.missingSuppliers} />
      <Problems title="Powtórzony NIP (kwoty są w pierwszym wierszu)" items={result.duplicateSuppliers} />
    </div>
  )
}

/**
 * Zakup dostawcy w nomenklaturze spoza jego zwykłej kolumny (albo w kilku kolumnach): gdzie go wpisać. Portal liczy
 * dostawcę w jego kolumnie, więc np. garmaż dostawcy mięsa bywa „nie liczyć”. Pytania grupujemy po dostawcy.
 */
function TurnoverQuestions({
  questions,
  columns,
  answers,
  remember,
  onChange,
}: {
  questions: TurnoverQuestion[]
  columns: TurnoverFileResult['columns']
  answers: Record<string, TurnoverAnswer>
  remember: boolean
  onChange: (key: string, answer: TurnoverAnswer) => void
}) {
  const options = [
    ...columns.map((column) => ({ value: column.id, label: column.name })),
    { value: 'skip', label: 'Nie liczyć' },
  ]
  const bySupplier = new Map<string, TurnoverQuestion[]>()
  for (const question of questions) {
    bySupplier.set(question.supplier, [...(bySupplier.get(question.supplier) ?? []), question])
  }
  return (
    <section className="grid gap-3 rounded-xl border border-amber-300 bg-amber-100 p-4 text-sm text-amber-950 dark:border-amber-800 dark:bg-amber-950/60 dark:text-amber-100">
      <div>
        <h3 className="font-semibold">Gdzie liczyć zakup tych dostawców?</h3>
        <p>
          Portal liczy dostawcę w jego kolumnie, nie po nomenklaturze. Sprawdź podpowiedzi przy nomenklaturze spoza
          zwykłej kolumny dostawcy.
          {remember && ' Odpowiedzi zapamiętamy: następnym razem zapytamy tylko o nową nomenklaturę.'}
        </p>
      </div>
      <ul className="grid max-h-[50vh] gap-2 overflow-y-auto">
        {[...bySupplier.entries()].map(([supplier, items]) => (
          <li key={supplier} className="grid gap-2 rounded-lg bg-background/70 px-3 py-2.5 text-foreground">
            <div>
              <p className="font-medium">{supplier}</p>
              {items[0].usual.length > 0 && (
                <p className="text-xs text-muted-foreground">Zwykle: {items[0].usual.join(', ')}</p>
              )}
            </div>
            {items.map((question) => (
              <div key={question.key} className="grid items-center gap-2 sm:grid-cols-[1fr_auto_16rem]">
                <span className="min-w-0 truncate">
                  <span className="tabular-nums">{question.code || '—'}</span>{' '}
                  {question.codeName ?? (question.code ? '' : 'bez nomenklatury')}
                </span>
                <span className="font-medium tabular-nums sm:text-right">{formatMoney(question.amount)}</span>
                <SelectField
                  label="Kolumna"
                  options={options}
                  value={answers[question.key] ?? ''}
                  onChange={(value) => onChange(question.key, value)}
                  error={answers[question.key] ? undefined : 'Wybierz kolumnę'}
                />
              </div>
            ))}
          </li>
        ))}
      </ul>
    </section>
  )
}

function Problems({ title, items, action }: { title: string; items: string[]; action?: ReactNode }) {
  if (items.length === 0) return null
  return (
    <details className="group">
      <summary className="cursor-pointer font-medium">
        {title}: <span className="tabular-nums">{items.length}</span>
      </summary>
      <ul className="mt-2 max-h-40 list-disc overflow-y-auto pl-5 text-muted-foreground">
        {items.map((item) => (
          <li key={item}>{item}</li>
        ))}
      </ul>
      {action && <div className="mt-2">{action}</div>}
    </details>
  )
}
