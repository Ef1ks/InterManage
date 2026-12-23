import { useCallback, useEffect } from 'react'
import { useQueryClient, type QueryClient } from '@tanstack/react-query'
import { useNavigate } from 'react-router'
import { toast } from 'sonner'

import { meQueryKey } from '@/features/auth/api'
import { api, ApiError } from '@/lib/api'
import { hideScreensaver, showScreensaver } from '@/lib/screensaver-now'
import type { PinSettings } from '@/lib/types'

/** Jeden klawisz, którego nie używa ani przeglądarka, ani aplikacja, i którego nie wysyła skaner. */
export const LOCK_KEY = 'F9'

/** Blokada i odblokowanie w jednej karcie obejmują też pozostałe karty aplikacji (zdarzenie `storage`). */
const LOCKED_KEY = 'intermanage.locked'
const UNLOCKED_KEY = 'intermanage.unlocked'

let locking = false

function announce(key: string) {
  try {
    window.localStorage.setItem(key, String(Date.now()))
  } catch {
    // Bez localStorage pozostałe karty dowiedzą się przy najbliższym żądaniu.
  }
}

/** Jak przy 401: dane konta znikają z pamięci, RequireAuth przenosi na logowanie z kontami w tle. */
export function forgetAccount(queryClient: QueryClient) {
  queryClient.removeQueries({ predicate: (query) => query.queryKey[0] !== meQueryKey[0] })
  queryClient.setQueryData(meQueryKey, null)
}

/**
 * Blokada ekranu na życzenie: wygaszacz od razu, konto do tła (`POST /api/auth/lock`), powrót PIN-em na logowaniu.
 * Działa też przy wyłączonym automatycznym wylogowywaniu. Konta z wyłączonym PIN-em serwer nie blokuje, więc zamiast
 * pozornej blokady jest podpowiedź, gdzie włączyć PIN.
 */
export function useLockScreen() {
  const queryClient = useQueryClient()
  const navigate = useNavigate()

  return useCallback(async () => {
    if (locking) return
    locking = true
    showScreensaver()
    try {
      const { pinRequired } = await api<PinSettings>('/auth/pin')
      if (!pinRequired) {
        hideScreensaver()
        toast.error('Ekran nie został zablokowany', {
          description: 'Twoje konto nie wymaga PIN-u. Włącz go w Moim koncie.',
          action: { label: 'Moje konto', onClick: () => navigate('/konto') },
        })
        return
      }
      await api('/auth/lock', { method: 'POST' })
    } catch (error) {
      // 401 = konto jest już zablokowane (np. w innej karcie). Inny błąd: ekran znika, ale sesja na serwerze została.
      if (!(error instanceof ApiError && error.status === 401)) {
        toast.warning('Blokada nie dotarła do serwera', {
          description: 'Po odświeżeniu strony konto może otworzyć się bez PIN-u. Sprawdź połączenie.',
          duration: Infinity,
        })
      }
    } finally {
      locking = false
    }
    announce(LOCKED_KEY)
    forgetAccount(queryClient)
  }, [queryClient, navigate])
}

/** Klawisz blokady w całej aplikacji (także w oknach i polach) i blokada z innej karty. */
export function useLockShortcut() {
  const queryClient = useQueryClient()
  const lock = useLockScreen()

  useEffect(() => {
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key !== LOCK_KEY || event.ctrlKey || event.altKey || event.shiftKey || event.metaKey) return
      event.preventDefault()
      event.stopPropagation()
      if (!event.repeat) void lock()
    }
    const onStorage = (event: StorageEvent) => {
      if (event.key !== LOCKED_KEY || !event.newValue) return
      showScreensaver()
      forgetAccount(queryClient)
    }
    window.addEventListener('keydown', onKeyDown, true)
    window.addEventListener('storage', onStorage)
    return () => {
      window.removeEventListener('keydown', onKeyDown, true)
      window.removeEventListener('storage', onStorage)
    }
  }, [lock, queryClient])
}

/** Po wejściu na konto z ekranu logowania pozostałe zablokowane karty też wracają do pracy. */
export function announceUnlock() {
  announce(UNLOCKED_KEY)
}

/** Ekran logowania: konto odblokowane w innej karcie otwiera się też tutaj. */
export function useUnlockFromOtherTab() {
  const queryClient = useQueryClient()
  useEffect(() => {
    const onStorage = (event: StorageEvent) => {
      if (event.key !== UNLOCKED_KEY || !event.newValue) return
      hideScreensaver()
      void queryClient.invalidateQueries({ queryKey: meQueryKey })
    }
    window.addEventListener('storage', onStorage)
    return () => window.removeEventListener('storage', onStorage)
  }, [queryClient])
}
