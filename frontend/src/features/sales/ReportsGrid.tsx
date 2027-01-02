import { useNavGroups } from '@/components/layout/navigation'
import { useCurrentUser } from '@/features/auth/api'
import { formatDocumentDate } from '@/features/documents/format'
import { useSalesReportsOverview } from '@/features/sales/api'
import { salesPaths } from '@/features/sales/paths'
import { ToolSections } from '@/features/tools/ToolSections'

/** Strona Raporty: kafelki w układzie sklepu, pod raportem z czego i za jaki okres się liczy. */
export function ReportsGrid({ storeId }: { storeId: string }) {
  const me = useCurrentUser()
  const { data } = useSalesReportsOverview(storeId)
  const group = useNavGroups(me, { withHidden: true }).find(({ key }) => key === 'sales')
  const visible = useNavGroups(me).find(({ key }) => key === 'sales')
  const coverage = !data
    ? ' '
    : data.lastSaleDate
      ? `Sprzedaż od ${formatDocumentDate(data.firstSaleDate!)} do ${formatDocumentDate(data.lastSaleDate)}`
      : 'Brak sprzedaży · wgraj raport w Imporcie danych'

  return (
    <ToolSections
      // Ukryta kategoria otwarta z linku dalej pokazuje swoje raporty.
      items={(visible ?? group)?.items ?? []}
      compact
      footer={(item) => item.source ?? (item.path.startsWith(`${salesPaths.overview}/`) ? coverage : undefined)}
    />
  )
}
