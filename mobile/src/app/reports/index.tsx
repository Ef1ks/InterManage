import { ScrollView } from 'react-native'

import { useDockInset } from '@/components/FloatingDock'
import { AlertIcon, BeefIcon, ChartIcon, ClipboardIcon, StoreIcon } from '@/components/icons'
import { LinkRow, ReportList } from '@/components/report-parts'
import { EmptyState, Muted } from '@/components/ui'
import { useAuth } from '@/lib/auth'
import { date } from '@/lib/format'
import { useReportsOverview } from '@/lib/queries'
import { useTheme } from '@/lib/theme'

/** Raporty sprzedaży dostępne w telefonie; pozostałe są w przeglądarce. */
export default function ReportsScreen() {
  const t = useTheme()
  const { store, canSeeReports, resultStores } = useAuth()
  const dockInset = useDockInset()
  const results = resultStores.length > 0
  const icon = { color: t.chartNow, size: 24 }

  return (
    <ScrollView contentContainerStyle={{ padding: 20, gap: 12, paddingBottom: dockInset }}>
      {canSeeReports && store ? <DataUntil storeId={store.id} storeNumber={store.number} /> : null}
      {results || canSeeReports ? (
        <ReportList>
          {results ? (
            <LinkRow
              icon={<StoreIcon {...icon} />}
              title="Wyniki sklepów"
              description="Tydzień wobec roku temu, cel marży i ostatni dzień w każdym sklepie."
              href="/store-results"
              last={!canSeeReports}
            />
          ) : null}
          {canSeeReports ? (
            <>
              <LinkRow
                icon={<ChartIcon {...icon} />}
                title="Porównanie sprzedaży"
                description="Dzień, tydzień albo miesiąc wobec roku temu, od rejonów do artykułów."
                href="/reports/comparison"
              />
              <LinkRow
                icon={<ClipboardIcon {...icon} />}
                title="Podsumowanie sprzedaży i strat"
                description="Marża, likwidacje i marża po stratach według rejonów, z celem na rok."
                href="/reports/summary"
              />
              <LinkRow
                icon={<BeefIcon {...icon} />}
                title="Raport lady"
                description="Mięso, garmaż i drób, także wobec innych sklepów."
                href="/reports/counter"
              />
              <LinkRow
                icon={<AlertIcon {...icon} />}
                title="Braki towaru"
                description="Co się skończyło albo zaraz skończy, do sprawdzenia na sali."
                href="/reports/stock-gaps"
                last
              />
            </>
          ) : null}
        </ReportList>
      ) : null}
      {canSeeReports ? (
        <Muted style={{ paddingHorizontal: 4, lineHeight: 19 }}>
          Pozostałe raporty, wydruki i ustawienia raportów są w aplikacji w przeglądarce.
        </Muted>
      ) : (
        <EmptyState title="Brak dostępu do raportów sprzedaży">
          Twoja ranga w tym sklepie ich nie obejmuje. Dostęp nadaje właściciel.
        </EmptyState>
      )}
    </ScrollView>
  )
}

/** Do którego dnia jest wgrana sprzedaż, zanim ktoś otworzy raport i zdziwi się brakiem wczorajszego dnia. */
function DataUntil({ storeId, storeNumber }: { storeId: string; storeNumber: string }) {
  const overview = useReportsOverview(storeId)
  if (!overview.data) return null
  const last = overview.data.lastSaleDate
  return (
    <Muted style={{ paddingHorizontal: 4 }}>
      Sklep {storeNumber} · {last ? `sprzedaż wgrana do ${date(last)}` : 'bez wgranej sprzedaży'}
    </Muted>
  )
}
