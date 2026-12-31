import { router, type Href } from 'expo-router'

import type { StoreSummary } from './types'

/** Ekrany, na których załatwia się sprawy z rozmowy „Intermanage”; każdy pokazuje wybrany sklep. */
const MATTER_SCREENS = ['/delivery-intake', '/transfers', '/transfer-count'] as const
/** MM na stronie (`page` sprawy): `mm` = zrobiona w aplikacji, `dokument` = z Mercalys. */
const TRANSFER_PAGE = /^\/zakupy\/mm\/(mm|dokument)\/([0-9a-f-]{36})$/

export const isMatterScreen = (url: unknown): url is (typeof MATTER_SCREENS)[number] =>
  MATTER_SCREENS.some((known) => known === url)

/** Otwiera sprawę w jej sklepie; MM do przeliczenia od razu na liście towarów. `false` = nie ma takiego ekranu. */
export function openMatter(
  matter: { screen: unknown; page: unknown; storeId: unknown },
  stores: StoreSummary[],
  selectStore: (id: string) => void,
): boolean {
  const { screen, page, storeId } = matter
  if (!isMatterScreen(screen)) return false
  const store = stores.find(({ id }) => id === storeId)
  if (store) selectStore(store.id)
  const transfer = screen === '/transfer-count' && typeof page === 'string' ? TRANSFER_PAGE.exec(page) : null
  const href: Href = transfer
    ? { pathname: '/transfer-count/sheet', params: { [transfer[1] === 'mm' ? 'noteId' : 'documentId']: transfer[2] } }
    : screen
  router.push(href)
  return true
}
