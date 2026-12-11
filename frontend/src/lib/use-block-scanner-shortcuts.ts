import { useEffect } from 'react'

/** Ctrl+J: tak przeglądarka widzi znak LF, którym część skanerów kończy kod (zamiast albo po Enterze). */
export function isScannerLineFeed(event: Pick<KeyboardEvent, 'key' | 'ctrlKey' | 'metaKey' | 'altKey' | 'shiftKey'>) {
  return (event.ctrlKey || event.metaKey) && !event.altKey && !event.shiftKey && event.key.toLowerCase() === 'j'
}

/**
 * Blokuje Ctrl+J w całej aplikacji: skaner kończący kod znakiem LF otwierał w Chrome okno pobranych.
 * Samo preventDefault, bez zatrzymywania zdarzenia, więc pola mogą potraktować LF jak Enter (`isScannerLineFeed`).
 */
export function useBlockScannerShortcuts() {
  useEffect(() => {
    const onKeyDown = (event: KeyboardEvent) => {
      if (isScannerLineFeed(event)) event.preventDefault()
    }
    window.addEventListener('keydown', onKeyDown, true)
    return () => window.removeEventListener('keydown', onKeyDown, true)
  }, [])
}
