import { keepPreviousData, useQuery } from '@tanstack/react-query'

import { reportsKey } from '@/features/sales/api'
import type { DateRange } from '@/features/sales/periods'
import { api } from '@/lib/api'

/** Marża sprzedaży (netto − FIFO) albo po likwidacjach. */
export type MarginGapBasis = 'SALES' | 'AFTER_LOSSES'

/** Powód gorszej marży artykułu. */
export type MarginGapReason = 'PRICE' | 'COST' | 'PROMOTION' | 'LOSSES' | 'OTHER'

export type MarginGapSide = {
  quantity: number
  costValue: number
  saleValueGross: number
  saleValueNet: number
  lossValue: number
  marginValue: number
  marginPercent: number | null
}

/** Rozbicie różnicy marży % grupy w p.p. (sumuje się do całej różnicy). */
export type MarginGapDecomposition = {
  samePoints: number
  mixPoints: number
  oursOnlyPoints: number
  theirsOnlyPoints: number
}

export type MarginGapWorse = {
  articles: number
  lostMargin: number
  ourSaleValueGross: number
  ourMarginPercent: number | null
  theirMarginPercent: number | null
  gapPoints: number | null
  price: number
  cost: number
  promotion: number
  losses: number
  other: number
}

export type MarginGapGroup = {
  code: string
  name: string | null
  ours: MarginGapSide
  theirs: MarginGapSide
  gapPoints: number | null
  decomposition: MarginGapDecomposition | null
  pairedArticles: number
  /** Artykuły z kosztem FIFO do sprawdzenia: poza sumami i różnicą. */
  suspectArticles: number
  /** Artykuły, którym odjęto dni gazetki (sklepu albo MEA). */
  leafletArticles: number
  worse: MarginGapWorse
}

/** Cena na półce dziś i marża % z niej i ostatniego zakupu. */
export type MarginGapShelf = {
  salePrice: number | null
  promoPrice: number | null
  promoTo: string | null
  marginPercent: number | null
}

/** Ostatnie przyjęcie PZ: cena zakupu netto za sztukę. */
export type MarginGapPurchase = {
  price: number | null
  date: string | null
  supplierCode: string | null
  supplierName: string | null
}

export type MarginGapArticle = {
  key: string
  itm8: string | null
  theirItm8: string | null
  name: string | null
  ean: string | null
  brand: string | null
  linkId: string | null
  ours: MarginGapSide
  theirs: MarginGapSide
  paired: boolean
  gapPoints: number | null
  worse: boolean
  /** Marża % niższa, ale marża w zł wobec sprzedaży całego sklepu nie niższa: taniej, ale zarabiamy więcej. */
  earnsMore: boolean
  /** Marża artykułu w zł jako % sprzedaży brutto całego sklepu. */
  ourMarginShare: number | null
  theirMarginShare: number | null
  lostMargin: number | null
  priceEffect: number | null
  costEffect: number | null
  lossEffect: number | null
  ourPrice: number | null
  theirPrice: number | null
  priceDiffPercent: number | null
  ourCost: number | null
  theirCost: number | null
  costDiffPercent: number | null
  ourPromoShare: number | null
  theirPromoShare: number | null
  ourLossPercent: number | null
  theirLossPercent: number | null
  ourPurchase: MarginGapPurchase | null
  theirPurchase: MarginGapPurchase | null
  purchaseDiffPercent: number | null
  /** Koszt FIFO za sztukę różny od ostatniego zakupu o ponad połowę (zwykle zły stan): artykułu nie porównujemy. */
  ourFifoSuspect: boolean
  theirFifoSuspect: boolean
  /** Sztuki z dni gazetki odjęte od sprzedaży (gazetka sklepu albo MEA). */
  ourLeafletQuantity: number
  theirLeafletQuantity: number
  reasons: MarginGapReason[]
  now: { ours: MarginGapShelf | null; theirs: MarginGapShelf | null } | null
}

export type MarginGapReport = {
  from: string
  to: string
  other: { id: string; number: string; name: string }
  basis: MarginGapBasis
  thresholds: { minGapPoints: number; minQuantity: number; minSaleValue: number }
  parent: string | null
  articleLevel: boolean
  total: MarginGapGroup
  groups: MarginGapGroup[]
  articles: MarginGapArticle[]
  ourLastSaleDate: string | null
  theirLastSaleDate: string | null
}

/** Ustawienia widoku: wspólne dla wszystkich poziomów drzewa. */
export type MarginGapQuery = {
  period: DateRange
  compareStore: string
  basis: MarginGapBasis
  worseOnly: boolean
  minGap: number
  minQuantity: number
  minSale: number
  reason: MarginGapReason | null
  nomenclatures: string[]
}

/** Jeden poziom drzewa: pusty {@code parent} = rejony, kod podrodziny albo {@code unassigned} = artykuły. */
export function useMarginGap(storeId: string, query: MarginGapQuery, parent: string, unassigned = false) {
  return useQuery({
    queryKey: [...reportsKey(storeId), 'margin-gap', query, parent, unassigned] as const,
    // Serwer trzyma dane obu sklepów kilka minut, więc rozwinięcia i zmiany progów liczą się od razu.
    staleTime: 5 * 60_000,
    queryFn: () => {
      const params = new URLSearchParams({
        from: query.period.from,
        to: query.period.to,
        compareStore: query.compareStore,
        parent,
        basis: query.basis,
        minGap: String(query.minGap),
        minQuantity: String(query.minQuantity),
        minSale: String(query.minSale),
      })
      if (unassigned) params.set('unassigned', 'true')
      if (query.worseOnly) params.set('worseOnly', 'true')
      if (query.reason) params.set('reason', query.reason)
      query.nomenclatures.forEach((code) => params.append('nomenclatures', code))
      return api<MarginGapReport>(`/stores/${storeId}/reports/margin-gap?${params}`)
    },
    placeholderData: keepPreviousData,
  })
}
