import { router } from 'expo-router'
import { memo, useCallback, useMemo } from 'react'
import { FlatList, Pressable, StyleSheet, Text, View } from 'react-native'

import { useDockInset } from '@/components/FloatingDock'
import { ChevronRightIcon } from '@/components/icons'
import { PickerField, type PickerOption } from '@/components/PickerField'
import { Button, ErrorText, Loading, Muted } from '@/components/ui'
import { useAuth } from '@/lib/auth'
import { useRecentBakerySuppliers, type BakeryRecentSupplier } from '@/lib/bakery'
import { useSuppliers } from '@/lib/deliveries'
import { date } from '@/lib/format'
import { useTheme } from '@/lib/theme'

/**
 * Weryfikacja piekarni w telefonie: wybór dostawcy (ostatnio sprawdzani na górze), potem jego weryfikacje i bony.
 * Zdjęcia WZ robi się w weryfikacji, a AI wpisuje z nich ilości w tle.
 */
export default function BakeryScreen() {
  const t = useTheme()
  const { store } = useAuth()
  const dockInset = useDockInset()
  const storeId = store?.id ?? ''
  const recent = useRecentBakerySuppliers(storeId)
  const suppliers = useSuppliers(storeId)
  const open = useCallback(
    (id: string, name: string) => router.push({ pathname: '/bakery/supplier', params: { id, name } }),
    [],
  )
  const options = useMemo<PickerOption[]>(
    () =>
      (suppliers.data ?? []).map((supplier) => ({
        value: supplier.id,
        label: supplier.name,
        hint: supplier.code,
        search: supplier.nip,
      })),
    [suppliers.data],
  )

  if (!store) return <Loading />

  return (
    <FlatList
      data={recent.data}
      keyExtractor={(item) => item.id}
      renderItem={({ item }) => <SupplierRow supplier={item} onOpen={open} />}
      ListHeaderComponent={
        <View style={{ gap: 16, paddingBottom: 14 }}>
          <Muted style={{ lineHeight: 19 }}>
            Zrób zdjęcie każdej WZ dostawcy. AI odczyta ilości i zwroty w tle, a pozycje, których nie dopasuje,
            przypiszesz sam. Podsumowanie z fakturą jest w przeglądarce.
          </Muted>
          <PickerField
            label="Dostawca"
            placeholder="Wybierz dostawcę"
            options={options}
            value={null}
            onChange={(id) => open(id, options.find((option) => option.value === id)?.label ?? '')}
            searchPlaceholder="Szukaj dostawcy (nazwa, kod, NIP)"
          />
          <Text style={{ color: t.mutedText, fontSize: 13, fontWeight: '600', paddingHorizontal: 4 }}>
            Ostatnio sprawdzani
          </Text>
        </View>
      }
      ListEmptyComponent={
        recent.isPending ? (
          <Loading />
        ) : recent.isError ? (
          <View style={{ gap: 12 }}>
            <ErrorText>Nie udało się wczytać dostawców.</ErrorText>
            <Button title="Spróbuj ponownie" variant="secondary" onPress={() => void recent.refetch()} />
          </View>
        ) : (
          <Muted style={{ paddingHorizontal: 4 }}>Jeszcze nie było weryfikacji. Wybierz dostawcę wyżej.</Muted>
        )
      }
      contentContainerStyle={{ padding: 20, paddingBottom: dockInset }}
      onRefresh={() => void recent.refetch()}
      refreshing={recent.isRefetching}
    />
  )
}

const SupplierRow = memo(function SupplierRow({
  supplier,
  onOpen,
}: {
  supplier: BakeryRecentSupplier
  onOpen: (id: string, name: string) => void
}) {
  const t = useTheme()
  return (
    <Pressable
      onPress={() => onOpen(supplier.id, supplier.name)}
      accessibilityRole="button"
      style={({ pressed }) => [
        styles.row,
        { backgroundColor: t.card, borderColor: t.border, opacity: pressed ? 0.8 : 1 },
      ]}
    >
      <View style={{ flex: 1, gap: 3 }}>
        <Text numberOfLines={1} style={{ color: t.text, fontSize: 15, fontWeight: '600' }}>
          {supplier.name}
        </Text>
        <Muted>
          ostatnio {date(supplier.lastCheckAt)} · weryfikacji: {supplier.checkCount}
        </Muted>
      </View>
      <ChevronRightIcon color={t.mutedText} size={18} />
    </Pressable>
  )
})

const styles = StyleSheet.create({
  row: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 10,
    minHeight: 56,
    borderRadius: 14,
    borderWidth: StyleSheet.hairlineWidth,
    paddingHorizontal: 14,
    paddingVertical: 12,
    marginBottom: 10,
  },
})
