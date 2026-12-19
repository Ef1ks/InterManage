import { useState } from 'react'
import { Navigate, Route, Routes, useNavigate, useParams } from 'react-router'

import { FullPageMessage } from '@/components/FullPageMessage'
import { PageHeader } from '@/components/PageHeader'
import { NewArticleDialog } from '@/features/assistant/NewArticleDialog'
import { draftInput, useNewArticleDraft, type NewArticleSource } from '@/features/assistant/new-articles-api'
import { useCalculation } from '@/features/deli-prices/api'
import { CalculationEditor } from '@/features/deli-prices/CalculationEditor'
import { CalculationsList } from '@/features/deli-prices/CalculationsList'
import { PartnerCalculations } from '@/features/deli-prices/PartnerCalculations'
import { pricePaths } from '@/features/deli-prices/format'
import { useCurrentStore } from '@/features/stores/current-store'
import type { PriceCalculation, StoreSummary } from '@/lib/types'
import { LoadingPanel } from '@/components/LoadingPanel'

/**
 * Kalkulator cen garmażu: lista kalkulacji z wyszukiwarką i kreator, w którym przepis składa się z produktów
 * kartoteki sklepu. Koszt 1 kg liczy się z bieżących cen zakupu.
 */
export function PriceCalculatorPage() {
  const store = useCurrentStore()
  if (!store) {
    return (
      <>
        <PageHeader title="Receptury kuchni" />
        <FullPageMessage
          title="Brak sklepu"
          description="Kalkulacje korzystają z kartoteki i cen zakupu konkretnego sklepu."
          inline
        />
      </>
    )
  }
  return <StoreCalculator key={store.id} store={store} />
}

function StoreCalculator({ store }: { store: StoreSummary }) {
  // Okno stoi nad kreatorem: zapis kalkulacji przed założeniem artykułu otwiera kreator od nowa, a okno zostaje.
  const draft = useNewArticleDraft(store.id)
  const [source, setSource] = useState<NewArticleSource | null>(null)
  const [open, setOpen] = useState(false)
  const createArticle = (calculation: PriceCalculation) => {
    const next = { calculation: { id: calculation.id, name: calculation.name } }
    setSource(next)
    setOpen(true)
    draft.mutate(draftInput(next))
  }
  return (
    <>
      <Routes>
        <Route index element={<CalculationsList store={store} />} />
        <Route path="nowa" element={<CalculationEditor storeId={store.id} onCreateArticle={createArticle} />} />
        <Route path="sklep/:partnerStoreId" element={<PartnerCalculations store={store} />} />
        <Route
          path=":calculationId"
          element={<SavedCalculation storeId={store.id} onCreateArticle={createArticle} />}
        />
        <Route path="*" element={<Navigate to={pricePaths.list} replace />} />
      </Routes>
      {source && (
        <NewArticleDialog storeId={store.id} source={source} draft={draft} open={open} onOpenChange={setOpen} />
      )}
    </>
  )
}

function SavedCalculation({
  storeId,
  onCreateArticle,
}: {
  storeId: string
  onCreateArticle: (calculation: PriceCalculation) => void
}) {
  const { calculationId } = useParams()
  const { data: calculation, isPending, isError } = useCalculation(storeId, calculationId)
  const navigate = useNavigate()

  if (isError) {
    return (
      <FullPageMessage
        title="Nie znaleziono kalkulacji"
        description="Mogła zostać usunięta albo należy do innego sklepu."
        action={{ label: 'Wróć do listy', onClick: () => navigate(pricePaths.list) }}
        inline
      />
    )
  }
  if (isPending) {
    return <LoadingPanel className="h-64 rounded-xl" />
  }
  // Po zapisie i odświeżeniu cen kreator startuje od nowa z zapisanego stanu (i bez niezapisanych zmian).
  return (
    <CalculationEditor
      key={`${calculation.updatedAt}-${calculation.pricesRefreshedAt}`}
      storeId={storeId}
      calculation={calculation}
      onCreateArticle={onCreateArticle}
    />
  )
}
