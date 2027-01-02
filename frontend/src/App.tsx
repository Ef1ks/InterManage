import type { ReactNode } from 'react'
import { createBrowserRouter, Navigate, type RouteObject, RouterProvider, useLocation } from 'react-router'

import { AppErrorPage } from '@/components/AppErrorPage'
import { AppLayout } from '@/components/layout/AppLayout'
import { MOVED_GROUP_PATHS, NAV_GROUP_PATHS } from '@/components/layout/navigation'
import { AccountPage } from '@/features/auth/AccountPage'
import { ActivationPage } from '@/features/auth/ActivationPage'
import { ForgotPasswordPage } from '@/features/auth/ForgotPasswordPage'
import { LoginPage } from '@/features/auth/LoginPage'
import { LoginScreensaver } from '@/components/layout/Screensaver'
import { ResetPasswordPage } from '@/features/auth/ResetPasswordPage'
import { RequireAuth } from '@/features/auth/RequireAuth'
import { SetPasswordPage } from '@/features/auth/SetPasswordPage'
import { BakeryCheckPage } from '@/features/bakery-check/BakeryCheckPage'
import { bakeryPath } from '@/features/bakery-check/paths'
import { recipesPath } from '@/features/deli-recipes/api'
import { DeliRecipesPage } from '@/features/deli-recipes/DeliRecipesPage'
import { ButcherPage } from '@/features/butcher/ButcherPage'
import { CollectorDevicesPage } from '@/features/collectors/CollectorDevicesPage'
import { CollectorFilesPage } from '@/features/collectors/CollectorFilesPage'
import { CollectorListsPage } from '@/features/collectors/CollectorListsPage'
import { SupplierReturnsPage } from '@/features/supplier-returns/SupplierReturnsPage'
import { supplierReturnsPath } from '@/features/supplier-returns/paths'
import { CollectorPromotionsPage } from '@/features/collectors/CollectorPromotionsPage'
import { collectorPaths } from '@/features/collectors/paths'
import { protocolEntryPath } from '@/features/protocol-entry/paths'
import { ProtocolEntryPage } from '@/features/protocol-entry/ProtocolEntryPage'
import { BaseDeliveryPage } from '@/features/base-delivery/BaseDeliveryPage'
import { ProducePage } from '@/features/produce/ProducePage'
import { producePath } from '@/features/produce/api'
import { MeaCodesPage } from '@/features/base-delivery/MeaCodesPage'
import { basePath, meaPath } from '@/features/base-delivery/paths'
import { CadPriorityPage } from '@/features/cad-priority/CadPriorityPage'
import { cadPriorityPath } from '@/features/cad-priority/paths'
import { pluPriorityPath } from '@/features/plu-priority/paths'
import { PluPriorityPage } from '@/features/plu-priority/PluPriorityPage'
import { MeaDocumentPage } from '@/features/mea/MeaDocumentPage'
import { MeaPage } from '@/features/mea/MeaPage'
import { meaOnlinePath } from '@/features/mea/paths'
import { LeafletLabelCheckPage } from '@/features/leaflet/LeafletLabelCheckPage'
import { inventoryPath } from '@/features/store-inventory/paths'
import { stocktakePath } from '@/features/stocktake/paths'
import { StoreInventoryPage } from '@/features/store-inventory/StoreInventoryPage'
import { StocktakePage } from '@/features/stocktake/StocktakePage'
import { LeafletPage } from '@/features/leaflet/LeafletPage'
import { leafletLabelsPath, leafletPath } from '@/features/leaflet/paths'
import { PromoSetupPage } from '@/features/promo-setup/PromoSetupPage'
import { promoSetupPath } from '@/features/promo-setup/paths'
import { DataEntryPage } from '@/features/data-entry/DataEntryPage'
import { DeliOrderPage } from '@/features/deli-order/DeliOrderPage'
import { ProductionPage } from '@/features/deli-production/ProductionPage'
import { PriceCalculatorPage } from '@/features/deli-prices/PriceCalculatorPage'
import { SalesPage } from '@/features/sales/SalesPage'
import { DocumentsPage } from '@/features/documents/DocumentsPage'
import { ImportPage } from '@/features/imports/ImportPage'
import { InventoryPage } from '@/features/inventory/InventoryPage'
import { KsefPage } from '@/features/ksef/KsefPage'
import { privacyPolicyPath } from '@/features/legal/paths'
import { PrivacyPolicyPage } from '@/features/legal/PrivacyPolicyPage'
import { MeatPurchasesPage } from '@/features/meat/MeatPurchasesPage'
import { AccountsMovedPage } from '@/features/settings/AccountsMovedPage'
import { BackupPage } from '@/features/settings/BackupPage'
import { TurnoverCategoriesPage } from '@/features/settings/TurnoverCategoriesPage'
import { FeedbackPage } from '@/features/feedback/FeedbackPage'
import { ChatPage } from '@/features/chat/ChatPage'
import { downloadsPath } from '@/features/downloads/paths'
import { ChangelogPage } from '@/features/changelog/ChangelogPage'
import { changelogPath } from '@/features/changelog/paths'
import { DownloadsPage } from '@/features/downloads/DownloadsPage'
import { HierarchyPage } from '@/features/store-roles/HierarchyPage'
import { StoreSettingsPage } from '@/features/store-settings/StoreSettingsPage'
import { StoresPage } from '@/features/settings/StoresPage'
import { SchedulePage } from '@/features/staff-schedule/SchedulePage'
import { TimePage } from '@/features/staff-time/TimePage'
import { StaffPage } from '@/features/staff/StaffPage'
import { TEAM_PATH } from '@/features/staff-team/api'
import { TeamNowPage } from '@/features/staff-team/TeamNowPage'
import { StaffRecordsPage } from '@/features/staff-records/StaffRecordsPage'
import { SuppliersPage } from '@/features/suppliers/SuppliersPage'
import { TOOL_ROUTES, type ToolCategory } from '@/features/tools/categories'
import { PageLayoutPage } from '@/features/page-layout/PageLayoutPage'
import { groupPagePath, pageLayoutPath } from '@/features/page-layout/paths'
import { NavGroupPage } from '@/features/tools/NavGroupPage'
import { ToolPlaceholderPage } from '@/features/tools/ToolPlaceholderPage'
import type { PermissionCategory } from '@/lib/types'
import { DashboardPage } from '@/pages/DashboardPage'
import { CashPage } from '@/features/cash/CashPage'
import { StoreLogPage } from '@/features/store-log/StoreLogPage'
import { StoreUsersPage } from '@/features/store-users/StoreUsersPage'
import { StoreResultsPage } from '@/features/store-results/StoreResultsPage'
import { ShelfMapPage } from '@/features/shelf-map/ShelfMapPage'
import { DeliveryIntakePage } from '@/features/delivery-intake/DeliveryIntakePage'
import { SupplierOffersPage } from '@/features/supplier-offers/SupplierOffersPage'
import { TransfersPage } from '@/features/transfers/TransfersPage'
import { AssistantPage } from '@/features/assistant/AssistantPage'
import { ProduceOrderPage } from '@/features/produce-orders/ProduceOrderPage'

