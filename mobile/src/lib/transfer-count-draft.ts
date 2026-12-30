import { File, Paths } from 'expo-file-system'
import { useEffect, useRef, useState } from 'react'

import type { ArticleCandidate } from './assistant-tasks'

/** Towar spoza MM, który też przyszedł. */
export type CountExtra = { article: ArticleCandidate; quantity: string }

/** Wpisane przez magazyniera, a jeszcze niezatwierdzone. Puste pole przyjmuje ilość z dokumentu. */
export type CountDraft = {
  quantities: Record<string, string>
  notes: Record<string, string>
  extras: CountExtra[]
}

const EMPTY: CountDraft = { quantities: {}, notes: {}, extras: [] }

/*
 * Liczenie palety trwa, a telefon w tym czasie dzwoni i gaśnie: ilości zapisują się w telefonie po każdej zmianie i
 * wracają po zamknięciu aplikacji, aż do zatwierdzenia. Jeden plik na MM; ponowne liczenie zaczyna od zera.
 */
const file = (name: string) => new File(Paths.document, `transfer-count-${name}.json`)

let writing: Promise<unknown> = Promise.resolve()

function save(name: string, draft: CountDraft | null) {
  const content = draft && JSON.stringify(draft)
  // Zapisy po kolei, żeby starszy nie nadpisał nowszego.
  writing = writing
    .then(() => {
      const target = file(name)
      if (content !== null) return target.write(content)
      if (target.exists) target.delete()
    })
    .catch(() => undefined)
}

/** `draft` puste = jeszcze wczytujemy to, co zostało w telefonie. */
export function useCountDraft(name: string) {
  const [draft, setDraft] = useState<CountDraft | null>(null)
  const latest = useRef<CountDraft>(EMPTY)

  useEffect(() => {
    let active = true
    const restore = async () => {
      let saved = EMPTY
      try {
        const source = file(name)
        if (source.exists) saved = { ...EMPTY, ...(JSON.parse(await source.text()) as Partial<CountDraft>) }
      } catch {
        // Uszkodzony plik: liczenie od początku.
      }
      if (!active) return
      latest.current = saved
      setDraft(saved)
    }
    void restore()
    return () => {
      active = false
    }
  }, [name])

  /** Zmiana liczona od najnowszego stanu, więc szybkie wpisy w dwóch polach się nie gubią. */
  const [change] = useState(() => (update: (current: CountDraft) => CountDraft) => {
    latest.current = update(latest.current)
    setDraft(latest.current)
    save(name, latest.current)
  })
  const clear = () => save(name, null)
  return { draft, change, clear }
}
