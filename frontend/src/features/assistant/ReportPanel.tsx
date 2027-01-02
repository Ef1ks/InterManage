import { type ComponentType, type ContextType, type CSSProperties, useContext, useMemo } from 'react'
import { Maximize2Icon, XIcon } from 'lucide-react'
import {
  createPath,
  Link,
  NavigationType,
  resolvePath,
  type To,
  UNSAFE_DataRouterContext as DataRouterContext,
  UNSAFE_LocationContext as LocationContext,
  UNSAFE_NavigationContext as NavigationContext,
} from 'react-router'

import { Button } from '@/components/ui/button'
import { EmbeddedReportContext } from '@/features/sales/embedded-report'
import { ArticleMarginsReport, CurrentPromotionsReport } from '@/features/sales/ArticleMarginReports'
import { ArticleListReport } from '@/features/sales/ArticleListReport'
import { CounterReport } from '@/features/sales/CounterReport'
import { DailySalesReport } from '@/features/sales/DailySalesReport'
import { DepartmentGrowthReport } from '@/features/sales/DepartmentGrowthReport'
import { GratisReport } from '@/features/sales/GratisReport'
import { LowMarginReport } from '@/features/sales/LowMarginReport'
import { LoyaltyReport } from '@/features/sales/LoyaltyReport'
import { MissingAssortmentReport } from '@/features/sales/MissingAssortmentReport'
import { NegativeStockReport } from '@/features/sales/NegativeStockReport'
import { OverpaymentReport } from '@/features/sales/OverpaymentReport'
import { PeriodSalesReport } from '@/features/sales/PeriodSalesReport'
import { PeriodSummaryReport } from '@/features/sales/PeriodSummaryReport'
import { PriceCheckReport } from '@/features/sales/PriceCheckReport'
import { PriceOpportunityReport } from '@/features/sales/PriceOpportunityReport'
import { PromotionReport } from '@/features/sales/PromotionReport'
import { ProtocolReport } from '@/features/sales/ProtocolReport'
import { PurchasePriceReport } from '@/features/sales/PurchasePriceReport'
import { ShelfPriceReport } from '@/features/sales/ShelfPriceReport'
import { SlowMovingReport } from '@/features/sales/SlowMovingReport'
import { StockGapReport } from '@/features/sales/StockGapReport'
import { SupplierTurnoverReport } from '@/features/sales/SupplierTurnoverReport'
import { TopSalesReport } from '@/features/sales/TopSalesReport'
import { ZeroStockReport } from '@/features/sales/ZeroStockReport'
import { SalesComparisonReport } from '@/features/sales/SalesComparisonReport'
import { hasPermission, useCurrentUser } from '@/features/auth/api'
import { reportModule } from '@/features/sales/modules'
import { salesPaths } from '@/features/sales/paths'

function DeliCostReport({ storeId }: { storeId: string }) {
  return <SalesComparisonReport storeId={storeId} kind="deli" />
}

/** Raporty, które otwiera asystent (`AssistantReports` na serwerze); innego adresu panel nie pokaże. */
const REPORTS: Record<string, ComponentType<{ storeId: string }>> = {
  [salesPaths.topSales]: TopSalesReport,
  [salesPaths.periodSales]: PeriodSalesReport,
  [salesPaths.zeroStock]: ZeroStockReport,
  [salesPaths.negativeStock]: NegativeStockReport,
  [salesPaths.slowMoving]: SlowMovingReport,
  [salesPaths.lowMargins]: LowMarginReport,
  [salesPaths.protocols]: ProtocolReport,
  [salesPaths.supplierTurnover]: SupplierTurnoverReport,
  [salesPaths.priceOpportunities]: PriceOpportunityReport,
  [salesPaths.departmentGrowth]: DepartmentGrowthReport,
  [salesPaths.articleList]: ArticleListReport,
  [salesPaths.counter]: CounterReport,
  [salesPaths.dailySales]: DailySalesReport,
  [salesPaths.gratis]: GratisReport,
  [salesPaths.loyalty]: LoyaltyReport,
  [salesPaths.missingAssortment]: MissingAssortmentReport,
  [salesPaths.overpayments]: OverpaymentReport,
  [salesPaths.periodSummary]: PeriodSummaryReport,
  [salesPaths.priceCheck]: PriceCheckReport,
  [salesPaths.promotions]: PromotionReport,
  [salesPaths.purchasePrices]: PurchasePriceReport,
  [salesPaths.shelfPrices]: ShelfPriceReport,
  [salesPaths.stockGaps]: StockGapReport,
  [salesPaths.comparison]: SalesComparisonReport,
  [salesPaths.deliCosts]: DeliCostReport,
  [salesPaths.articleMargins]: ArticleMarginsReport,
  [salesPaths.currentPromotions]: CurrentPromotionsReport,
}

