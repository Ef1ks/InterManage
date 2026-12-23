import type { DeliveryCategory } from '@/lib/types'

/** Kategorie dostaw: `label` w menu „Przenieś” i na znaczniku karty, `moved` po przeniesieniu. */
export const CATEGORIES: Record<DeliveryCategory, { label: string; moved: string }> = {
  STANDARD: { label: 'Zwykła dostawa', moved: 'Przeniesiono do zwykłych dostaw' },
  COST: { label: 'Kosztowe', moved: 'Przeniesiono do kosztowych' },
  FREE: { label: 'Gratis', moved: 'Przeniesiono do gratisów' },
  BASE: { label: 'Baza', moved: 'Przeniesiono do dostaw z bazy' },
}

export const CATEGORY_LIST = Object.keys(CATEGORIES) as DeliveryCategory[]
