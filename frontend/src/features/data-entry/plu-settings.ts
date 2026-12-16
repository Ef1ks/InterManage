import type { PluSection } from './mercalys-macro'

/** Wybrana sekcja wagi i format etykiety każdej sekcji: ustawienie stanowiska, zapamiętane w przeglądarce. */
export type PluSettings = { section: PluSection; formats: Record<PluSection, string> }

const SETTINGS_KEY = 'intermanage.pluMacro'
const DEFAULT_SETTINGS: PluSettings = { section: '1', formats: { '1': '83', '2': '' } }

export function readPluSettings(): PluSettings {
  try {
    const saved = JSON.parse(localStorage.getItem(SETTINGS_KEY) ?? 'null') as Partial<PluSettings> | null
    if (saved) {
      return {
        section: saved.section === '2' ? '2' : '1',
        formats: { ...DEFAULT_SETTINGS.formats, ...saved.formats },
      }
    }
  } catch {
    // brak dostępu do localStorage: domyślne ustawienia
  }
  return DEFAULT_SETTINGS
}

export function writePluSettings(settings: PluSettings) {
  try {
    localStorage.setItem(SETTINGS_KEY, JSON.stringify(settings))
  } catch {
    // ustawienie zostaje tylko do zamknięcia okna
  }
}
