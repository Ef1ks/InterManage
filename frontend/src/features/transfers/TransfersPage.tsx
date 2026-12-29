import { Navigate, Route, Routes } from 'react-router'

import { FullPageMessage } from '@/components/FullPageMessage'
import { PageHeader } from '@/components/PageHeader'
import { storeLabel, useCurrentStore } from '@/features/stores/current-store'

import { transferPaths } from './paths'
import { TransferDetail } from './TransferDetail'
import { TransferPanel } from './TransferPanel'
import { TransferReportPage } from './TransferReportPage'

/** MM między sklepami: wydanie, liczenie, przyjęcie na komputerze i różnice w jednym miejscu. */
export function TransfersPage() {
  const store = useCurrentStore()
  return (
    <>
      <PageHeader title="MM między sklepami" description={store ? storeLabel(store) : undefined} />
      {store ? (
        <Routes key={store.id}>
          <Route index element={<TransferPanel storeId={store.id} />} />
          <Route path="raport" element={<TransferReportPage storeId={store.id} />} />
          <Route path="mm/:id" element={<TransferDetail storeId={store.id} kind="noteId" />} />
          <Route path="dokument/:id" element={<TransferDetail storeId={store.id} kind="documentId" />} />
          <Route path="przyjecie/:id" element={<TransferDetail storeId={store.id} kind="receiptId" />} />
          <Route path="*" element={<Navigate to={transferPaths.panel} replace />} />
        </Routes>
      ) : (
        <FullPageMessage title="Brak sklepu" description="MM należą do konkretnego sklepu." inline />
      )}
    </>
  )
}
