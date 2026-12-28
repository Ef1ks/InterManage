import { type KeyboardEvent, useRef } from 'react'

import { isScannerLineFeed } from '@/lib/use-block-scanner-shortcuts'

/** Skaner wpisuje znaki co kilka–kilkanaście ms, człowiek dużo wolniej. */
const SCANNER_KEY_GAP_MS = 35
/** Najkrótszy kod ze skanera (EAN-8). */
const SCANNER_MIN_LENGTH = 8

/**
 * Rozpoznaje skaner w polu tekstu: seria szybko wpisanych znaków zakończona Enterem albo LF. Zwraca, co zrobić z
 * klawiszem: `scan` z długością kodu, `enter` albo `null` (zwykłe pisanie).
 */
export function useScanBurst() {
  const burst = useRef({ count: 0, last: 0 })
  return (event: KeyboardEvent): { kind: 'scan'; length: number } | { kind: 'enter' } | null => {
    if (event.nativeEvent.isComposing) return null
    const now = event.timeStamp
    if (event.key.length === 1 && !event.ctrlKey && !event.metaKey && !event.altKey) {
      const fast = now - burst.current.last < SCANNER_KEY_GAP_MS
      burst.current = { count: fast ? burst.current.count + 1 : 1, last: now }
      return null
    }
    if (!(event.key === 'Enter' && !event.shiftKey) && !isScannerLineFeed(event)) return null
    const { count, last } = burst.current
    burst.current = { count: 0, last: 0 }
    return count >= SCANNER_MIN_LENGTH && now - last < SCANNER_KEY_GAP_MS * 3
      ? { kind: 'scan', length: count }
      : { kind: 'enter' }
  }
}

function validEan(code: string) {
  if (!/^(\d{8}|\d{12,14})$/.test(code)) return false
  const sum = [...code].reverse().reduce((total, digit, index) => total + Number(digit) * (index % 2 === 0 ? 1 : 3), 0)
  return sum % 10 === 0
}

/**
 * Kod ze skanera z końca tekstu. Skaner potrafi się zaciąć po pierwszych znakach i seria jest wtedy za krótka: gdy sama
 * nie jest poprawnym EAN-em, a z cyframi przed nią jest, liczy się całość.
 */
export function scannedCode(text: string, length: number) {
  const typed = text.slice(-length)
  if (validEan(typed)) return typed
  const digits = /\d+$/.exec(text)?.[0] ?? ''
  const longer = [8, 12, 13, 14]
    .filter((size) => size > length && size <= digits.length)
    .map((size) => digits.slice(-size))
    .find(validEan)
  return longer ?? typed
}
