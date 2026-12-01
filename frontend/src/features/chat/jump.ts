/*
 * Przejście do wiadomości (klik w cytat, wynik szukania): rozmowa doczytuje starsze porcje, aż ją znajdzie
 * (najwyżej MAX_JUMP_PAGES), potem przewija i na chwilę ją podświetla. Prośba jest jedna na stronę.
 */
export const MAX_JUMP_PAGES = 120
/** {@code conversationId} puste: bieżąca rozmowa (cytat). */
type JumpRequest = { conversationId: string | null; messageId: string }
let pendingJump: JumpRequest | null = null
const jumpListeners = new Set<() => void>()

export function requestJump(conversationId: string | null, messageId: string) {
  pendingJump = { conversationId, messageId }
  jumpListeners.forEach((listener) => listener())
}

export function clearJump() {
  pendingJump = null
  jumpListeners.forEach((listener) => listener())
}

export function subscribeJump(listener: () => void) {
  jumpListeners.add(listener)
  return () => jumpListeners.delete(listener)
}

export function pendingJumpOf() {
  return pendingJump
}
