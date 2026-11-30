import { useMemo } from 'react'
import { DownloadIcon } from 'lucide-react'
import { Navigate, Route, Routes } from 'react-router'
import { toast } from 'sonner'

import { FullPageMessage } from '@/components/FullPageMessage'
import { PageHeader } from '@/components/PageHeader'
import { Button } from '@/components/ui/button'
import { useCan } from '@/features/auth/api'
import { useCalculations, useExportCalculations } from '@/features/deli-prices/api'
import { CalculatorTabs } from '@/features/deli-prices/CalculatorTabs'
import { InsertPricesIntoTable } from '@/features/deli-prices/InsertPricesIntoTable'
import { PartnerCalculations } from '@/features/deli-prices/PartnerCalculations'
import { PurchaseFileButton } from '@/features/deli-prices/PurchaseFileButton'
import { RefreshPricesButton } from '@/features/deli-prices/RefreshPricesButton'
import { CalculationScopeContext, SMOKEHOUSE_SCOPE } from '@/features/deli-prices/scope'
import { recipePaths } from '@/features/deli-recipes/api'
import { IngredientsList } from '@/features/deli-recipes/IngredientsList'
import { RecipeEditor } from '@/features/deli-recipes/RecipeEditor'
import { RecipesList } from '@/features/deli-recipes/RecipesList'
import { storeLabel, useCurrentStore } from '@/features/stores/current-store'
import { ApiError } from '@/lib/api'
import type { StoreSummary } from '@/lib/types'

/**
 * Receptury wędzarni: gotowe wyroby ze składem (na start z pliku E-haccp), przypinanie nazw do artykułów kartoteki
 * i cena każdego wyrobu jak w recepturach kuchni, z tymi samymi opcjami (odświeżenie cen, Excel, ceny do tabeli
 * wprowadzania danych, plik cen zakupu) i podglądem receptur sklepów zaprzyjaźnionych.
 */
export function DeliRecipesPage() {
  const store = useCurrentStore()
  if (!store) {
    return (
      <>
        <PageHeader title={SMOKEHOUSE_SCOPE.title} />
        <FullPageMessage title="Brak sklepu" description="Receptury prowadzi się w konkretnym sklepie." inline />
      </>
    )
  }
  return (
    <CalculationScopeContext.Provider value={SMOKEHOUSE_SCOPE}>
      <StoreRecipes key={store.id} store={store} />
    </CalculationScopeContext.Provider>
  )
}

function StoreRecipes({ store }: { store: StoreSummary }) {
  return (
    <Routes>
      <Route index element={<Tabs store={store} tab="recipes" />} />
      <Route path="skladniki" element={<Tabs store={store} tab="ingredients" />} />
      <Route path="sklep/:partnerStoreId" element={<PartnerCalculations store={store} />} />
      <Route path="nowy" element={<RecipeEditor store={store} />} />
      <Route path=":recipeId" element={<RecipeEditor store={store} />} />
      <Route path="*" element={<Navigate to={recipePaths.list} replace />} />
    </Routes>
  )
}

function Tabs({ store, tab }: { store: StoreSummary; tab: 'recipes' | 'ingredients' }) {
  return (
    <>
      <PageHeader
        title={SMOKEHOUSE_SCOPE.title}
        description={`Wyroby sklepu ${storeLabel(store)} ze składem i ceną: koszt składników z ostatnich dostaw, praca, marża docelowa albo standardowa 60% i VAT.`}
        actions={<PriceActions storeId={store.id} />}
      />
      <CalculatorTabs storeId={store.id} />
      {tab === 'recipes' ? <RecipesList store={store} /> : <IngredientsList store={store} />}
    </>
  )
}

/** Te same opcje co w recepturach kuchni, na kalkulacjach receptur wędzarni. */
function PriceActions({ storeId }: { storeId: string }) {
  const canEdit = useCan('BUTCHER_PRODUCTION', 'EDIT')
  const { data: calculations = [] } = useCalculations(storeId)
  const exportFile = useExportCalculations(storeId)
  const changed = useMemo(
    () =>
      calculations.flatMap((calculation) =>
        calculation.product && calculation.salePrice != null && calculation.salePrice !== calculation.product.salePrice
          ? [{ ean: calculation.product.ean, salePrice: calculation.salePrice }]
          : [],
      ),
    [calculations],
  )
  if (calculations.length === 0) return null
  return (
    <>
      {canEdit && <RefreshPricesButton storeId={storeId} />}
      <InsertPricesIntoTable storeId={storeId} lines={changed} />
      <PurchaseFileButton storeId={storeId} />
      <Button
        variant="outline"
        loading={exportFile.isPending}
        onClick={() =>
          exportFile.mutate(undefined, {
            onError: (error) => toast.error(error instanceof ApiError ? error.message : 'Nie udało się pobrać pliku'),
          })
        }
      >
        <DownloadIcon />
        Eksport do Excela
      </Button>
    </>
  )
}
