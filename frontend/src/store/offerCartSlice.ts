import { createSlice, type PayloadAction } from '@reduxjs/toolkit'

import { isUuid } from '@/lib/uuid'

/** Pozycja koszyka u hurtowni: numer towaru z katalogu ofert i ilość. Nazwy i ceny zawsze podaje serwer. */
export type OfferCartItem = { id: number; quantity: number }

type OfferCartState = Record<string, OfferCartItem[]>

const STORAGE_KEY = 'intermanage.offerCart'

const isItem = (item: unknown): item is OfferCartItem => {
  const value = item as Partial<OfferCartItem> | null
  return typeof value?.id === 'number' && typeof value.quantity === 'number' && value.quantity > 0
}

function readStored(): OfferCartState {
  try {
    const value = JSON.parse(localStorage.getItem(STORAGE_KEY) ?? 'null') as Record<string, unknown> | null
    if (value && typeof value === 'object') {
      return Object.fromEntries(
        Object.entries(value)
          .filter(([store, items]) => isUuid(store) && Array.isArray(items))
          .map(([store, items]) => [store, (items as unknown[]).filter(isItem)]),
      )
    }
  } catch {
    // Brak localStorage albo zepsuty JSON.
  }
  return {}
}

export function persistOfferCart(state: OfferCartState) {
  try {
    const filled = Object.fromEntries(Object.entries(state).filter(([, items]) => items.length > 0))
    localStorage.setItem(STORAGE_KEY, JSON.stringify(filled))
  } catch {
    // Tryb prywatny albo pełny dysk: koszyk działa do odświeżenia strony.
  }
}

/** Koszyki zamawiacza (Oferty hurtowni), po jednym na sklep; zostają po odświeżeniu strony. */
const offerCartSlice = createSlice({
  name: 'offerCart',
  initialState: readStored(),
  reducers: {
    /** Ustawia ilość towaru; zero wyjmuje go z koszyka, a nowy dokłada na koniec. */
    setOfferQuantity(state, { payload }: PayloadAction<{ storeId: string; id: number; quantity: number }>) {
      const items = (state[payload.storeId] ??= [])
      const index = items.findIndex((item) => item.id === payload.id)
      const quantity = Math.round(payload.quantity * 1000) / 1000
      if (quantity <= 0) {
        if (index >= 0) items.splice(index, 1)
      } else if (index >= 0) {
        items[index].quantity = quantity
      } else {
        items.push({ id: payload.id, quantity })
      }
    },
    /** Zastępuje cały koszyk sklepu (opróżnienie, złożone zamówienie i „Przywróć”). */
    setOfferCart(state, { payload }: PayloadAction<{ storeId: string; items: OfferCartItem[] }>) {
      state[payload.storeId] = payload.items
    },
  },
})

export const { setOfferQuantity, setOfferCart } = offerCartSlice.actions
export default offerCartSlice.reducer
