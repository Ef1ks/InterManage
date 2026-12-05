import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import { QueryClientProvider } from '@tanstack/react-query'
import { ReactQueryDevtools } from '@tanstack/react-query-devtools'
import { Provider } from 'react-redux'
import { ThemeProvider } from 'next-themes'

import { AdminApp } from '@/admin/AdminApp'
import { isAdminHost } from '@/admin/host'
import { App } from '@/App'
import { SplashScreen } from '@/components/SplashScreen'
import { StaleToastSweeper } from '@/components/StaleToastSweeper'
import { Toaster } from '@/components/ui/sonner'
import { queryClient } from '@/lib/query-client'
import { THEME_STORAGE_KEY } from '@/lib/theme'
import { store } from '@/store'

import './index.css'

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    {/* Klasa .dark na <html>; domyślnie motyw z systemu. disableTransitionOnChange: przejścia kolorów w komponentach
        nie ciągną się przy zmianie, całość przenika useThemeChoice. */}
    <ThemeProvider
      attribute="class"
      defaultTheme="system"
      enableSystem
      storageKey={THEME_STORAGE_KEY}
      disableTransitionOnChange
    >
      <Provider store={store}>
        <QueryClientProvider client={queryClient}>
          {/* admin.intermanage.pl: panel administratora z własnym logowaniem, ten sam build. */}
          {isAdminHost() ? (
            <AdminApp />
          ) : (
            <>
              <App />
              <SplashScreen />
            </>
          )}
          {/* Pod nagłówkiem (h-14), żeby powiadomienie nie zasłaniało jego przycisków. */}
          <Toaster position="top-right" richColors offset={{ top: '4.25rem' }} mobileOffset={{ top: '4.25rem' }} />
          <StaleToastSweeper />
          <ReactQueryDevtools buttonPosition="bottom-left" />
        </QueryClientProvider>
      </Provider>
    </ThemeProvider>
  </StrictMode>,
)
