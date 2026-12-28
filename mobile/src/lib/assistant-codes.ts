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
const QUANTITY = /^\d{1,6}([.,]\d{1,3})?$/
const PRICE = /^\d{1,5}([.,]\d{1,2})?$/

/**
 * Wiersz tabeli. `id` to numer, którym osoba wskazuje kod w pytaniu („#2 po 5,99”): nie zmienia się po usunięciu
 * innego wiersza. Ilość i cena zostają takie, jak wpisane; puste = nie podano.
 */
export type CodeRow = { id: number; code: string; quantity: string; price: string }

type FoundCode = Omit<CodeRow, 'id'>

const isPositive = (text: string, pattern: RegExp) =>
  pattern.test(text.trim()) && Number(text.trim().replace(',', '.')) > 0

export const badQuantity = (row: CodeRow) => row.quantity.trim() !== '' && !isPositive(row.quantity, QUANTITY)
export const badPrice = (row: CodeRow) => row.price.trim() !== '' && !isPositive(row.price, PRICE)

/**
 * Kody z wklejonego tekstu: wiersze z Excela (kod, a w następnych kolumnach ilość i cena, gdy są liczbami) albo kody
 * po spacji, przecinku i średniku. Ułamek w drugiej kolumnie to raczej cena niż ilość, więc go nie zgadujemy.
 */
export const codesFrom = (text: string): FoundCode[] =>
  text.split(/\r?\n/).flatMap((line) => {
    const [first, second = '', third = ''] = line.split('\t').map((cell) => cell.trim())
    const codes = first.split(/[\s,;]+/).filter((code) => CODE.test(code))
    const quantity = codes.length === 1 && /^\d{1,6}$/.test(second) && isPositive(second, QUANTITY) ? second : ''
    const price = quantity && isPositive(third, PRICE) ? third : ''
    return codes.map((code) => ({ code, quantity, price }))
  })

/** Wklejona kolumna samych kodów (co najmniej dwa wiersze): jej miejsce jest w tabeli, nie w treści pytania. */
export function isCodeColumn(text: string) {
  const lines = text
    .split(/\r?\n/)
    .map((line) => line.split('\t')[0].trim())
    .filter(Boolean)
  return lines.length > 1 && lines.every((line) => CODE.test(line) && line.length >= 6)
}

/** Dopisuje kody bez powtórek; kod, który już jest, dostaje tylko brakującą ilość i cenę. */
export function addCodes(rows: CodeRow[], found: FoundCode[]) {
  const next = [...rows]
  let skipped = 0
  for (const one of found) {
    const index = next.findIndex((row) => row.code === one.code)
    if (index >= 0) {
      const row = next[index]
      next[index] = { ...row, quantity: row.quantity || one.quantity, price: row.price || one.price }
    } else if (next.length >= MAX_CODES) skipped += 1
    else next.push({ id: Math.max(0, ...next.map((row) => row.id)) + 1, ...one })
  }
  return { rows: next, skipped }
}

const MARKER = /#(\d+)(?!\d) ?/g

/** Tekst bez numerów kodów, których nie ma już w tabeli. */
export const withoutMarkers = (text: string, removed: number[]) =>
  removed.length === 0 ? text : text.replace(MARKER, (all, id) => (removed.includes(Number(id)) ? '' : all))

/**
 * Niewysłane pytanie wraca przed to, co osoba zdążyła dopisać: nowsze kody dostają kolejne numery, także w tekście.
 */
export function restoreCodes(sent: CodeRow[], current: CodeRow[], currentText: string) {
  const { rows } = addCodes(
    sent,
    current.map(({ code, quantity, price }) => ({ code, quantity, price })),
  )
  const ids = new Map(current.map((row) => [row.id, rows.find((other) => other.code === row.code)?.id]))
  return {
    rows,
    text: currentText.replace(MARKER, (all, id) => {
      const next = ids.get(Number(id))
      return next === undefined ? all : all.replace(id, String(next))
    }),
  }
}

const decimal = (text: string) => text.trim().replace('.', ',')

function codeLine(row: CodeRow) {
  const details = [
    row.quantity.trim() && `ilość ${decimal(row.quantity)}`,
    row.price.trim() && `cena ${decimal(row.price)} zł`,
  ].filter(Boolean)
  return `${row.id}. ${row.code}${details.length > 0 ? ` – ${details.join(', ')}` : ''}`
}

/** Treść pytania z ponumerowaną listą kodów; model wie z instrukcji, czym jest ta lista. */
export const withCodes = (text: string, rows: CodeRow[]) =>
  rows.length === 0 ? text : `${text ? `${text}\n\n` : ''}${HEADING}\n${rows.map(codeLine).join('\n')}`

/** Pytanie z rozmowy rozdzielone na tekst osoby i wiersze tabeli (`1. 590… – ilość 5`). */
export function splitCodes(content: string): { text: string; codes: string[] } {
  const start = content.lastIndexOf(`${HEADING}\n`)
  if (start < 0) return { text: content, codes: [] }
  return {
    text: content.slice(0, start).trim(),
    codes: content
      .slice(start + HEADING.length)
      .trim()
      .split('\n'),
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
