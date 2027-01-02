import type { ExclusionReport } from '@/features/sales/api'
import { salesPaths } from '@/features/sales/paths'
import type { ArticleExclusionReport, PermissionModule } from '@/lib/types'

/** Każdy raport jest osobnym modułem uprawnień. */
export const REPORT_MODULES: Record<Exclude<keyof typeof salesPaths, 'overview'>, PermissionModule> = {
  comparison: 'REPORT_COMPARISON',
  deliCosts: 'REPORT_DELI_COSTS',
  counter: 'REPORT_COUNTER',
  periodSummary: 'REPORT_PERIOD_SUMMARY',
  periodSales: 'REPORT_PERIOD_SALES',
  dailySales: 'REPORT_DAILY_SALES',
  hourlySales: 'REPORT_HOURLY_SALES',
  todaySales: 'REPORT_TODAY_SALES',
  tillPriceChanges: 'REPORT_TILL_PRICES',
  priceCheck: 'REPORT_BASE_PURCHASES',
  overpayments: 'REPORT_OVERPAYMENTS',
  purchasePrices: 'REPORT_STORE_ARTICLES',
  lowMargins: 'REPORT_RECEIPTS',
  articleMargins: 'REPORT_LOW_MARGINS',
  currentPromotions: 'REPORT_CURRENT_PROMOTIONS',
  shelfPrices: 'REPORT_SHELF_PRICES',
  topSales: 'REPORT_TOP_SALES',
  gratis: 'REPORT_GRATIS',
  protocols: 'REPORT_PROTOCOLS',
  supplierTurnover: 'REPORT_SUPPLIER_TURNOVER',
  loyalty: 'REPORT_LOYALTY',
  promotions: 'REPORT_PROMOTIONS',
  zeroStock: 'REPORT_ZERO_STOCK',
  slowMoving: 'REPORT_SLOW_MOVING',
  stockGaps: 'REPORT_STOCK_GAPS',
  negativeStock: 'REPORT_NEGATIVE_STOCK',
  missingAssortment: 'REPORT_MISSING_ASSORTMENT',
  articleList: 'REPORT_ARTICLE_LIST',
  priceOpportunities: 'REPORT_PRICE_OPPORTUNITIES',
  departmentGrowth: 'REPORT_DEPARTMENT_GROWTH',
}

const BY_PATH = new Map(
  (Object.keys(REPORT_MODULES) as (keyof typeof REPORT_MODULES)[]).map((key) => [salesPaths[key], REPORT_MODULES[key]]),
)

/** Moduł raportu pod tym adresem; brak = to nie jest raport. */
export const reportModule = (path: string) => BY_PATH.get(path)

/** Wyjaśnianie i pomijani dostawcy należą do Zarządzania raportem, na którym są. */
export const REVIEW_MODULES: Record<ExclusionReport, PermissionModule> = {
  BASE_PURCHASE: 'REPORT_BASE_PURCHASES',
  OVERPAYMENT: 'REPORT_OVERPAYMENTS',
  LOW_MARGIN: 'REPORT_RECEIPTS',
  ARTICLE_MARGIN: 'REPORT_LOW_MARGINS',
  SHELF_PRICE: 'REPORT_SHELF_PRICES',
}

export const EXCLUSION_MODULES: Record<ArticleExclusionReport, PermissionModule> = {
  NEGATIVE_STOCK: 'REPORT_NEGATIVE_STOCK',
  ZERO_STOCK: 'REPORT_ZERO_STOCK',
  SHELF_PRICE: 'REPORT_SHELF_PRICES',
}

/** Łączenie tego samego artykułu między sklepami jest wspólne: wystarczy Zarządzanie jednym z tych modułów. */
export const LINKING_MODULES: PermissionModule[] = [
  'REPORT_PERIOD_SALES',
  'REPORT_COMPARISON',
  'REPORT_DEPARTMENT_GROWTH',
  'REPORT_TOP_SALES',
  'REPORT_PRICE_OPPORTUNITIES',
  'REPORT_STORE_ARTICLES',
  'REPORT_COUNTER',
  'REPORT_DELI_COSTS',
  'MEAT_PURCHASES',
  'PRODUCE_PRICES',
]
