import { useRef, useState } from 'react'
import { keepPreviousData, useQuery } from '@tanstack/react-query'
import { XIcon } from 'lucide-react'
import { toast } from 'sonner'

import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { useCan } from '@/features/auth/api'
import { formatMoney } from '@/features/documents/format'
import { fetchPromoArticles } from '@/features/promo-setup/api'
import { codeKey } from '@/features/promo-setup/promo-rows'
import { isScannerLineFeed } from '@/lib/use-block-scanner-shortcuts'
import { cn } from '@/lib/utils'

import { codesFrom, MAX_CODES } from './question-text'

/**
 * Kody, których dotyczy pytanie: wklejona kolumna z Excela, skaner albo wpisywanie. Osoba pisze obok tylko, co z nimi
 * zrobić; kody idą razem z pytaniem. Nazwa i cena z kartoteki pokazują od razu, czy to właściwy towar.
 */
export function CodeTable({
  storeId,
  codes,
  onChange,
  onClose,
  className,
}: {
  storeId: string
  codes: string[]
  onChange: (codes: string[]) => void
  onClose: () => void
  className?: string
}) {
  const [text, setText] = useState('')
  const list = useRef<HTMLDivElement>(null)
  const canLookUp = useCan('DATA_ENTRY')
  const articles = useQuery({
    queryKey: ['stores', storeId, 'assistant-codes', codes],
    queryFn: () => fetchPromoArticles(storeId, codes),
    enabled: canLookUp && codes.length > 0,
    placeholderData: keepPreviousData,
  })

  const add = (typed: string) => {
    const found = codesFrom(typed)
    if (found.length === 0) {
      if (typed.trim()) toast.error('To nie jest kod EAN ani ITM8 (4-14 cyfr)')
      return
    }
    const next = [...new Set([...codes, ...found])]
    if (next.length > MAX_CODES) toast.error(`W tabeli mieści się ${MAX_CODES} kodów, reszta została pominięta`)
    onChange(next.slice(0, MAX_CODES))
    setText('')
    requestAnimationFrame(() => list.current?.scrollTo({ top: list.current.scrollHeight }))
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
            if (event.key !== 'Enter' && !isScannerLineFeed(event)) return
            event.preventDefault()
            add(text)
          }}
        />
      </div>
      <div ref={list} className="min-h-0 flex-1 overflow-y-auto px-3 pb-3">
        {codes.length === 0 ? (
          <p className="px-1 py-2 text-sm text-muted-foreground">
            Wklej całą kolumnę z Excela, a w pytaniu napisz, co zrobić z tymi artykułami.
          </p>
        ) : (
          <table className="w-full text-sm">
            <thead className="sr-only">
              <tr>
                <th>Nr</th>
                <th>Artykuł</th>
                <th>Usuń</th>
              </tr>
            </thead>
            <tbody className="divide-y">
              {codes.map((code, index) => {
                const article = articles.data?.get(codeKey(code))
                return (
                  <tr key={code}>
                    <td className="w-7 py-1.5 align-top text-xs leading-5 text-muted-foreground tabular-nums">
                      {index + 1}.
                    </td>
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
                    <td className="w-7 py-1 align-top">
                      <Button
                        type="button"
                        variant="ghost"
                        size="icon-xs"
                        className="text-muted-foreground"
                        aria-label={`Usuń kod ${code}`}
                        title="Usuń"
                        onClick={() => onChange(codes.filter((other) => other !== code))}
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
