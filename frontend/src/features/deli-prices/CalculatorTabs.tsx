import { SubNavLink } from '@/components/SubNavLink'
import { usePartnerStores } from '@/features/deli-prices/api'
import { useCalculationScope } from '@/features/deli-prices/scope'

/**
 * Własne kalkulacje (w recepturach wędzarni też składniki) i kalkulacje każdego sklepu zaprzyjaźnionego; pasek bez
 * dodatkowych zakładek i bez znajomych się nie pokazuje.
 */
export function CalculatorTabs({ storeId }: { storeId: string }) {
  const { data: partners = [] } = usePartnerStores(storeId)
  const { list, partner, ownTab, extraTabs } = useCalculationScope()
  if (partners.length === 0 && extraTabs.length === 0) return null

  return (
    <nav aria-label="Receptury sklepów" className="mb-6 flex gap-1 overflow-x-auto rounded-xl bg-muted p-1 sm:w-fit">
      <SubNavLink to={list} end>
        {ownTab}
      </SubNavLink>
      {extraTabs.map((tab) => (
        <SubNavLink key={tab.to} to={tab.to}>
          {tab.label}
        </SubNavLink>
      ))}
      {partners.map((store) => (
        <SubNavLink key={store.id} to={partner(store.id)}>
          {store.name}
        </SubNavLink>
      ))}
    </nav>
  )
}
