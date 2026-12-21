import { Image } from 'expo-image'
import { Stack, useLocalSearchParams } from 'expo-router'
import { useMemo, useState } from 'react'
import { Pressable, ScrollView, StyleSheet, Text, TextInput, View } from 'react-native'
import { useSafeAreaInsets } from 'react-native-safe-area-context'

import { KeyboardScreen } from '@/components/KeyboardScreen'
import { PhotoViewer } from '@/components/PhotoViewer'
import { PickerField, type PickerOption } from '@/components/PickerField'
import { Badge, Button, ErrorText, Loading, Muted } from '@/components/ui'
import { ApiError, imageSource } from '@/lib/api'
import { useAuth } from '@/lib/auth'
import {
  parseQuantity,
  quantityText,
  useBakeryActions,
  useBakeryCheck,
  wzForm,
  wzScanPath,
  type BakeryScanLine,
  type BakeryScanMatch,
} from '@/lib/bakery'
import { date, quantity } from '@/lib/format'
import { useTheme } from '@/lib/theme'

const NONE = 'none'

const sourceLabel: Record<BakeryScanMatch, string> = {
  AI: 'automat',
  REMEMBERED: 'zapamiętane',
  MANUAL: 'wybrane ręcznie',
}

/**
 * Jedna WZ: zdjęcie, pozycje odczytane ze skanu z artykułem (pozycję bez artykułu albo przypisaną błędnie
 * przypisuje się tu, a wybór zostaje zapamiętany dla dostawcy) i ilości w WZ do poprawienia.
 */
