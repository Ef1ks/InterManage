import { useState, type ReactNode } from 'react'
import { Link, useNavigate } from 'react-router'
import { FileUpIcon, SettingsIcon, XIcon } from 'lucide-react'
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
import { useMe } from '@/features/auth/api'
import { formatMoney } from '@/features/documents/format'
import { useFillTurnoverFile, useTurnoverCategoryActions } from '@/features/sales/api'
import { ApiError, saveBlob } from '@/lib/api'
import { todayIso } from '@/lib/dates'
import type { TurnoverFileResult } from '@/lib/types'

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
  // Decyzje przy nomenklaturze z kilku kolumn (NIP|kod → kategorie); zostają przy zmianie miesiąca i pliku.
  const [choices, setChoices] = useState<Record<string, string[]>>({})
  const undecided = result?.repeated.some((item) => (choices[item.key] ?? []).length === 0) ?? false
  const fill = useFillTurnoverFile(storeId)
  const { fromTemplate } = useTurnoverCategoryActions()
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
    fill.mutate(
      { file, month, choices },
      {
        onSuccess: (filled) => {
          setResult(filled)
          // Ta sama nomenklatura w kilku kolumnach: najpierw decyzja użytkownika, plik dopiero potem.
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
      setChoices({})
    }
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

          {result && result.repeated.length > 0 && (
            <RepeatedChoices
              items={result.repeated}
              choices={choices}
              onChange={(key, ids) => setChoices((current) => ({ ...current, [key]: ids }))}
            />
          )}
          {result && !result.needsChoice && <TurnoverFileSummary result={result} owner={me?.owner ?? false} />}

          <DialogFooter>
            {me?.owner && (
              <Button variant="ghost" render={<Link to={turnoverSettingsPath} />} className="sm:mr-auto">
                <SettingsIcon />
                Kategorie i nomenklatura
              </Button>
            )}
            <Button variant="outline" onClick={() => close(false)}>
              Zamknij
            </Button>
            <Button
              disabled={!file || undecided}
              loading={fill.isPending || fromTemplate.isPending}
              onClick={() => void submit()}
            >
              {result && !result.needsChoice ? 'Pobierz ponownie' : 'Uzupełnij i pobierz'}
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
 * Nomenklatura dostawcy jest w kilku kategoriach z kolumną w pliku (np. dostawca raportowany w dwóch kolumnach
 * portalu): użytkownik zaznacza, do której kolumny ma trafić kwota; zaznaczone obie = kwota w obu.
 */
function RepeatedChoices({
  items,
  choices,
  onChange,
}: {
  items: TurnoverFileResult['repeated']
  choices: Record<string, string[]>
  onChange: (key: string, ids: string[]) => void
}) {
  return (
    <section className="grid gap-3 rounded-xl border border-amber-300 bg-amber-100 p-4 text-sm text-amber-950 dark:border-amber-800 dark:bg-amber-950/60 dark:text-amber-100">
      <div>
        <h3 className="font-semibold">Ta sama nomenklatura jest w kilku kolumnach</h3>
        <p>Zaznacz, do której kolumny wpisać zakup. Zaznaczone obie = kwota w obu.</p>
      </div>
      <ul className="grid gap-2">
        {items.map((item) => {
          const selected = choices[item.key] ?? []
          return (
            <li key={item.key} className="grid gap-1.5 rounded-lg bg-background/70 px-3 py-2 text-foreground">
              <p className="flex flex-wrap items-baseline justify-between gap-x-3">
                <span className="font-medium">{item.supplier}</span>
                <span className="tabular-nums">
                  nomenklatura {item.code}: <strong>{formatMoney(item.amount)}</strong>
                </span>
              </p>
              <div className="flex flex-wrap gap-2">
                {item.categories.map((category) => (
                  <label
                    key={category.id}
                    className="flex cursor-pointer items-center gap-2 rounded-lg border px-3 py-1.5 hover:bg-accent has-checked:border-blue-600 has-checked:bg-blue-100 dark:has-checked:bg-blue-950/60"
                  >
                    <input
                      type="checkbox"
                      checked={selected.includes(category.id)}
                      onChange={() =>
                        onChange(
                          item.key,
                          selected.includes(category.id)
                            ? selected.filter((id) => id !== category.id)
                            : [...selected, category.id],
                        )
                      }
                      className="size-4 accent-blue-600"
                    />
                    {category.name}
                  </label>
                ))}
              </div>
            </li>
          )
        })}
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
