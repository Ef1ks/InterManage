import { toast } from 'sonner'

import { SelectField } from '@/components/form'
import { Card, CardContent } from '@/components/ui/card'
import { useMeatSettings, useSaveMeatSettings } from '@/features/meat/api'
import { ApiError } from '@/lib/api'
import type { StoreSummary } from '@/lib/types'

const NONE = 'brak'

/**
 * Ustawienia zakupu mięsa sklepu: rozmowa czatu, na którą idzie informacja o każdym przesłanym dokumencie WZ (z
 * telefonu i z przeglądarki). Zmiana zapisuje się od razu.
 */
export function MeatSettingsView({ store }: { store: StoreSummary }) {
  const query = useMeatSettings(store.id)
  const save = useSaveMeatSettings(store.id)
  const settings = query.data

  const options = [
    { value: NONE, label: 'Bez informacji na czacie' },
    ...(settings?.conversations ?? []).map((conversation) => ({
      value: conversation.id,
      label: `${conversation.name} (${conversation.hint})`,
    })),
  ]
  // Rozmowa wybrana przez kogoś innego, w której mnie nie ma: zostaje na liście, żeby było widać, że coś jest ustawione.
  if (settings?.notifyConversationId && !settings.conversations.some((c) => c.id === settings.notifyConversationId)) {
    options.push({ value: settings.notifyConversationId, label: 'Rozmowa, w której Cię nie ma' })
  }

  const change = (value: string) => {
    const next = value === NONE || value === '' ? null : value
    if (!settings || next === settings.notifyConversationId) return
    save.mutate(next, {
      onSuccess: (saved) =>
        toast.success(
          saved.notifyConversationName
            ? `Informacje o WZ pójdą na: ${saved.notifyConversationName}`
            : 'Informacje o WZ wyłączone',
        ),
      onError: (e) => toast.error(e instanceof ApiError ? e.message : 'Nie udało się zapisać'),
    })
  }

  return (
    <Card className="max-w-2xl">
      <CardContent>
        <h2 className="text-base font-semibold">Informacja o przesłanym WZ</h2>
        <p className="mt-1 mb-5 text-sm text-muted-foreground">
          {query.isError
            ? 'Nie udało się wczytać ustawień. Odśwież stronę.'
            : 'Po odczytaniu każdego zdjęcia albo skanu WZ na wybraną rozmowę idzie wiadomość z dostawcą, numerem, datą dostawy i liczbą pozycji. Pisze ją osoba, która przesłała dokument, a gdy nie ma jej w tej rozmowie, osoba, która ją tu wybrała.'}
        </p>
        <SelectField
          label="Rozmowa na czacie"
          options={options}
          value={settings ? (settings.notifyConversationId ?? NONE) : ''}
          onChange={change}
          disabled={!settings || save.isPending}
          hint="Do wyboru czat całego sklepu i grupy, w których jesteś."
        />
      </CardContent>
    </Card>
  )
}