export default function BakeryWzScreen() {
  const t = useTheme()
  const insets = useSafeAreaInsets()
  const { store } = useAuth()
  const { check: checkId, wz: wzId } = useLocalSearchParams<{ check: string; wz: string }>()
  const storeId = store?.id ?? ''
  const check = useBakeryCheck(storeId, checkId)
  const actions = useBakeryActions(storeId, checkId)
  const [viewer, setViewer] = useState(false)
  const [edits, setEdits] = useState<Record<string, { quantity: string; returnQuantity: string }>>({})
  const [error, setError] = useState<string | null>(null)

  const wz = check.data?.wz.find((item) => item.id === wzId)
  const options = useMemo<PickerOption[]>(
    () => [
      { value: NONE, label: 'Bez artykułu', hint: 'Pozycja nie jest towarem z kartoteki' },
      ...(check.data?.articles ?? []).map((article) => ({
        value: article.productId,
        label: article.name ?? article.ean,
        hint: article.ean,
        search: article.itm8,
      })),
    ],
    [check.data?.articles],
  )

  if (!store || check.isPending) return <Loading />
  if (check.isError || !wz) {
    return (
      <View style={{ padding: 20, gap: 12 }}>
        <ErrorText>Nie udało się wczytać WZ.</ErrorText>
        <Button title="Spróbuj ponownie" variant="secondary" onPress={() => void check.refetch()} />
      </View>
    )
  }

  const fail = (e: Error) => setError(e instanceof ApiError ? e.message : 'Nie udało się zapisać.')
  const assign = (line: BakeryScanLine, value: string) => {
    setError(null)
    actions.assign.mutate({ wzId: wz.id, lineId: line.id, productId: value === NONE ? null : value }, { onError: fail })
  }

  const changed = Object.entries(edits)
  const invalid = changed.some(
    ([, edit]) => parseQuantity(edit.quantity) === undefined || parseQuantity(edit.returnQuantity) === undefined,
  )
  const save = () => {
    setError(null)
    const changes = Object.fromEntries(
      changed.map(([productId, edit]) => [
        productId,
        { quantity: parseQuantity(edit.quantity) ?? null, returnQuantity: parseQuantity(edit.returnQuantity) ?? null },
      ]),
    )
    actions.saveWz.mutate({ wzId: wz.id, form: wzForm(wz, changes) }, { onSuccess: () => setEdits({}), onError: fail })
  }

  const image = wz.scanId && wz.scanContentType?.startsWith('image/')
  const scanSource = imageSource(`${wzScanPath(storeId, checkId, wz.id)}?v=${wz.scanId}`)
  const unmatched = wz.scanLines.filter((line) => line.article === null).length

  return (
    <KeyboardScreen>
      <Stack.Screen options={{ title: `WZ ${wz.number ?? 'bez numeru'}` }} />
      <ScrollView
        contentContainerStyle={{ padding: 20, gap: 14, paddingBottom: insets.bottom + 40 }}
        keyboardShouldPersistTaps="handled"
      >
        <View style={{ flexDirection: 'row', gap: 12, alignItems: 'center' }}>
          {image ? (
            <Pressable onPress={() => setViewer(true)} accessibilityRole="imagebutton" accessibilityLabel="Zdjęcie WZ">
              <Image source={scanSource} style={[styles.thumb, { backgroundColor: t.muted }]} contentFit="cover" />
            </Pressable>
          ) : null}
          <View style={{ flex: 1, gap: 3 }}>
            <Text style={{ color: t.text, fontSize: 17, fontWeight: '700' }}>WZ {wz.number ?? 'bez numeru'}</Text>
            <Muted>
              {wz.deliveryDate ? `${wz.dateEstimated ? 'ok. ' : ''}${date(wz.deliveryDate)}` : 'bez daty'}
              {wz.scanId && !image ? ' · skan PDF (podgląd w przeglądarce)' : ''}
            </Muted>
          </View>
        </View>

        {wz.scanLines.length > 0 ? (
          <View style={{ gap: 10 }}>
            <View style={{ flexDirection: 'row', alignItems: 'center', gap: 8, paddingHorizontal: 4 }}>
              <Text style={[styles.section, { color: t.mutedText }]}>Pozycje ze zdjęcia · {wz.scanLines.length}</Text>
              {unmatched > 0 ? <Badge tone="warn">bez artykułu: {unmatched}</Badge> : null}
            </View>
            <Muted style={{ paddingHorizontal: 4, lineHeight: 18 }}>
              Dotknij pozycji, żeby zmienić artykuł. Ilość przejdzie do wybranego, a wybór zapamiętamy dla dostawcy.
            </Muted>
            {wz.scanLines.map((line) => (
              <View key={line.id} style={{ gap: 4 }}>
                <PickerField
                  label={[
                    line.name,
                    line.quantity !== null && `ilość ${quantity(line.quantity)}`,
                    line.returnQuantity !== null && `zwrot ${quantity(line.returnQuantity)}`,
                  ]
                    .filter(Boolean)
                    .join(' · ')}
                  placeholder="Bez artykułu"
                  options={options}
                  value={line.article?.productId ?? (line.source === 'AI' ? null : NONE)}
                  onChange={(value) => assign(line, value)}
                  invalid={line.article === null && line.source === 'AI'}
                  disabled={actions.assign.isPending}
                  searchPlaceholder="Szukaj artykułu (nazwa, EAN)"
                />
                <Muted style={{ paddingHorizontal: 4 }}>
                  {[line.article ? sourceLabel[line.source] : null, line.note].filter(Boolean).join(' · ')}
                </Muted>
              </View>
            ))}
          </View>
        ) : wz.scanId ? (
          <Muted style={{ paddingHorizontal: 4 }}>Zdjęcie nie zostało jeszcze odczytane.</Muted>
        ) : (
          <Muted style={{ paddingHorizontal: 4 }}>Ta WZ nie ma jeszcze zdjęcia.</Muted>
        )}

        <Text style={[styles.section, { color: t.mutedText, marginTop: 8 }]}>Ilości w WZ · {wz.lines.length}</Text>
        {wz.lines.length === 0 ? (
          <Muted style={{ paddingHorizontal: 4 }}>Bez wpisanych ilości.</Muted>
        ) : (
          wz.lines.map((line) => {
            const id = line.article.productId
            const edit = edits[id] ?? {
              quantity: quantityText(line.quantity),
              returnQuantity: quantityText(line.returnQuantity),
            }
            const change = (field: 'quantity' | 'returnQuantity', value: string) =>
              setEdits((current) => ({ ...current, [id]: { ...edit, [field]: value } }))
            const fromScan = line.scannedQuantity !== null && line.scannedQuantity === line.quantity && !edits[id]
            return (
              <View key={id} style={[styles.line, { borderColor: t.border }]}>
                <View style={{ flex: 1, gap: 2 }}>
                  <Text numberOfLines={2} style={{ color: t.text, fontSize: 15 }}>
                    {line.article.name ?? line.article.ean}
                  </Text>
                  <Muted>
                    {[line.article.ean, line.manual && 'dopisany', fromScan && 'ze zdjęcia']
                      .filter(Boolean)
                      .join(' · ')}
                  </Muted>
                </View>
                <TextInput
                  value={edit.quantity}
                  onChangeText={(value) => change('quantity', value)}
                  inputMode="decimal"
                  placeholder="ilość"
                  placeholderTextColor={t.mutedText}
                  accessibilityLabel={`Ilość: ${line.article.name}`}
                  style={[
                    styles.input,
                    {
                      color: t.text,
                      backgroundColor: t.card,
                      borderColor: parseQuantity(edit.quantity) === undefined ? t.danger : t.border,
                    },
                  ]}
                />
                <TextInput
                  value={edit.returnQuantity}
                  onChangeText={(value) => change('returnQuantity', value)}
                  inputMode="decimal"
                  placeholder="zwrot"
                  placeholderTextColor={t.mutedText}
                  accessibilityLabel={`Zwrot: ${line.article.name}`}
                  style={[
                    styles.input,
                    styles.returnInput,
                    {
                      color: t.text,
                      backgroundColor: t.card,
                      borderColor: parseQuantity(edit.returnQuantity) === undefined ? t.danger : t.border,
                    },
                  ]}
                />
              </View>
            )
          })
        )}
        {changed.length > 0 ? (
          <View style={{ gap: 8 }}>
            <Button title="Zapisz ilości" onPress={save} loading={actions.saveWz.isPending} disabled={invalid} />
            <Button title="Cofnij zmiany" variant="ghost" onPress={() => setEdits({})} />
          </View>
        ) : null}
        {error ? <ErrorText>{error}</ErrorText> : null}
      </ScrollView>
      {viewer ? (
        <PhotoViewer source={scanSource} title={`WZ ${wz.number ?? ''}`} onClose={() => setViewer(false)} />
      ) : null}
    </KeyboardScreen>
  )
}

const styles = StyleSheet.create({
  section: { fontSize: 13, fontWeight: '600' },
  thumb: { width: 56, height: 72, borderRadius: 8 },
  line: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 8,
    paddingVertical: 8,
    borderBottomWidth: StyleSheet.hairlineWidth,
  },
  input: {
    width: 72,
    minHeight: 44,
    borderWidth: 1,
    borderRadius: 10,
    paddingHorizontal: 10,
    fontSize: 16,
    textAlign: 'right',
    fontVariant: ['tabular-nums'],
  },
  returnInput: { width: 64 },
})
