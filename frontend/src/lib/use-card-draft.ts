import { useCallback, useEffect, useRef, useState } from 'react'

import { useAppDispatch, useAppSelector } from '@/store'
import { clearCardDraft, saveCardDraft, type CardDraft } from '@/store/cardDraftSlice'

/**
 * Niezapisane zmiany karty (produkcji garmażu albo HACCP rzeźni) z poprzedniego wejścia, o ile karta od tamtej pory nie
 * zmieniła się na serwerze. Czytane raz, przy otwarciu karty.
 */
export function useRestoredCardDraft<Row>(key: string, base: string): CardDraft<Row> | undefined {
  const stored = useAppSelector((state) => state.cardDraft.drafts[key]) as CardDraft<Row> | undefined
  const [restored] = useState(() => (stored?.base === base ? stored : undefined))
  return restored
}

/**
 * Zmienione dane karty trafiają do szkicu na bieżąco, a powrót do stanu karty go usuwa, więc wyjście do innej zakładki
 * albo strony niczego nie gubi. `clear` po zapisie albo usunięciu karty.
 */
export function useKeepCardDraft<Row>(key: string, base: string, date: string, rows: Row[], dirty: boolean) {
  const dispatch = useAppDispatch()
  // Po zapisie albo usunięciu karty szkic nie może wrócić z ostatniej zmiany stanu.
  const done = useRef(false)

  useEffect(() => {
    if (done.current) return
    if (dirty) dispatch(saveCardDraft({ key, draft: { base, date, rows } }))
    else dispatch(clearCardDraft(key))
  }, [dispatch, key, base, date, rows, dirty])

  return useCallback(() => {
    done.current = true
    dispatch(clearCardDraft(key))
  }, [dispatch, key])
}
