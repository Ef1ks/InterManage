import { TOOL_ROUTES } from '@/features/tools/categories'

const base = TOOL_ROUTES.SALES.path

export const salesPaths = {
  overview: base,
  comparison: `${base}/porownanie`,
  deliCosts: `${base}/koszty-garmazu`,
  counter: `${base}/raport-lady`,
  periodSummary: `${base}/podsumowanie`,
  periodSales: `${base}/sprzedaz-okresu`,
  dailySales: `${base}/sprzedaz-dzienna`,
  priceCheck: `${base}/zakup-bazowy-poza-baza`,
  overpayments: `${base}/przeplacone-artykuly`,
  purchasePrices: `${base}/ceny-zakupu-w-sklepach`,
  lowMargins: `${base}/za-niskie-marze`,
  articleMargins: `${base}/marze-artykulow`,
  currentPromotions: `${base}/aktualne-promocje`,
  shelfPrices: `${base}/ceny-na-polce`,
  topSales: `${base}/topy`,
  gratis: `${base}/gratisy`,
  protocols: `${base}/protokoly`,
  supplierTurnover: `${base}/obroty-dostawcow`,
  loyalty: `${base}/wiernosc`,
  promotions: `${base}/promocje`,
  zeroStock: `${base}/zerowki`,
  slowMoving: `${base}/niesprzedajace-sie`,
  stockGaps: `${base}/braki`,
  negativeStock: `${base}/ujemne-stany`,
  missingAssortment: `${base}/brakujacy-asortyment`,
  articleList: `${base}/lista-artykulow`,
  priceOpportunities: `${base}/okazje-cenowe`,
  departmentGrowth: `${base}/dzialy-na-tle-sklepu`,
}
