import { router, Stack, useLocalSearchParams } from 'expo-router'
import { ScrollView, StyleSheet, Text, View, Pressable } from 'react-native'

import { useDockInset } from '@/components/FloatingDock'
import { ChevronRightIcon } from '@/components/icons'
import { Badge, Button, ErrorText, Loading, Muted } from '@/components/ui'
import { ApiError } from '@/lib/api'
import { useAuth } from '@/lib/auth'
import { useStartBakeryCheck, useSupplierBons, useSupplierChecks } from '@/lib/bakery'
import { date, money } from '@/lib/format'
import { useTheme } from '@/lib/theme'

/** Dostawca: jego weryfikacje (od najnowszej) i bony z ostatnich dni, od których zaczyna się nową. */
export default function BakerySupplierScreen() {
  const t = useTheme()
  const { store } = useAuth()
  const dockInset = useDockInset()
  const { id, name } = useLocalSearchParams<{ id: string; name?: string }>()
  const storeId = store?.id ?? ''
  const checks = useSupplierChecks(storeId, id)
  const bons = useSupplierBons(storeId, id)
  const start = useStartBakeryCheck(storeId)

  const openCheck = (checkId: string) => router.push({ pathname: '/bakery/check', params: { id: checkId } })
  const begin = (documentId?: string) =>
    start.mutate({ supplierId: id, documentId }, { onSuccess: (check) => openCheck(check.id) })

  const freeBons = (bons.data ?? []).filter((bon) => bon.checkId === null).slice(0, 10)

  return (
    <ScrollView contentContainerStyle={{ padding: 20, gap: 12, paddingBottom: dockInset }}>
      <Stack.Screen options={{ title: name || 'Dostawca' }} />
      <Text style={[styles.section, { color: t.mutedText }]}>Weryfikacje</Text>
      {checks.isPending ? (
        <Loading />
      ) : checks.isError ? (
        <ErrorText>Nie udało się wczytać weryfikacji.</ErrorText>
      ) : checks.data.length === 0 ? (
        <Muted style={{ paddingHorizontal: 4 }}>Ten dostawca nie ma jeszcze weryfikacji.</Muted>
      ) : (
        checks.data.slice(0, 15).map((check) => (
          <Pressable
            key={check.id}
            onPress={() => openCheck(check.id)}
            accessibilityRole="button"
            style={({ pressed }) => [
              styles.row,
              { backgroundColor: t.card, borderColor: t.border, opacity: pressed ? 0.8 : 1 },
            ]}
          >
            <View style={{ flex: 1, gap: 3 }}>
              <Text numberOfLines={1} style={{ color: t.text, fontSize: 15, fontWeight: '600' }}>
                {check.bons.length > 0 ? `Bon ${check.bons.join(', ')}` : 'Bez bonu'}
              </Text>
              <Muted>
                {[
                  check.from &&
                    (check.from === check.to ? date(check.from) : `${date(check.from)} – ${date(check.to)}`),
                  `WZ wpisane ${check.filledWz} z ${check.wzCount}`,
                ]
                  .filter(Boolean)
                  .join(' · ')}
              </Muted>
              {check.invoices.length > 0 ? (
                <View style={{ flexDirection: 'row', flexWrap: 'wrap', gap: 6, marginTop: 2 }}>
                  <Badge tone="info">FV {check.invoices.join(', ')}</Badge>
                </View>
              ) : null}
            </View>
            <ChevronRightIcon color={t.mutedText} size={18} />
          </Pressable>
        ))
      )}

      <Text style={[styles.section, { color: t.mutedText, marginTop: 8 }]}>Nowa weryfikacja</Text>
      {bons.isPending ? (
        <Loading />
      ) : bons.isError ? (
        <ErrorText>Nie udało się wczytać bonów.</ErrorText>
      ) : (
        freeBons.map((bon) => (
          <View key={bon.id} style={[styles.row, { backgroundColor: t.card, borderColor: t.border }]}>
            <View style={{ flex: 1, gap: 3 }}>
              <Text numberOfLines={1} style={{ color: t.text, fontSize: 15, fontWeight: '600' }}>
                Bon {bon.bonNumber ?? bon.number}
              </Text>
              <Muted>
                {[
                  date(bon.documentDate),
                  bon.purchaseValue !== null && money(bon.purchaseValue),
                  bon.invoices.join(', '),
                ]
                  .filter(Boolean)
                  .join(' · ')}
              </Muted>
            </View>
            <Button
              title="Weryfikuj"
              variant="secondary"
              loading={start.isPending && start.variables?.documentId === bon.id}
              onPress={() => begin(bon.id)}
            />
          </View>
        ))
      )}
      <Button
        title="Weryfikacja bez bonu"
        variant="ghost"
        loading={start.isPending && start.variables?.documentId === undefined}
        onPress={() => begin()}
      />
      {start.isError ? (
        <ErrorText>
          {start.error instanceof ApiError ? start.error.message : 'Nie udało się zacząć weryfikacji.'}
        </ErrorText>
      ) : null}
    </ScrollView>
  )
}

const styles = StyleSheet.create({
  section: { fontSize: 13, fontWeight: '600', paddingHorizontal: 4 },
  row: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 10,
    minHeight: 56,
    borderRadius: 14,
    borderWidth: StyleSheet.hairlineWidth,
    paddingHorizontal: 14,
    paddingVertical: 12,
  },
})
