import { createSlice, type PayloadAction } from '@reduxjs/toolkit'

/**
 * Niezapisana karta produkcji garmażu albo karta HACCP rzeźni. `base` to wersja karty, od której zaczęto
 * (`id:updatedAt` albo `new`): gdy karta zmieniła się na serwerze, szkic do niej już nie pasuje i jest pomijany.
 */
export type CardDraft<Row = unknown> = { base: string; date: string; rows: Row[] }

type CardDraftState = { drafts: Record<string, CardDraft> }

/** Klucz szkicu: rodzaj karty, sklep i karta (`new` dla nowej). */
export function cardDraftKey(kind: 'deli' | 'butcher', storeId: string, cardId: string | undefined) {
  return `${kind}:${storeId}:${cardId ?? 'new'}`
}

export function cardDraftBase(card: { id: string; updatedAt: string } | null) {
  return card ? `${card.id}:${card.updatedAt}` : 'new'
}

const STORAGE_KEY = 'intermanage.cardDrafts'

function readStored(): CardDraftState {
  try {
    const value = JSON.parse(localStorage.getItem(STORAGE_KEY) ?? 'null') as Partial<CardDraftState> | null
    if (value && typeof value.drafts === 'object' && value.drafts) return { drafts: value.drafts }
  } catch {
    // Brak localStorage albo zepsuty JSON.
  }
  return { drafts: {} }
}

export function persistCardDrafts(state: CardDraftState) {
  try {
    localStorage.setItem(STORAGE_KEY, JSON.stringify(state))
  } catch {
    // Tryb prywatny albo pełny dysk: szkic działa do odświeżenia strony.
  }
}

/**
 * Karta w trakcie wypełniania zostaje po przejściu do innej zakładki, strony i po odświeżeniu, a znika po zapisaniu,
 * usunięciu karty albo odrzuceniu zmian.
 */
const cardDraftSlice = createSlice({
  name: 'cardDraft',
  initialState: readStored,
  reducers: {
    saveCardDraft(state, action: PayloadAction<{ key: string; draft: CardDraft }>) {
      state.drafts[action.payload.key] = action.payload.draft
    },
    clearCardDraft(state, action: PayloadAction<string>) {
      delete state.drafts[action.payload]
    },
  },
})

export const { saveCardDraft, clearCardDraft } = cardDraftSlice.actions
export default cardDraftSlice.reducer
