import { Navigate, Route, Routes } from 'react-router'

import { FullPageMessage } from '@/components/FullPageMessage'
import { PageHeader } from '@/components/PageHeader'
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

function StoreReports({ store }: { store: StoreSummary }) {
  return (
    <>
      <PageHeader title="Raporty" description={storeLabel(store)} />
      <Routes>
        <Route index element={<ReportsGrid storeId={store.id} />} />
        <Route path="porownanie" element={<SalesComparisonReport storeId={store.id} />} />
        <Route path="podsumowanie" element={<PeriodSummaryReport storeId={store.id} />} />
        <Route path="topy" element={<TopSalesReport storeId={store.id} />} />
        <Route path="sprzedaz-okresu" element={<PeriodSalesReport storeId={store.id} />} />
        <Route path="sprzedaz-dzienna" element={<DailySalesReport storeId={store.id} />} />
        <Route path="sprzedaz-dzisiaj" element={<TodaySalesReport storeId={store.id} />} />
        <Route path="sprzedaz-godzinowa" element={<HourlySalesReport storeId={store.id} />} />
        <Route path="zmiany-cen-na-kasie" element={<TillPriceChangesReport storeId={store.id} />} />
        <Route path="raport-lady" element={<CounterReport storeId={store.id} />} />
        <Route path="koszty-garmazu" element={<SalesComparisonReport key="deli" storeId={store.id} kind="deli" />} />
        <Route path="zakup-bazowy-poza-baza" element={<PriceCheckReport storeId={store.id} />} />
        <Route path="przeplacone-artykuly" element={<OverpaymentReport storeId={store.id} />} />
        <Route path="ceny-zakupu-w-sklepach" element={<PurchasePriceReport storeId={store.id} />} />
        <Route path="za-niskie-marze" element={<LowMarginReport storeId={store.id} />} />
        <Route path="marze-artykulow" element={<ArticleMarginsReport storeId={store.id} />} />
        <Route path="aktualne-promocje" element={<CurrentPromotionsReport storeId={store.id} />} />
        <Route path="ceny-na-polce" element={<ShelfPriceReport storeId={store.id} />} />
        <Route path="gratisy" element={<GratisReport storeId={store.id} />} />
        <Route path="protokoly" element={<ProtocolReport storeId={store.id} />} />
        <Route path="obroty-dostawcow" element={<SupplierTurnoverReport storeId={store.id} />} />
        <Route path="wiernosc" element={<LoyaltyReport storeId={store.id} />} />
        <Route path="promocje" element={<PromotionReport storeId={store.id} />} />
        <Route path="zerowki" element={<ZeroStockReport storeId={store.id} />} />
        <Route path="niesprzedajace-sie" element={<SlowMovingReport storeId={store.id} />} />
        <Route path="braki" element={<StockGapReport storeId={store.id} />} />
        <Route path="brakujacy-asortyment" element={<MissingAssortmentReport storeId={store.id} />} />
        <Route path="lista-artykulow" element={<ArticleListReport storeId={store.id} />} />
        <Route path="ujemne-stany" element={<NegativeStockReport storeId={store.id} />} />
        <Route path="okazje-cenowe" element={<PriceOpportunityReport storeId={store.id} />} />
        <Route path="dzialy-na-tle-sklepu" element={<DepartmentGrowthReport storeId={store.id} />} />
        <Route path="*" element={<Navigate to={salesPaths.overview} replace />} />
      </Routes>
    </>
  )
}
