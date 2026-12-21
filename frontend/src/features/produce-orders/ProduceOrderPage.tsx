import { Navigate, Route, Routes } from 'react-router'

import { FullPageMessage } from '@/components/FullPageMessage'
import { PageHeader } from '@/components/PageHeader'
import { SubNavLink } from '@/components/SubNavLink'
import { produceOrderPaths } from '@/features/produce-orders/api'
import { ProduceCalendarView } from '@/features/produce-orders/ProduceCalendarView'
import { ProduceLeaflets } from '@/features/produce-orders/ProduceLeaflets'
import { ProduceProposal } from '@/features/produce-orders/ProduceProposal'
import { ProduceRecount } from '@/features/produce-orders/ProduceRecount'
import { ReportHeader } from '@/features/sales/report-layout'
import { useCurrentStore } from '@/features/stores/current-store'

/** Zamówienie warzyw i owoców: propozycja ilości dla sklepu i wspólny kalendarz sezonowości. */
export function ProduceOrderPage() {
  const store = useCurrentStore()
  if (!store) {
    return (
      <>
        <PageHeader title="Zamówienie warzyw" />
        <FullPageMessage title="Brak sklepu" description="Propozycja jest osobna dla każdego sklepu." inline />
      </>
    )
  }
  return (
    <>
      <ReportHeader title="Zamówienie warzyw" back={{ to: '/zakupy', label: 'Zakupy' }}>
        Ile warzyw i owoców zamówić, żeby starczyło do następnej dostawy i jak najmniej trafiło do strat. To propozycja:
        zamówienie wpisujesz w SOWA.
      </ReportHeader>
      <nav aria-label="Zamówienie warzyw" className="mb-4 flex gap-1 overflow-x-auto rounded-xl bg-muted p-1 sm:w-fit">
        <SubNavLink to={produceOrderPaths.proposal} end>
          Propozycja
        </SubNavLink>
        <SubNavLink to={produceOrderPaths.leaflets}>Formularze SOWA</SubNavLink>
        <SubNavLink to={produceOrderPaths.recount}>Do przeliczenia</SubNavLink>
        <SubNavLink to={produceOrderPaths.calendar}>Kalendarz sezonowości</SubNavLink>
      </nav>
      <Routes key={store.id}>
        <Route index element={<ProduceProposal storeId={store.id} />} />
        <Route path="gazetki" element={<ProduceLeaflets storeId={store.id} />} />
        <Route path="przeliczenie" element={<ProduceRecount storeId={store.id} />} />
        <Route path="kalendarz" element={<ProduceCalendarView storeId={store.id} />} />
        <Route path="*" element={<Navigate to={produceOrderPaths.proposal} replace />} />
      </Routes>
    </>
  )
}
