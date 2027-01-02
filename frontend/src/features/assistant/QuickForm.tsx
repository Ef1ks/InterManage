import { useEffect, useRef } from 'react'
import { keepPreviousData, useQuery } from '@tanstack/react-query'
import { XIcon } from 'lucide-react'

import { DateField } from '@/components/form/date-field'
import { FormAlert } from '@/components/form/form'
import { SegmentedField } from '@/components/form/segmented-field'
import { TextField } from '@/components/form/text-field'
import { Button } from '@/components/ui/button'
import { useCan } from '@/features/auth/api'
import { formatMoney } from '@/features/documents/format'
import { fetchPromoArticles } from '@/features/promo-setup/api'
import { codeKey } from '@/features/promo-setup/promo-rows'
import { addDays, todayIso } from '@/lib/dates'
import { isScannerLineFeed } from '@/lib/use-block-scanner-shortcuts'
import { useDebouncedValue } from '@/lib/use-debounced-value'

import type { QuickQuestion, QuickRequest } from './api'
import { missingField, QUICK_COMMANDS, type QuickDraft } from './quick-commands'

const SOLD_BY = [
  { value: 'catalog', label: 'Jak w kartotece' },
  { value: 'weight', label: 'Na wagę' },
  { value: 'piece', label: 'Na sztuki' },
] as const

/**
 * Szybkie polecenie w miejscu pola tekstu: kod ze skanera kończy się Enterem i od razu wykonuje polecenie, a gdy
 * brakuje ceny albo daty, przenosi kursor do niej. Pytanie serwera (opakowanie, VAT…) ma tu przyciski odpowiedzi.
 */
