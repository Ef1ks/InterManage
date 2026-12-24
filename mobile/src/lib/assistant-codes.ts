import { keepPreviousData, useQuery } from '@tanstack/react-query'
import { useEffect, useState } from 'react'

import { api } from './api'
import type { ArticleCandidate } from './assistant-tasks'
import { withoutLeadingZeros } from './format'

// Tabela kodów przy pytaniu, jak frontend/src/features/assistant/question-text.ts.

/** Najwięcej kodów w tabeli przy jednym pytaniu (tyle promocji mieści jedna odpowiedź). */
export const MAX_CODES = 50

const HEADING = 'Kody z tabeli:'
const CODE = /^\d{4,14}$/

/** Kody z wklejonego tekstu: pierwsza kolumna wierszy z Excela albo kody po spacji, przecinku i średniku. */
export const codesFrom = (text: string) =>
  text
    .split(/\r?\n/)
    .flatMap((line) => line.split('\t')[0].split(/[\s,;]+/))
    .filter((code) => CODE.test(code))

/** Wklejona kolumna samych kodów (co najmniej dwa wiersze): jej miejsce jest w tabeli, nie w treści pytania. */
export function isCodeColumn(text: string) {
  const lines = text
    .split(/\r?\n/)
    .map((line) => line.split('\t')[0].trim())
    .filter(Boolean)
  return lines.length > 1 && lines.every((line) => CODE.test(line) && line.length >= 6)
}

/** Treść pytania z ponumerowaną listą kodów; model wie z instrukcji, czym jest ta lista. */
export const withCodes = (text: string, codes: string[]) =>
  codes.length === 0
    ? text
    : `${text ? `${text}\n\n` : ''}${HEADING}\n${codes.map((code, index) => `${index + 1}. ${code}`).join('\n')}`

/** Pytanie z rozmowy rozdzielone na tekst osoby i kody z tabeli. */
export function splitCodes(content: string): { text: string; codes: string[] } {
  const start = content.lastIndexOf(`${HEADING}\n`)
  if (start < 0) return { text: content, codes: [] }
  return {
    text: content.slice(0, start).trim(),
    codes: content
      .slice(start + HEADING.length)
      .trim()
      .split('\n')
      .map((line) => line.replace(/^\d+\. /, '')),
  }
}

type CodeArticle = { code: string; name: string | null; brand: string | null; regularPrice: number | null }

/** Nazwa i cena z kartoteki przy kodach tabeli, pod kluczem kodu bez zer wiodących. */
export function useCodeArticles(storeId: string, codes: string[], enabled: boolean) {
  return useQuery({
    queryKey: ['stores', storeId, 'assistant-codes', codes],
    queryFn: async () => {
      const params = codes.map((code) => `code=${encodeURIComponent(code)}`).join('&')
      const found = await api<CodeArticle[]>(`/stores/${storeId}/promotion-setup/articles?${params}`)
      return new Map(found.map((article) => [article.code, article]))
    },
    enabled: enabled && codes.length > 0,
    placeholderData: keepPreviousData,
  })
}

export const codeKey = withoutLeadingZeros

export const MIN_SEARCH_LENGTH = 3
/** Przerwa w pisaniu, po której wyszukiwarka pyta serwer. */
const SEARCH_DELAY_MS = 300

export const longEnough = (query: string) => query.replace(/\s+/g, '').length >= MIN_SEARCH_LENGTH

/** Artykuły z kartoteki: słowa w dowolnej kolejności i jako fragmenty, marka, EAN albo ITM8. */
export function useArticleSearch(storeId: string, text: string) {
  const [query, setQuery] = useState('')
  useEffect(() => {
    const timer = setTimeout(() => setQuery(text.trim()), SEARCH_DELAY_MS)
    return () => clearTimeout(timer)
  }, [text])
  return useQuery({
    queryKey: ['product-search', storeId, query],
    queryFn: () =>
      api<(ArticleCandidate & { id: string })[]>(
        `/stores/${storeId}/deli-order/products?query=${encodeURIComponent(query)}`,
      ),
    enabled: longEnough(query),
    staleTime: 60_000,
    placeholderData: keepPreviousData,
  })
}
