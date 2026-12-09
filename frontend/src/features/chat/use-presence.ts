import { useEffect } from 'react'

import { useMe } from '@/features/auth/api'
import { api } from '@/lib/api'
import { lastActivity } from '@/lib/last-activity'

/** Serwer uznaje konto za „online” 3 minuty po zgłoszeniu (ChatService.ONLINE), więc co 2 minuty wystarczy. */
const EVERY_MS = 2 * 60_000
/** Ruch w którejkolwiek karcie w tym czasie = ktoś korzysta z aplikacji. */
const ACTIVE_WITHIN_MS = 3 * 60_000

/**
 * Obecność do czatu („online”, „ostatnio 5 min temu”): co 2 minuty, gdy karta jest widoczna i ktoś niedawno ruszał
 * myszą albo klawiaturą. Samo odświeżanie danych w tle obecności nie daje.
 */
export function usePresenceHeartbeat() {
  const { data: me } = useMe()
  const userId = me?.id
  useEffect(() => {
    if (!userId) return
    const beat = () => {
      if (document.visibilityState !== 'visible') return
      if (Date.now() - lastActivity() > ACTIVE_WITHIN_MS) return
      void api('/chat/presence', { method: 'POST' }).catch(() => undefined)
    }
    beat()
    const timer = window.setInterval(beat, EVERY_MS)
    document.addEventListener('visibilitychange', beat)
    return () => {
      window.clearInterval(timer)
      document.removeEventListener('visibilitychange', beat)
    }
  }, [userId])
}