export function QuickForm({
  storeId,
  draft,
  question,
  error,
  running,
  onChange,
  onRun,
  onClose,
}: {
  storeId: string
  draft: QuickDraft
  question: QuickQuestion | null
  error: string | null
  running: boolean
  onChange: (changes: Partial<QuickDraft>) => void
  /** `answer`: odpowiedź na pytanie serwera, dokładana do polecenia. */
  onRun: (answer?: Partial<QuickRequest>) => void
  onClose: () => void
}) {
  const { label, icon: Icon, fields } = QUICK_COMMANDS[draft.command]
  const form = useRef<HTMLFormElement>(null)
  const codeInput = useRef<HTMLInputElement>(null)
  const priceInput = useRef<HTMLInputElement>(null)
  const targetInput = useRef<HTMLInputElement>(null)
  const needsTarget = question !== null && question.options.length === 0
  const link = draft.command === 'LINK'

  useEffect(() => {
    if (draft.code) priceInput.current?.focus()
    else codeInput.current?.focus()
    // Tylko przy otwarciu polecenia i po wyczyszczeniu kodu do następnego artykułu.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [draft.id])
  useEffect(() => {
    if (needsTarget) targetInput.current?.focus()
  }, [needsTarget])

  const submit = () => {
    if (running) return
    const missing = missingField(draft)
    if (missing?.field === 'price' && document.activeElement !== priceInput.current) {
      priceInput.current?.focus()
      return
    }
    if (missing?.field === 'to' && document.activeElement === priceInput.current) {
      form.current?.querySelector<HTMLInputElement>('[data-quick-date] input')?.focus()
      return
    }
    onRun()
  }

  return (
    <form
      ref={form}
      aria-label={label}
      className="bg-muted px-3 py-3 sm:px-4"
      onSubmit={(event) => {
        event.preventDefault()
        submit()
      }}
      onKeyDown={(event) => {
        if (event.key === 'Escape' && !event.defaultPrevented) {
          event.preventDefault()
          onClose()
        }
        if (isScannerLineFeed(event)) {
          event.preventDefault()
          submit()
        }
      }}
    >
      <div className="mx-auto flex max-w-3xl flex-col gap-3">
        <div className="flex items-center gap-2">
          <Icon aria-hidden className="size-5 shrink-0 text-chat-accent" />
          <h2 className="min-w-0 flex-1 truncate font-semibold">{label}</h2>
          <Button
            type="button"
            variant="ghost"
            size="icon-sm"
            aria-label="Zamknij polecenie"
            title="Zamknij (Esc)"
            onClick={onClose}
          >
            <XIcon />
          </Button>
        </div>
        <div className="flex flex-wrap items-start gap-2">
          <div className="min-w-48 flex-1">
            <TextField
              ref={codeInput}
              label={
                link ? 'Kod z opakowania' : draft.command === 'DELETE_CODE' ? 'Kod EAN do usunięcia' : 'EAN albo ITM8'
              }
              inputMode="numeric"
              autoComplete="off"
              className="[&_input]:bg-card"
              value={draft.code}
              readOnly={running}
              onChange={(event) => onChange({ code: event.target.value, target: '' })}
            />
            {!link && <ArticlePreview storeId={storeId} code={draft.code} />}
          </div>
          {needsTarget && (
            <div className="min-w-48 flex-1">
              <TextField
                ref={targetInput}
                label="Dopnij do artykułu (EAN albo ITM8)"
                inputMode="numeric"
                autoComplete="off"
                className="[&_input]:bg-card"
                value={draft.target}
                readOnly={running}
                onChange={(event) => onChange({ target: event.target.value })}
              />
              <ArticlePreview storeId={storeId} code={draft.target} />
            </div>
          )}
          {fields.includes('price') && (
            <TextField
              ref={priceInput}
              label={fields.includes('to') ? 'Cena w promocji' : 'Nowa cena'}
              inputMode="decimal"
              autoComplete="off"
              className="w-36 [&_input]:bg-card"
              value={draft.price}
              readOnly={running}
              onChange={(event) => onChange({ price: event.target.value })}
            />
          )}
          {fields.includes('to') && (
            <div data-quick-date className="w-44 [&_input]:bg-card">
              <DateField
                label="Do dnia"
                value={draft.to}
                min={todayIso()}
                shortcuts={[
                  { label: 'Dziś', value: todayIso() },
                  { label: 'Za tydzień', value: addDays(todayIso(), 7) },
                  { label: 'Za 2 tygodnie', value: addDays(todayIso(), 14) },
                ]}
                onChange={(to) => onChange({ to })}
              />
            </div>
          )}
          <Button
            type="submit"
            className="h-12 bg-chat-accent px-5 text-chat-accent-foreground hover:bg-chat-accent-hover"
            loading={running}
          >
            Wykonaj
          </Button>
        </div>
        {fields.includes('soldBy') && (
          <SegmentedField
            label="Jak ma się sprzedawać"
            options={[...SOLD_BY]}
            value={draft.soldBy}
            onChange={(soldBy) => onChange({ soldBy })}
            className="w-fit bg-card"
          />
        )}
        {question && (
          <div role="status" className="flex flex-col gap-2">
            <p className="text-sm font-medium text-pretty">{question.text}</p>
            {question.options.length > 0 && (
              <div className="flex flex-wrap gap-2">
                {question.options.map((option) => (
                  <Button
                    key={option.label}
                    type="button"
                    variant="outline"
                    className="h-auto min-h-9 text-left whitespace-normal"
                    disabled={running}
                    onClick={() => onRun(option.answer)}
                  >
                    {option.label}
                  </Button>
                ))}
              </div>
            )}
          </div>
        )}
        {error && <FormAlert>{error}</FormAlert>}
      </div>
    </form>
  )
}

/** Nazwa i cena spod kodu, żeby przed wykonaniem było widać, czy to właściwy towar. */
function ArticlePreview({ storeId, code }: { storeId: string; code: string }) {
  const canLookUp = useCan('DATA_TOOLS')
  const clean = useDebouncedValue(code.replace(/\s/g, ''), 250)
  const ready = /^\d{6,14}$/.test(clean)
  const { data } = useQuery({
    queryKey: ['stores', storeId, 'assistant-codes', [clean]],
    queryFn: () => fetchPromoArticles(storeId, [clean]),
    enabled: canLookUp && ready,
    placeholderData: keepPreviousData,
  })
  const article = ready ? data?.get(codeKey(clean)) : undefined
  if (!article) return null
  return (
    <p className="mt-1 px-1 text-sm text-pretty">
      {article.name}
      {article.regularPrice != null && (
        <span className="whitespace-nowrap text-muted-foreground tabular-nums">
          {' '}
          · {formatMoney(article.regularPrice)} zł
        </span>
      )}
    </p>
  )
}
