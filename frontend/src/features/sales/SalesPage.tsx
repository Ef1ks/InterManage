import type { ReactNode } from 'react'
import { Navigate, Route, Routes, useLocation } from 'react-router'

import { FullPageMessage } from '@/components/FullPageMessage'
import { PageHeader } from '@/components/PageHeader'
import { arrangeGroups, useLayoutContent } from '@/components/layout/navigation'
import { useCurrentUser } from '@/features/auth/api'
import { EditLayoutButton } from '@/features/page-layout/EditLayoutButton'
import { ArticleListReport } from '@/features/sales/ArticleListReport'
import { ArticleMarginsReport, CurrentPromotionsReport } from '@/features/sales/ArticleMarginReports'
import { ShelfPriceReport } from '@/features/sales/ShelfPriceReport'
import { CounterReport } from '@/features/sales/CounterReport'
import { GratisReport } from '@/features/sales/GratisReport'
import { LowMarginReport } from '@/features/sales/LowMarginReport'
import { OverpaymentReport } from '@/features/sales/OverpaymentReport'
import { PeriodSummaryReport } from '@/features/sales/PeriodSummaryReport'
import { PriceCheckReport } from '@/features/sales/PriceCheckReport'
import { PurchasePriceReport } from '@/features/sales/PurchasePriceReport'
import { PromotionReport } from '@/features/sales/PromotionReport'
import { ProtocolReport } from '@/features/sales/ProtocolReport'
import { ReportsGrid } from '@/features/sales/ReportsGrid'
import { SalesComparisonReport } from '@/features/sales/SalesComparisonReport'
import { TopSalesReport } from '@/features/sales/TopSalesReport'
import { PeriodSalesReport } from '@/features/sales/PeriodSalesReport'
import { DailySalesReport } from '@/features/sales/DailySalesReport'
import { DepartmentGrowthReport } from '@/features/sales/DepartmentGrowthReport'
import { PriceOpportunityReport } from '@/features/sales/PriceOpportunityReport'
import { SlowMovingReport } from '@/features/sales/SlowMovingReport'
import { MissingAssortmentReport } from '@/features/sales/MissingAssortmentReport'
import { StockGapReport } from '@/features/sales/StockGapReport'
import { SupplierTurnoverReport } from '@/features/sales/SupplierTurnoverReport'
import { LoyaltyReport } from '@/features/sales/LoyaltyReport'
import { NegativeStockReport } from '@/features/sales/NegativeStockReport'
import { ZeroStockReport } from '@/features/sales/ZeroStockReport'
import { TodaySalesReport } from '@/features/sales/TodaySalesReport'
import { HourlySalesReport } from '@/features/sales/HourlySalesReport'
import { TillPriceChangesReport } from '@/features/sales/TillPriceChangesReport'
import { RequireAuth } from '@/features/auth/RequireAuth'
import { reportModule } from '@/features/sales/modules'
import { salesPaths } from '@/features/sales/paths'
import { storeLabel, useCurrentStore } from '@/features/stores/current-store'
import type { StoreSummary } from '@/lib/types'

/** Raporty: kafelek na każdy raport, żeby nie zaśmiecać ekranu; raport otwiera się na osobnej podstronie. */
export function SalesPage() {
  const store = useCurrentStore()
  if (!store) {
    return (
      <>
        <PageHeader title="Raporty" />
        <FullPageMessage title="Brak sklepu" description="Raporty liczą się ze sprzedaży konkretnego sklepu." inline />
      </>
    )
  }
  return <StoreReports key={store.id} store={store} />
}

/** Podstrona raportu: otwiera się tylko z uprawnieniem do tego raportu. */
function report(path: string, element: ReactNode) {
  const category = reportModule(`${salesPaths.overview}/${path}`)
  return (
    <Route path={path} element={category ? <RequireAuth permission={{ category }}>{element}</RequireAuth> : element} />
  )
}

function StoreReports({ store }: { store: StoreSummary }) {
  const me = useCurrentUser()
  const group = arrangeGroups(useLayoutContent(me)).find(({ key }) => key === 'sales')
  const overview = useLocation().pathname === salesPaths.overview
  return (
    <>
      <PageHeader
        fixedName
        title={group?.label ?? 'Raporty'}
        description={storeLabel(store)}
        actions={overview && <EditLayoutButton groupKey="sales" />}
      />
      <Routes>
        <Route index element={<ReportsGrid storeId={store.id} />} />
        {report('porownanie', <SalesComparisonReport storeId={store.id} />)}
        {report('podsumowanie', <PeriodSummaryReport storeId={store.id} />)}
        {report('topy', <TopSalesReport storeId={store.id} />)}
        {report('sprzedaz-okresu', <PeriodSalesReport storeId={store.id} />)}
        {report('sprzedaz-dzienna', <DailySalesReport storeId={store.id} />)}
        {report('sprzedaz-dzisiaj', <TodaySalesReport storeId={store.id} />)}
        {report('sprzedaz-godzinowa', <HourlySalesReport storeId={store.id} />)}
        {report('zmiany-cen-na-kasie', <TillPriceChangesReport storeId={store.id} />)}
        {report('raport-lady', <CounterReport storeId={store.id} />)}
        {report('koszty-garmazu', <SalesComparisonReport key="deli" storeId={store.id} kind="deli" />)}
        {report('zakup-bazowy-poza-baza', <PriceCheckReport storeId={store.id} />)}
        {report('przeplacone-artykuly', <OverpaymentReport storeId={store.id} />)}
        {report('ceny-zakupu-w-sklepach', <PurchasePriceReport storeId={store.id} />)}
        {report('za-niskie-marze', <LowMarginReport storeId={store.id} />)}
        {report('marze-artykulow', <ArticleMarginsReport storeId={store.id} />)}
        {report('aktualne-promocje', <CurrentPromotionsReport storeId={store.id} />)}
        {report('ceny-na-polce', <ShelfPriceReport storeId={store.id} />)}
        {report('gratisy', <GratisReport storeId={store.id} />)}
        {report('protokoly', <ProtocolReport storeId={store.id} />)}
        {report('obroty-dostawcow', <SupplierTurnoverReport storeId={store.id} />)}
        {report('wiernosc', <LoyaltyReport storeId={store.id} />)}
        {report('promocje', <PromotionReport storeId={store.id} />)}
        {report('zerowki', <ZeroStockReport storeId={store.id} />)}
        {report('niesprzedajace-sie', <SlowMovingReport storeId={store.id} />)}
        {report('braki', <StockGapReport storeId={store.id} />)}
        {report('brakujacy-asortyment', <MissingAssortmentReport storeId={store.id} />)}
        {report('lista-artykulow', <ArticleListReport storeId={store.id} />)}
        {report('ujemne-stany', <NegativeStockReport storeId={store.id} />)}
        {report('okazje-cenowe', <PriceOpportunityReport storeId={store.id} />)}
        {report('dzialy-na-tle-sklepu', <DepartmentGrowthReport storeId={store.id} />)}
        <Route path="*" element={<Navigate to={salesPaths.overview} replace />} />
      </Routes>
    </>
  )
}