/** Gotowe moduły; reszta kategorii pokazuje stronę "w przygotowaniu". */
const TOOL_PAGES: Partial<Record<PermissionCategory, ReactNode>> = {
  SALES: <SalesPage />,
  IMPORTS: <ImportPage />,
  INVENTORY: <InventoryPage />,
  DELI_ORDERS: <DeliOrderPage />,
  DOCUMENTS: <DocumentsPage />,
  DELI_PRICES: <PriceCalculatorPage />,
  KSEF_INVOICES: <KsefPage />,
  DATA_ENTRY: <DataEntryPage />,
  SUPPLIERS: <SuppliersPage />,
  MEAT_PURCHASES: <MeatPurchasesPage />,
  DELI_PRODUCTION: <ProductionPage />,
  BUTCHER_PRODUCTION: <ButcherPage />,
  STAFF: <StaffPage />,
  STAFF_RECORDS: <StaffRecordsPage />,
  STAFF_SCHEDULE: <SchedulePage />,
  STAFF_TIME: <TimePage />,
  CASH_REPORT: <CashPage />,
  STORE_LOG: <StoreLogPage />,
  ACCOUNTS: <StoreUsersPage />,
  STORE_RESULTS: <StoreResultsPage />,
  SHELF_MAP: <ShelfMapPage />,
  DELIVERY_INTAKE: <DeliveryIntakePage />,
  SUPPLIER_OFFERS: <SupplierOffersPage />,
  ASSISTANT: <AssistantPage />,
  ORDERS: <ProduceOrderPage />,
  TRANSFERS: <TransfersPage />,
}

