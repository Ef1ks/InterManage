import { createContext, useContext } from 'react'

import type { ArticleLinkSource } from '@/lib/types'

type ReportLinks = { canEdit: boolean; open: (source: ArticleLinkSource, name: string | null) => void }

/** Okno łączenia raportu kilku sklepów (`ReportArticleLinks`); `null` = raport jednego sklepu. */
export const ReportLinksContext = createContext<ReportLinks | null>(null)

export const useReportLinks = () => useContext(ReportLinksContext)
