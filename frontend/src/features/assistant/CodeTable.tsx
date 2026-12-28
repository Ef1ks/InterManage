import { type KeyboardEvent, useRef, useState } from 'react'
import { keepPreviousData, useQuery } from '@tanstack/react-query'
import { BanknoteIcon, XIcon } from 'lucide-react'
import { toast } from 'sonner'

import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { useCan } from '@/features/auth/api'
import { formatMoney } from '@/features/documents/format'
import { fetchPromoArticles } from '@/features/promo-setup/api'
import { codeKey } from '@/features/promo-setup/promo-rows'
import { cn } from '@/lib/utils'

import { addCodes, badPrice, badQuantity, type CodeRow, codesFrom, MAX_CODES } from './question-text'
import { scannedCode, useScanBurst } from './use-scan-burst'

/**
 * Kody, których dotyczy pytanie: wklejona kolumna z Excela, skaner albo wpisywanie. Osoba pisze obok tylko, co z nimi
 * zrobić; kody idą razem z pytaniem. Nazwa i cena z kartoteki pokazują od razu, czy to właściwy towar. Przy kodzie
 * można dopisać ilość, a po odkryciu kolumny także cenę.
 */
export function CodeTable({
  storeId,
  codes,
  onChange,
  onClose,
  className,
}: {
  storeId: string
  codes: CodeRow[]
  onChange: (codes: CodeRow[]) => void
  onClose: () => void
  className?: string
}) {
  const [text, setText] = useState('')
  const [priceOpen, setPriceOpen] = useState(false)
  const list = useRef<HTMLDivElement>(null)
  const adder = useRef<HTMLInputElement>(null)
  const scanBurst = useScanBurst()
  // Wpisana cena idzie z pytaniem, więc nie może być schowana.
  const priced = codes.some((row) => row.price.trim() !== '')
  const showPrice = priceOpen || priced
  const eans = codes.map((row) => row.code)
  const canLookUp = useCan('DATA_ENTRY')
  const articles = useQuery({
    queryKey: ['stores', storeId, 'assistant-codes', eans],
    queryFn: () => fetchPromoArticles(storeId, eans),
    enabled: canLookUp && codes.length > 0,
    placeholderData: keepPreviousData,
  })

  const add = (typed: string) => {
    const found = codesFrom(typed)
    if (found.length === 0) {
      if (typed.trim()) toast.error('To nie jest kod EAN ani ITM8 (4-14 cyfr)')
      return
    }
    const { rows, skipped } = addCodes(codes, found)
    if (skipped > 0) toast.error(`W tabeli mieści się ${MAX_CODES} kodów, reszta została pominięta`)
    onChange(rows)
    setText('')
    requestAnimationFrame(() => list.current?.scrollTo({ top: list.current.scrollHeight }))
  }

  const edit = (id: number, changes: Partial<CodeRow>) =>
    onChange(codes.map((row) => (row.id === id ? { ...row, ...changes } : row)))

  /** Enter w ilości albo cenie wraca do pola kodu; kod zeskanowany w tym polu idzie do tabeli, a nie do liczby. */
  const onNumberKey = (event: KeyboardEvent<HTMLInputElement>, row: CodeRow, field: 'quantity' | 'price') => {
    const typed = scanBurst(event)
    if (!typed) return
    event.preventDefault()
    if (typed.kind === 'scan') {
      const value = event.currentTarget.value
      const code = scannedCode(value, typed.length)
      const { rows, skipped } = addCodes(
        codes.map((one) => (one.id === row.id ? { ...one, [field]: value.slice(0, -code.length) } : one)),
        codesFrom(code),
      )
      if (skipped > 0) toast.error(`W tabeli mieści się ${MAX_CODES} kodów, ten został pominięty`)
      onChange(rows)
    }
    adder.current?.focus()
  }

  return (
    <section aria-label="Kody do pytania" className={cn('flex min-h-0 flex-col', className)}>
      <div className="flex items-center gap-1 py-2 pr-2 pl-4">
        <h2 className="flex-1 font-medium">
          Kody {codes.length > 0 && <span className="text-muted-foreground tabular-nums">({codes.length})</span>}
        </h2>
        {codes.length > 0 && (
          <Button
            type="button"
            variant={showPrice ? 'secondary' : 'ghost'}
            size="sm"
            aria-pressed={showPrice}
            disabled={priced}
            title={priced ? 'Wyczyść wpisane ceny, żeby ukryć kolumnę' : showPrice ? 'Ukryj cenę' : 'Dopisz ceny'}
            onClick={() => setPriceOpen(!priceOpen)}
          >
            <BanknoteIcon />
            Cena
          </Button>
        )}
        {codes.length > 0 && (
          <Button
            type="button"
            variant="ghost"
            size="sm"
            onClick={() => {
              onChange([])
              toast.success('Wyczyszczono kody', { action: { label: 'Przywróć', onClick: () => onChange(codes) } })
            }}
          >
            Wyczyść
          </Button>
        )}
        <Button
          type="button"
          variant="ghost"
          size="icon-sm"
          aria-label="Zamknij tabelę kodów"
          title="Zamknij"
          onClick={onClose}
        >
          <XIcon />
        </Button>
      </div>
      <div className="px-3 pb-2">
        <Input
          ref={adder}
          value={text}
          inputMode="numeric"
          placeholder="Wklej albo zeskanuj EAN"
          aria-label="Dodaj kody EAN"
          onChange={(event) => setText(event.target.value)}
          onPaste={(event) => {
            event.preventDefault()
            add(text + event.clipboardData.getData('text'))
          }}
          onKeyDown={(event) => {
            if (!scanBurst(event)) return
            event.preventDefault()
            add(text)
          }}
        />
      </div>
      <div ref={list} className="min-h-0 flex-1 overflow-y-auto px-3 pb-3">
        {codes.length === 0 ? (
          <p className="px-1 py-2 text-sm text-muted-foreground">
            Zeskanuj kody albo wklej kolumnę z Excela (w drugiej kolumnie może być ilość), a w pytaniu napisz, co zrobić
            z tymi artykułami.
          </p>
        ) : (
          <table className="w-full text-sm">
            <thead className="sr-only">
              <tr>
                <th>Nr</th>
                <th>Artykuł</th>
                <th>{showPrice ? 'Ilość i cena' : 'Ilość'}</th>
                <th>Usuń</th>
              </tr>
            </thead>
            <tbody className="divide-y">
              {codes.map((row) => {
                const { id, code } = row
                const article = articles.data?.get(codeKey(code))
                return (
                  <tr key={id}>
                    <td className="w-7 py-1.5 align-top text-xs leading-5 text-muted-foreground tabular-nums">#{id}</td>
                    <td className="py-1.5 align-top">
                      <span className="block tabular-nums">{code}</span>
                      {article ? (
                        <span className="block text-xs break-words text-muted-foreground">
                          {article.name}
                          {article.regularPrice != null && (
                            <span className="whitespace-nowrap"> · {formatMoney(article.regularPrice)} zł</span>
                          )}
                        </span>
                      ) : (
                        articles.isSuccess &&
                        !articles.isPlaceholderData && (
                          <span className="block text-xs font-medium text-amber-900 dark:text-amber-200">
                            Nie ma w kartotece
                          </span>
                        )
                      )}
                    </td>
                    <td className="w-20 py-1 pl-2 align-top">
                      <span className="flex flex-col gap-1">
                        <Input
                          value={row.quantity}
                          inputMode="decimal"
                          placeholder="szt."
                          aria-label={`Ilość, kod ${code}`}
                          aria-invalid={badQuantity(row)}
                          className="h-8 px-2 text-right tabular-nums"
                          onChange={(event) => edit(id, { quantity: event.target.value })}
                          onKeyDown={(event) => onNumberKey(event, row, 'quantity')}
                        />
                        {showPrice && (
                          <Input
                            value={row.price}
                            inputMode="decimal"
                            placeholder="cena zł"
                            aria-label={`Cena w zł, kod ${code}`}
                            aria-invalid={badPrice(row)}
                            className="h-8 px-2 text-right tabular-nums"
                            onChange={(event) => edit(id, { price: event.target.value })}
                            onKeyDown={(event) => onNumberKey(event, row, 'price')}
                          />
                        )}
                      </span>
                    </td>
                    <td className="w-7 py-1 align-top">
                      <Button
                        type="button"
                        variant="ghost"
                        size="icon-xs"
                        className="text-muted-foreground"
                        aria-label={`Usuń kod ${code}`}
                        title="Usuń"
                        onClick={() => onChange(codes.filter((other) => other.id !== id))}
                      >
                        <XIcon />
                      </Button>
                    </td>
                  </tr>
                )
              })}
            </tbody>
          </table>
        )}
      </div>
    </section>
  )
}