/** Panel przewija się sam, więc nagłówki tabel kleją się do jego góry, a nie pod nagłówkiem aplikacji. */
const PANEL_STYLE = { '--chrome-top': '0px' } as CSSProperties

/**
 * Prawdziwy raport aplikacji obok rozmowy. Raport trzyma filtry w adresie strony, więc dostaje tu własny adres
 * (`url`): zmiana filtrów zostaje w panelu (`onChange`), a link do innej strony działa normalnie.
 */
export function ReportPanel({
  storeId,
  url,
  onChange,
  onClose,
}: {
  storeId: string
  url: string
  onChange: (url: string) => void
  onClose: () => void
}) {
  const { pathname, search } = useMemo(() => resolvePath(url), [url])
  const location = useMemo<ContextType<typeof LocationContext>>(
    () => ({
      location: { pathname, search, hash: '', state: null, key: 'raport' },
      navigationType: NavigationType.Replace,
    }),
    [pathname, search],
  )

  const navigation = useContext(NavigationContext)
  const dataRouter = useContext(DataRouterContext)
  /** Adres tego samego raportu (nowe filtry) zostaje w panelu; `false` = przejście na inną stronę. */
  const stay = (to: To | number | null) => {
    if (to === null || typeof to === 'number') return false
    const target = resolvePath(to, pathname)
    if (target.pathname !== pathname) return false
    onChange(createPath({ pathname, search: target.search }))
    return true
  }
  const { navigator } = navigation
  const panelNavigation: typeof navigation = {
    ...navigation,
    navigator: {
      ...navigator,
      push: (to, state, options) => void (stay(to) || navigator.push(to, state, options)),
      replace: (to, state, options) => void (stay(to) || navigator.replace(to, state, options)),
    },
  }
  const panelRouter = dataRouter && {
    ...dataRouter,
    router: Object.create(dataRouter.router, {
      navigate: {
        value: async (to: To | number, options?: object) => {
          if (stay(to)) return
          const navigate = dataRouter.router.navigate as (to: To | number, options?: object) => Promise<void>
          await navigate(to, options)
        },
      },
    }) as typeof dataRouter.router,
  }

  const me = useCurrentUser()
  const Report = REPORTS[pathname]
  const category = reportModule(pathname)
  if (!Report || !category || !hasPermission(me, category)) return null
  return (
    <aside
      aria-label="Raport"
      className="fixed inset-0 z-40 flex flex-col overflow-hidden bg-background lg:static lg:z-auto lg:w-3/5 lg:shrink-0 lg:rounded-xl lg:border"
    >
      <div className="flex items-center justify-between gap-2 border-b bg-card px-4 py-2.5">
        <p className="text-sm font-medium">Raport</p>
        <div className="flex items-center gap-1">
          <Button variant="ghost" size="sm" nativeButton={false} render={<Link to={url} />}>
            <Maximize2Icon data-icon="inline-start" />
            Pełny widok
          </Button>
          <Button variant="ghost" size="icon-sm" aria-label="Zamknij raport" title="Zamknij" onClick={onClose}>
            <XIcon />
          </Button>
        </div>
      </div>
      <div style={PANEL_STYLE} className="min-h-0 flex-1 overflow-y-auto px-4 py-4 sm:px-5">
        <DataRouterContext.Provider value={panelRouter}>
          <NavigationContext.Provider value={panelNavigation}>
            <LocationContext.Provider value={location}>
              <EmbeddedReportContext.Provider value={true}>
                <Report key={pathname} storeId={storeId} />
              </EmbeddedReportContext.Provider>
            </LocationContext.Provider>
          </NavigationContext.Provider>
        </DataRouterContext.Provider>
      </div>
    </aside>
  )
}
