import { Navigate, Route, Routes } from 'react-router'

import { FullPageMessage } from '@/components/FullPageMessage'
import { PageHeader } from '@/components/PageHeader'
import { SubNavLink } from '@/components/SubNavLink'
import { butcherPaths } from '@/features/butcher/api'
import { ButcherCardEditor } from '@/features/butcher/ButcherCardEditor'
import { ButcherCardsList } from '@/features/butcher/ButcherCardsList'
import { RawBatches } from '@/features/butcher/RawBatches'
import { storeLabel, useCurrentStore } from '@/features/stores/current-store'
import type { StoreSummary } from '@/lib/types'

/**
 * Karty HACCP rzeźni: formularz z wyrobami do wydruku, karta z ilościami gotowego wyrobu po zeskanowaniu kodów,
 * rozchód mięsa i przypraw z receptury z numerami partii i bieżące partie surowca z przyjęć.
 */
export function ButcherPage() {
  const store = useCurrentStore()
  if (!store) {
    return (
      <>
        <PageHeader title="Karty HACCP" />
        <FullPageMessage title="Brak sklepu" description="Karty HACCP prowadzi się w konkretnym sklepie." inline />
      </>
    )
  }
  return <StoreButcher key={store.id} store={store} />
}

function StoreButcher({ store }: { store: StoreSummary }) {
  return (
    <Routes>
      <Route path="karta/nowa" element={<ButcherCardEditor store={store} />} />
      <Route path="karta/:cardId" element={<ButcherCardEditor store={store} />} />
      <Route index element={<Tabs store={store} tab="cards" />} />
      <Route path="partie" element={<Tabs store={store} tab="batches" />} />
      <Route path="*" element={<Navigate to={butcherPaths.cards} replace />} />
    </Routes>
  )
}

function Tabs({ store, tab }: { store: StoreSummary; tab: 'cards' | 'batches' }) {
  return (
    <>
      <PageHeader title="Karty HACCP" description={storeLabel(store)} />
      <nav aria-label="Karty HACCP" className="mb-6 flex gap-1 overflow-x-auto rounded-xl bg-muted p-1 sm:w-fit">
        <SubNavLink to={butcherPaths.cards} end>
          Karty
        </SubNavLink>
        <SubNavLink to={butcherPaths.batches}>Partie surowca</SubNavLink>
      </nav>
      {tab === 'cards' ? <ButcherCardsList store={store} /> : <RawBatches store={store} />}
    </>
  )
}