/** Raporty były pod /sprzedaz: stare linki (zadania, zakładki) prowadzą do tej samej podstrony z tymi samymi filtrami. */
function MovedSalesRedirect() {
  const { pathname, search, hash } = useLocation()
  return <Navigate to={pathname.replace(/^\/sprzedaz/, TOOL_ROUTES.SALES.path) + search + hash} replace />
}

const toolRoutes = (Object.keys(TOOL_ROUTES) as ToolCategory[]).map((category) => ({
  // Gwiazdka: moduły mają własne podstrony (np. /zamowienie-garmazu/przychodzace).
  path: `${TOOL_ROUTES[category].path}/*`,
  element: (
    <RequireAuth permission={{ category }}>
      {TOOL_PAGES[category] ?? <ToolPlaceholderPage category={category} />}
    </RequireAuth>
  ),
}))

// Router powstaje dopiero przy pierwszym wyświetleniu, bo pod adresem panelu administratora działa inna aplikacja.
const routes: RouteObject[] = [
  {
    path: '/logowanie',
    element: (
      <>
        <LoginPage />
        <LoginScreensaver />
      </>
    ),
  },
  { path: '/aktywacja', element: <ActivationPage /> },
  { path: '/nie-pamietam-hasla', element: <ForgotPasswordPage /> },
  { path: '/nowe-haslo', element: <ResetPasswordPage /> },
  // Publiczna, bez logowania: adres podany w Sklepie Play.
  { path: privacyPolicyPath, element: <PrivacyPolicyPage /> },
  {
    path: '/ustaw-haslo',
    element: (
      <RequireAuth allowPasswordSetup>
        <SetPasswordPage />
      </RequireAuth>
    ),
  },
  {
    element: (
      <RequireAuth>
        <AppLayout />
      </RequireAuth>
    ),
    children: [
      { index: true, element: <DashboardPage /> },
      { path: '/konto', element: <AccountPage /> },
      // Dla każdego zalogowanego; pozycje zmienia tylko właściciel.
      { path: downloadsPath, element: <DownloadsPage /> },
      { path: changelogPath, element: <ChangelogPage /> },
      // Główne kategorie z menu: kafelki narzędzi grupy (uprawnienia sprawdza każde narzędzie osobno).
      ...NAV_GROUP_PATHS.map((path) => ({ path, element: <NavGroupPage /> })),
      { path: groupPagePath(':key'), element: <NavGroupPage /> },
      ...Object.entries(MOVED_GROUP_PATHS).map(([path, to]) => ({ path, element: <Navigate to={to} replace /> })),
      { path: '/sprzedaz/*', element: <MovedSalesRedirect /> },
      ...toolRoutes,
      {
        // Receptury wędlin: gotowe wyroby rzeźni ze składem, z nich liczy się karta HACCP.
        path: `${recipesPath}/*`,
        element: (
          <RequireAuth permission={{ category: 'SMOKEHOUSE_RECIPES' }}>
            <DeliRecipesPage />
          </RequireAuth>
        ),
      },
      {
        // Weryfikacja piekarni.
        path: `${bakeryPath}/*`,
        element: (
          <RequireAuth permission={{ category: 'BAKERY_CHECK' }}>
            <BakeryCheckPage />
          </RequireAuth>
        ),
      },
      {
        // Dostawa z bazy i kody MEA: kto wprowadza faktury, wprowadza też dokumenty z bazy.
        path: `${basePath}/*`,
        element: (
          <RequireAuth permission={{ category: 'BASE_DELIVERY' }}>
            <BaseDeliveryPage />
          </RequireAuth>
        ),
      },
      {
        // Kontrola cen zakupów świeżych: ceny warzyw i mięsa z lady z dostaw z bazy i faktur.
        path: producePath,
        element: (
          <RequireAuth permission={{ category: 'PRODUCE_PRICES' }}>
            <ProducePage />
          </RequireAuth>
        ),
      },
      {
        // ITM8 z cadencier do ustawienia jako priorytetowe.
        path: cadPriorityPath,
        element: (
          <RequireAuth permission={{ category: 'CAD_PRIORITY' }}>
            <CadPriorityPage />
          </RequireAuth>
        ),
      },
      {
        // PLU na kodach priorytetowych (rejony 32 i 33).
        path: pluPriorityPath,
        element: (
          <RequireAuth permission={{ category: 'PLU_PRIORITY' }}>
            <PluPriorityPage />
          </RequireAuth>
        ),
      },
      {
        // Protokoły: okrojone wprowadzanie danych (EAN i ilość), ten sam plik protokołu co we wprowadzaniu danych.
        path: protocolEntryPath,
        element: (
          <RequireAuth permission={{ category: 'PROTOCOL_ENTRY' }}>
            <ProtocolEntryPage />
          </RequireAuth>
        ),
      },
      {
        path: collectorPaths.lists,
        element: (
          <RequireAuth permission={{ category: 'COLLECTOR_LISTS' }}>
            <CollectorListsPage />
          </RequireAuth>
        ),
      },
      {
        path: collectorPaths.inventories,
        element: (
          <RequireAuth permission={{ category: 'COLLECTOR_INVENTORIES' }}>
            <CollectorFilesPage kind="INVENTORY" />
          </RequireAuth>
        ),
      },
      {
        path: collectorPaths.orders,
        element: (
          <RequireAuth permission={{ category: 'COLLECTOR_ORDERS' }}>
            <CollectorFilesPage kind="ORDER" />
          </RequireAuth>
        ),
      },
      {
        // Zwroty do dostawcy: kto przyjmuje towar, ten go oddaje.
        path: supplierReturnsPath,
        element: (
          <RequireAuth permission={{ category: 'SUPPLIER_RETURNS' }}>
            <SupplierReturnsPage />
          </RequireAuth>
        ),
      },
      {
        path: collectorPaths.promotions,
        element: (
          <RequireAuth permission={{ category: 'COLLECTOR_PROMOTIONS' }}>
            <CollectorPromotionsPage />
          </RequireAuth>
        ),
      },
      {
        path: collectorPaths.devices,
        element: (
          <RequireAuth permission={{ category: 'COLLECTOR_DEVICES' }}>
            <CollectorDevicesPage />
          </RequireAuth>
        ),
      },
      { path: '/ustawienia-sklepu/kolektory', element: <Navigate to={collectorPaths.devices} replace /> },
      // Dawne Zakupy warzyw (do 11.12.2026), zakładki i zapisane adresy pracowników.
      { path: '/zakupy-warzyw', element: <Navigate to={producePath} replace /> },
      {
        path: meaPath,
        element: (
          <RequireAuth permission={{ category: 'MEA_CODES' }}>
            <MeaCodesPage />
          </RequireAuth>
        ),
      },
      {
        // Moduł MEA: lista z portalu Grupy Muszkieterów.
        path: meaOnlinePath,
        element: (
          <RequireAuth permission={{ category: 'MEA_ONLINE' }}>
            <MeaPage />
          </RequireAuth>
        ),
      },
      {
        // Dokument MEA z ilościami R1-R4 (jak okno dokumentu w eMEA).
        path: `${meaOnlinePath}/:number`,
        element: (
          <RequireAuth permission={{ category: 'MEA_ONLINE' }}>
            <MeaDocumentPage />
          </RequireAuth>
        ),
      },
      {
        // Opracowanie gazetki: jak dostawa z bazy.
        path: leafletPath,
        element: (
          <RequireAuth permission={{ category: 'LEAFLET' }}>
            <LeafletPage />
          </RequireAuth>
        ),
      },
      {
        path: promoSetupPath,
        element: (
          <RequireAuth permission={{ category: 'PROMO_SETUP' }}>
            <PromoSetupPage />
          </RequireAuth>
        ),
      },
      {
        path: leafletLabelsPath,
        element: (
          <RequireAuth permission={{ category: 'LEAFLET_LABELS' }}>
            <LeafletLabelCheckPage />
          </RequireAuth>
        ),
      },
      {
        path: `${inventoryPath}/*`,
        element: (
          <RequireAuth permission={{ category: 'INVENTORY_COUNT' }}>
            <StoreInventoryPage />
          </RequireAuth>
        ),
      },
      {
        path: `${stocktakePath}/*`,
        element: (
          <RequireAuth permission={{ category: 'STOCKTAKE' }}>
            <StocktakePage />
          </RequireAuth>
        ),
      },
      {
        // Ustawienia wybranego sklepu: sekcje według uprawnień (budżet rejonów, sklepy zaprzyjaźnione).
        path: '/ustawienia-sklepu/*',
        element: (
          <RequireAuth>
            <StoreSettingsPage />
          </RequireAuth>
        ),
      },
      {
        path: pageLayoutPath,
        element: (
          <RequireAuth ownerOnly>
            <PageLayoutPage />
          </RequireAuth>
        ),
      },
      {
        path: '/ustawienia/sklepy',
        element: (
          <RequireAuth ownerOnly>
            <StoresPage />
          </RequireAuth>
        ),
      },
      {
        path: '/ustawienia/hierarchia',
        element: (
          <RequireAuth>
            <HierarchyPage />
          </RequireAuth>
        ),
      },
      { path: '/ustawienia/role', element: <Navigate to="/ustawienia/hierarchia" replace /> },
      {
        path: '/ustawienia/uzytkownicy',
        element: (
          <RequireAuth ownerOnly>
            <AccountsMovedPage />
          </RequireAuth>
        ),
      },
      { path: '/czat', element: <ChatPage /> },
      { path: TEAM_PATH, element: <TeamNowPage /> },
      {
        path: '/zgloszenia',
        element: (
          <RequireAuth ownerOnly>
            <FeedbackPage />
          </RequireAuth>
        ),
      },
      {
        path: '/ustawienia/obroty-z-dostawcami',
        element: (
          <RequireAuth ownerOnly>
            <TurnoverCategoriesPage />
          </RequireAuth>
        ),
      },
      {
        path: '/ustawienia/kopia-zapasowa',
        element: (
          <RequireAuth ownerOnly>
            <BackupPage />
          </RequireAuth>
        ),
      },
      { path: '*', element: <Navigate to="/" replace /> },
    ],
  },
]

let router: ReturnType<typeof createBrowserRouter> | undefined

export function App() {
  router ??= createBrowserRouter([{ errorElement: <AppErrorPage />, children: routes }])
  return <RouterProvider router={router} />
}
