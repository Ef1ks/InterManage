import { useState, useSyncExternalStore } from 'react'
import { toast } from 'sonner'

import { ApiError, downloadFile, printFile } from '@/lib/api'

import { invoicePdfPath, type InvoicePrintVariant, useRefreshDataEntryInvoices } from './api'

const VARIANT_KEY = 'intermanage.dataEntryPrintVariant'

export const PRINT_VARIANT_LABELS: Record<InvoicePrintVariant, string> = {
  BASIC: 'podstawowa',
  FULL: 'pełna',
}

function storedVariant(): InvoicePrintVariant {
  try {
    return localStorage.getItem(VARIANT_KEY) === 'FULL' ? 'FULL' : 'BASIC'
  } catch {
    return 'BASIC'
  }
}

// Jeden wybór dla całej strony: zmiana w menu wiersza od razu obowiązuje w drugim kroku okna i nad tabelą.
let currentVariant: InvoicePrintVariant | null = null
const listeners = new Set<() => void>()

function variantSnapshot(): InvoicePrintVariant {
  if (currentVariant === null) currentVariant = storedVariant()
  return currentVariant
}

function subscribeVariant(listener: () => void) {
  listeners.add(listener)
  // Wybór z innej karty przeglądarki.
  const onStorage = (event: StorageEvent) => {
    if (event.key !== VARIANT_KEY) return
    currentVariant = storedVariant()
    listener()
  }
  window.addEventListener('storage', onStorage)
  return () => {
    listeners.delete(listener)
    window.removeEventListener('storage', onStorage)
  }
}

function saveVariant(value: InvoicePrintVariant) {
  currentVariant = value
  try {
    localStorage.setItem(VARIANT_KEY, value)
  } catch {
    // Tryb prywatny: wariant obowiązuje do odświeżenia strony.
  }
  listeners.forEach((listener) => listener())
}

/**
 * Wydruk i pobranie faktury z okna wczytywania i z tabeli. Domyślnie wydruk podstawowy (pozycje, opis, dokumenty
 * WZ); wybrany wariant zostaje w przeglądarce. Pobranie i wydruk dają fakturze status "pobrana" (zapisuje serwer).
 */
export function useInvoiceFiles(storeId: string) {
  const refresh = useRefreshDataEntryInvoices(storeId)
  const variant = useSyncExternalStore(subscribeVariant, variantSnapshot)
  const [busy, setBusy] = useState<'print' | 'download' | null>(null)
  const setVariant = saveVariant

  const run = async (kind: 'print' | 'download', invoiceId: string) => {
    setBusy(kind)
    try {
      const path = invoicePdfPath(storeId, invoiceId, variant)
      if (kind === 'print') {
        await printFile(path)
      } else {
        await downloadFile(path, 'faktura.pdf')
      }
    } catch (error) {
      toast.error(error instanceof ApiError ? error.message : 'Nie udało się pobrać faktury')
    } finally {
      setBusy(null)
      void refresh()
    }
  }

  return {
    variant,
    setVariant,
    busy,
    print: (invoiceId: string) => run('print', invoiceId),
    download: (invoiceId: string) => run('download', invoiceId),
  }
}
