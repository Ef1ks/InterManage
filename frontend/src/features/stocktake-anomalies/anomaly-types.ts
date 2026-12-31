import type { AnomalyType } from '@/lib/types'

const DOCUMENT = 'bg-amber-200 text-amber-950 dark:bg-amber-900/70 dark:text-amber-100'
const CODE = 'bg-violet-300 text-violet-950 dark:bg-violet-800/70 dark:text-violet-50'
const COUNTING = 'bg-sky-200 text-sky-950 dark:bg-sky-900/70 dark:text-sky-100'

/** Nazwy jak na wydruku; kolor mówi, gdzie szukać: w dokumentach, przy kodach, na półce. */
export const ANOMALY_TYPES: Record<AnomalyType, { label: string; tone: string }> = {
  SENT_WITHOUT_RECEIPT: { label: 'Wydane do sklepów bez przyjęcia', tone: DOCUMENT },
  SET_SOLD_AS_PIECES: { label: 'Zestaw sprzedawany na sztuki', tone: CODE },
  CODE_SWAP: { label: 'Ten sam towar, dwa kody', tone: CODE },
  DELIVERY_TWICE: { label: 'Dostawa wpisana dwa razy', tone: DOCUMENT },
  DELIVERY_MISSING: { label: 'Dostawa niepoliczona lub niedowieziona', tone: DOCUMENT },
  NOT_COUNTED: { label: 'Pominięte przy liczeniu', tone: COUNTING },
  WRONG_CODE_IN_PROTOCOL: { label: 'Zły kod w protokole przeniesienia', tone: DOCUMENT },
  GRATIS_WITHOUT_GOODS: { label: 'Gratisy dopisane, towaru nie policzono', tone: DOCUMENT },
  NO_RECEIPT: { label: 'Towar bez przyjęcia', tone: DOCUMENT },
  LOSS: { label: 'Ubytek do obserwacji', tone: 'bg-red-200 text-red-950 dark:bg-red-900/70 dark:text-red-100' },
  UNEXPLAINED: { label: 'Bez wyjaśnienia', tone: 'bg-muted text-foreground' },
}
