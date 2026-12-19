import { Activity, type ContextType, type ReactNode, useContext, useEffect, useMemo, useRef, useState } from 'react'
import {
  createPath,
  resolvePath,
  UNSAFE_DataRouterContext as DataRouterContext,
  UNSAFE_LocationContext as LocationContext,
  UNSAFE_NavigationContext as NavigationContext,
  useOutlet,
} from 'react-router'

import type { AppWindowsController } from '@/features/windows/use-app-windows'
import { useKeepWindowData } from '@/features/windows/use-keep-window-data'
import { WindowStoreContext } from '@/lib/window-store'

type Kept = { location: ContextType<typeof LocationContext>; outlet: ReactNode; storeId: string | null }

/**
 * Strony otwartych kart. Widać bieżącą, a pozostałe, na których już ktoś był, czekają ukryte (React `<Activity>`):
 * zostają wpisane dane, zaznaczenia i otwarte panele, a efekty (odliczanie, skróty, zapytania) stoją do powrotu.
 * Każda strona widzi adres i sklep swojej karty, nie bieżącej.
 */
export function WindowPages({ controller, className }: { controller: AppWindowsController; className: string }) {
  const { windows, activeId, currentStoreId, setWindows } = controller
  const ids = windows.map((item) => item.id).join()
  // Stała kolejność w dokumencie: przestawienie kart nie może przenosić ich stron (gubiłyby przewinięcie w środku).
  const windowIds = useMemo(() => ids.split(',').sort(), [ids])
  useKeepWindowData(activeId, windowIds)

  return windowIds.map((id) => (
    <WindowPage
      key={id}
      active={id === activeId}
      storeId={windows.find((item) => item.id === id)?.storeId ?? currentStoreId}
      className={className}
      onMoveInBackground={(url) =>
        setWindows((current) => current.map((item) => (item.id === id ? { ...item, url } : item)))
      }
    />
  ))
}

function WindowPage({
  active,
  storeId,
  className,
  onMoveInBackground,
}: {
  active: boolean
  storeId: string | null
  className: string
  onMoveInBackground: (url: string) => void
}) {
  const location = useContext(LocationContext)
  const outlet = useOutlet()
  const [kept, setKept] = useState<Kept | null>(null)
  if (active && (kept?.location !== location || kept.outlet !== outlet || kept.storeId !== storeId)) {
    setKept({ location, outlet, storeId })
  }

  // Strona w tle (np. po skończonym zapisie) przechodzi dalej tylko w swojej karcie, a nie w tej, na którą ktoś patrzy.
  const dataRouter = useContext(DataRouterContext)
  const latest = useRef({ active, pathname: '/', onMoveInBackground })
  useEffect(() => {
    latest.current = { active, pathname: kept?.location.location.pathname ?? '/', onMoveInBackground }
  })
  const navigation = useContext(NavigationContext)
  // Oba konteksty: strony z własnymi podtrasami (`<Routes>`) przechodzą przez `navigator`, pozostałe przez router.
  const contexts = useMemo(() => {
    const stay = (to: Parameters<typeof resolvePath>[0] | number | null) => {
      const { active, pathname, onMoveInBackground } = latest.current
      if (active) return false
      // Cofanie (liczba) dotyczy wspólnej historii, więc w tle nic nie znaczy.
      if (to !== null && typeof to !== 'number') onMoveInBackground(createPath(resolvePath(to, pathname)))
      return true
    }
    const { navigator } = navigation
    const windowNavigation: typeof navigation = {
      ...navigation,
      navigator: {
        ...navigator,
        go: (delta) => void (stay(delta) || navigator.go(delta)),
        push: (to, state, options) => void (stay(to) || navigator.push(to, state, options)),
        replace: (to, state, options) => void (stay(to) || navigator.replace(to, state, options)),
      },
    }
    if (!dataRouter) return { navigation: windowNavigation, dataRouter }
    const { router } = dataRouter
    const navigate = async (to: string, options?: object) => {
      if (!stay(to)) await router.navigate(to, options)
    }
    const windowRouter = Object.create(router, { navigate: { value: navigate } }) as typeof router
    return { navigation: windowNavigation, dataRouter: { ...dataRouter, router: windowRouter } }
  }, [dataRouter, navigation])

  // Karta z poprzedniego otwarcia przeglądarki albo otwarta w tle: strona powstaje dopiero przy wejściu.
  if (!kept) return null
  return (
    <Activity mode={active ? 'visible' : 'hidden'}>
      <main className={className}>
        <DataRouterContext.Provider value={contexts.dataRouter}>
          <NavigationContext.Provider value={contexts.navigation}>
            <LocationContext.Provider value={kept.location}>
              <WindowStoreContext.Provider value={kept.storeId}>{kept.outlet}</WindowStoreContext.Provider>
            </LocationContext.Provider>
          </NavigationContext.Provider>
        </DataRouterContext.Provider>
      </main>
    </Activity>
  )
}
