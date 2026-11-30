import { Link, Navigate, Route, Routes } from 'react-router'
import { SettingsIcon } from 'lucide-react'

import { FullPageMessage } from '@/components/FullPageMessage'
import { PageHeader } from '@/components/PageHeader'
import { Button } from '@/components/ui/button'
import { useCan } from '@/features/auth/api'
import { storeSettingsPaths } from '@/features/store-settings/paths'
import { storeLabel, useCurrentStore } from '@/features/stores/current-store'

import { ExpiryPage } from './ExpiryPage'
import { MapPage } from './MapPage'
import { RoundsPage } from './RoundsPage'

/** Mapa sklepu, daty ważności i obchody (zakładki narzędzia są w nagłówku aplikacji). */
export function ShelfMapPage() {
  const store = useCurrentStore()
  const canEdit = useCan('SHELF_MAP', 'EDIT')
  if (!store) {
    return <FullPageMessage title="Brak sklepu" description="Mapa dotyczy konkretnego sklepu." inline />
  }
  const settings = canEdit && (
    <Button variant="outline" size="sm" nativeButton={false} render={<Link to={storeSettingsPaths.shelfMap} />}>
      <SettingsIcon data-icon="inline-start" />
      Dni alertu
    </Button>
  )
  return (
    <Routes>
      <Route
        index
        element={
          <div data-wide-page data-fit-page className="flex min-h-0 flex-1 flex-col">
            <PageHeader
              title="Mapa sklepu"
              description={`${storeLabel(store)}: alejki, regały i palety z produktami na półkach.`}
              actions={settings}
            />
            <MapPage key={store.id} storeId={store.id} />
          </div>
        }
      />
      <Route
        path="daty-waznosci"
        element={
          <div data-wide-page>
            <PageHeader
              title="Daty ważności"
              description="Partie w kolejności obchodu. Ocena ze sprzedaży od dnia partii: czy towar jeszcze leży."
              actions={settings}
            />
            <ExpiryPage key={store.id} storeId={store.id} />
          </div>
        }
      />
      <Route
        path="obchody"
        element={
          <div data-wide-page>
            <PageHeader title="Obchody" description="Alejki i odcinki wysyłane na kolektor do porannego obchodu." />
            <RoundsPage key={store.id} storeId={store.id} />
          </div>
        }
      />
      <Route path="*" element={<Navigate to="." replace />} />
    </Routes>
  )
}
