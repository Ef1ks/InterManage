import { useQueryClient } from '@tanstack/react-query'
import { createContext, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from 'react'

import { api, ApiError, readStored, restoreSession, setToken, setUnauthorizedHandler, writeStored } from './api'
import { unregisterPush } from './push'
import type { Me, MobileLogin, StoreSummary, TwoFactorChallenge } from './types'

const STORE_KEY = 'intermanage.store'

type AuthState = {
  /** `undefined` = jeszcze sprawdzamy zapamiętaną sesję. */
  me: Me | null | undefined
  store: StoreSummary | null
  /** Loguje albo zwraca krok z kodem, gdy konto ma weryfikację dwuetapową. */
  login: (username: string, password: string) => Promise<TwoFactorChallenge | null>
  /** Drugi krok logowania: kod z aplikacji uwierzytelniającej albo z maila. */
  verifyTwoFactor: (challenge: string, code: string) => Promise<void>
  /** „Wyślij kod ponownie” przy kodach na e-mail. */
  resendTwoFactor: (challenge: string) => Promise<TwoFactorChallenge>
  logout: () => Promise<void>
  selectStore: (storeId: string) => void
  /** Karta artykułu jak w API (`Access.ARTICLE_STATS`): Magazyn, raporty sprzedaży albo wprowadzanie danych. */
  canSeeArticles: boolean
  /** Raporty sprzedaży w wybranym sklepie (`SALES:VIEW`). */
  canSeeReports: boolean
  /** Sklepy konta z uprawnieniem Wyniki sklepów (`STORE_RESULTS`), w kolejności listy sklepów. */
  resultStores: StoreSummary[]
}

const AuthContext = createContext<AuthState | null>(null)

export function AuthProvider({ children }: { children: ReactNode }) {
  const queryClient = useQueryClient()
  const [me, setMe] = useState<Me | null | undefined>(undefined)
  const [storeId, setStoreId] = useState<string | null>(null)

  const signOut = useCallback(async () => {
    setToken(null)
    queryClient.clear()
    setMe(null)
  }, [queryClient])

  useEffect(() => {
    setUnauthorizedHandler(() => {
      queryClient.clear()
      setMe(null)
    })
    let cancelled = false
    void (async () => {
      const [token, savedStore] = await Promise.all([restoreSession(), readStored(STORE_KEY)])
      if (cancelled) return
      setStoreId(savedStore)
      if (!token) return setMe(null)
      try {
        const current = await api<Me>('/auth/me')
        if (!cancelled) setMe(current)
      } catch (error) {
        // Bez internetu nie wylogowujemy: token zostaje, a ekran logowania pozwoli spróbować ponownie.
        if (!cancelled) setMe(null)
        if (error instanceof ApiError && error.status === 401) setToken(null)
      }
    })()
    return () => {
      cancelled = true
      setUnauthorizedHandler(null)
    }
  }, [queryClient])

  const signIn = useCallback((result: MobileLogin) => {
    if (result.me.passwordChangeRequired) {
      throw new ApiError('Najpierw ustaw własne hasło w aplikacji w przeglądarce, potem zaloguj się tutaj.', 403)
    }
    setToken(result.token)
    setMe(result.me)
  }, [])

  const login = useCallback(
    async (username: string, password: string) => {
      const result = await api<MobileLogin | TwoFactorChallenge>('/auth/mobile/login', {
        method: 'POST',
        json: { username, password },
      })
      if ('twoFactorRequired' in result) return result
      signIn(result)
      return null
    },
    [signIn],
  )

  const verifyTwoFactor = useCallback(
    async (challenge: string, code: string) => {
      signIn(await api<MobileLogin>('/auth/mobile/login/two-factor', { method: 'POST', json: { challenge, code } }))
    },
    [signIn],
  )

  const resendTwoFactor = useCallback(
    (challenge: string) =>
      api<TwoFactorChallenge>('/auth/mobile/login/two-factor/resend', { method: 'POST', json: { challenge } }),
    [],
  )

  const logout = useCallback(async () => {
    // Najpierw token push, póki konto jest jeszcze zalogowane.
    await unregisterPush()
    try {
      await api('/auth/logout', { method: 'POST' })
    } catch {
      // Token jest bezstanowy, wystarczy go zapomnieć.
    }
    await signOut()
  }, [signOut])

  const selectStore = useCallback((id: string) => {
    setStoreId(id)
    writeStored(STORE_KEY, id)
  }, [])

  const value = useMemo<AuthState>(() => {
    const stores = me?.stores ?? []
    // Zapamiętany sklep mógł przestać być dostępny: wtedy pierwszy z listy, jak useCurrentStore w aplikacji.
    const store = stores.find((item) => item.id === storeId) ?? stores[0] ?? null
    // Uprawnienia, ranga i zlecanie zadań z rangi konta w wybranym sklepie (hierarchia sklepu).
    const scoped: Me | null | undefined =
      me && store && me.storePermissions
        ? {
            ...me,
            permissions: me.storePermissions[store.id] ?? {},
            roleName: me.storeRoles?.[store.id] ?? me.roleName,
            canAssignTasks: me.owner || (me.taskAssignStores ?? []).includes(store.id),
            seesTeam: (me.teamStores ?? []).includes(store.id),
          }
        : me
    const permissions = scoped?.permissions ?? {}
    return {
      me: scoped,
      store,
      login,
      verifyTwoFactor,
      resendTwoFactor,
      logout,
      selectStore,
      canSeeArticles: !!me && (me.owner || !!permissions.INVENTORY || !!permissions.SALES || !!permissions.DATA_ENTRY),
      canSeeReports: !!me && (me.owner || !!permissions.SALES),
      resultStores: me ? stores.filter((item) => me.owner || !!me.storePermissions?.[item.id]?.STORE_RESULTS) : [],
    }
  }, [me, storeId, login, verifyTwoFactor, resendTwoFactor, logout, selectStore])

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>
}

export function useAuth() {
  const context = useContext(AuthContext)
  if (!context) throw new Error('useAuth poza AuthProvider')
  return context
}
