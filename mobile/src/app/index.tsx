import { router } from 'expo-router'
import { useState } from 'react'
import { ActivityIndicator, Pressable, ScrollView, StyleSheet, Text, TextInput, View } from 'react-native'

import { KeyboardScreen } from '@/components/KeyboardScreen'
import {
  ArrowRightIcon,
  ChartIcon,
  ChevronRightIcon,
  FileIcon,
  InboxIcon,
  ScanIcon,
  SearchIcon,
  SparklesIcon,
  StoreIcon,
  TagIcon,
} from '@/components/icons'
import { useDockInset } from '@/components/FloatingDock'
import { MyScheduleCard } from '@/components/MyScheduleCard'
import { ProductChoices } from '@/components/ProductChoices'
import { StoreResultsCard } from '@/components/StoreResultsCard'
import { TasksCard } from '@/components/TasksCard'
import { TimeAnomaliesCard } from '@/components/TimeAnomaliesCard'
import { Card, ErrorText, Muted } from '@/components/ui'
import { ApiError } from '@/lib/api'
import { useAuth } from '@/lib/auth'
import { tabOf, useEndingPromotions } from '@/lib/promotions'
import { lookupArticle } from '@/lib/queries'
import { useTheme } from '@/lib/theme'
import type { ProductListItem } from '@/lib/types'

/**
 * Ekran główny: wyszukanie artykułu (skaner jest w pływającym pasku), pod spodem mój grafik, a u właściciela wyniki sklepu.
 * Konto jest w panelu konta.
 */
export default function HomeScreen() {
  const t = useTheme()
  const { me, store, canSeeArticles, canSeeReports, resultStores } = useAuth()
  const [code, setCode] = useState('')
  const [busy, setBusy] = useState(false)
  const [message, setMessage] = useState<string | null>(null)
  const [choices, setChoices] = useState<ProductListItem[] | null>(null)
  const [focused, setFocused] = useState(false)
  const dockInset = useDockInset()

  if (!me) return null

  const search = async () => {
    const wanted = code.trim()
    if (!wanted || !store || busy) return
    setBusy(true)
    setMessage(null)
    setChoices(null)
    try {
      const result = await lookupArticle(store.id, wanted)
      if (result.kind === 'found') {
        setCode('')
        router.push({ pathname: '/article/[itm8]', params: { itm8: result.itm8 } })
      } else if (result.kind === 'several') {
        setChoices(result.items)
      } else {
        setMessage(`Nie znaleziono artykułu „${wanted}”.`)
      }
    } catch (e) {
      setMessage(e instanceof ApiError ? e.message : 'Nie udało się wyszukać artykułu.')
    } finally {
      setBusy(false)
    }
  }

  if (!canSeeArticles) {
    return (
      <ScrollView contentContainerStyle={{ padding: 20, gap: 20, paddingBottom: dockInset }}>
        <ReportShortcuts reports={canSeeReports} results={resultStores.length > 0} />
        {store && (me.owner || me.permissions.ASSISTANT) ? <AssistantShortcut /> : null}
        {store && (me.owner || me.permissions.MEAT_PURCHASES) ? <MeatShortcut /> : null}
        {store && (me.owner || me.permissions.DATA_ENTRY) ? <BakeryShortcut /> : null}
        {store ? <TasksCard storeId={store.id} /> : null}
        <TimeAnomaliesCard />
        <MyScheduleCard storeNumber={store?.number} />
        <Card>
          <Text style={{ color: t.text, fontSize: 17, fontWeight: '700' }}>Brak dostępu do artykułów</Text>
          <Muted style={{ fontSize: 15, lineHeight: 21 }}>
            Twoja rola nie ma dostępu do Magazynu ani raportów sprzedaży. Poproś właściciela o uprawnienie.
          </Muted>
        </Card>
      </ScrollView>
    )
  }

  const canSearch = code.trim().length > 0

  return (
    <KeyboardScreen>
      <ScrollView
        contentContainerStyle={{ padding: 20, gap: 28, paddingBottom: dockInset }}
        keyboardShouldPersistTaps="handled"
      >
        <View style={{ gap: 10 }}>
          <Text style={{ color: t.mutedText, fontSize: 13, fontWeight: '600', paddingHorizontal: 4 }}>
            Wyszukaj artykuł
          </Text>
          <View style={[styles.search, { backgroundColor: t.card, borderColor: focused ? t.text : t.border }]}>
            <SearchIcon color={t.mutedText} size={20} />
            <TextInput
              value={code}
              onChangeText={(value) => {
                setCode(value)
                setMessage(null)
              }}
              onFocus={() => setFocused(true)}
              onBlur={() => setFocused(false)}
              placeholder="EAN, ITM8 albo nazwa"
              placeholderTextColor={t.mutedText}
              autoCapitalize="characters"
              autoCorrect={false}
              returnKeyType="search"
              onSubmitEditing={search}
              accessibilityLabel="Wyszukaj artykuł po EAN, ITM8 albo nazwie"
              style={{ flex: 1, color: t.text, fontSize: 16, paddingVertical: 0 }}
            />
            <Pressable
              onPress={search}
              disabled={!canSearch || busy}
              accessibilityRole="button"
              accessibilityLabel="Szukaj"
              hitSlop={6}
              style={({ pressed }) => [
                styles.searchButton,
                { backgroundColor: canSearch ? t.primary : t.muted, opacity: pressed ? 0.8 : 1 },
              ]}
            >
              {busy ? (
                <ActivityIndicator color={t.primaryText} size="small" />
              ) : (
                <ArrowRightIcon color={canSearch ? t.primaryText : t.mutedText} size={18} />
              )}
            </Pressable>
          </View>
          {message ? <ErrorText>{message}</ErrorText> : null}
        </View>

        {choices ? (
          <View style={{ gap: 10 }}>
            <Muted style={{ paddingHorizontal: 4 }}>Pasuje kilka artykułów, wybierz właściwy:</Muted>
            <ProductChoices
              items={choices}
              onPick={(itm8) => router.push({ pathname: '/article/[itm8]', params: { itm8 } })}
            />
          </View>
        ) : null}

        <ReportShortcuts reports={canSeeReports} results={resultStores.length > 0} />
        {store && (me.owner || me.permissions.ASSISTANT) ? <AssistantShortcut /> : null}
        {store && (me.owner || me.permissions.MEAT_PURCHASES) ? <MeatShortcut /> : null}
        {store && (me.owner || me.permissions.DATA_ENTRY) ? <BakeryShortcut /> : null}
        {store ? <EndingPromotionsShortcut storeId={store.id} /> : null}
        {store && (me.owner || me.permissions.DATA_ENTRY === 'EDIT') ? <PluCardShortcut /> : null}
        {store?.testMode && (me.owner || me.permissions.DELIVERY_INTAKE) ? <DeliveryShortcut /> : null}
        {store ? <TasksCard storeId={store.id} /> : null}
        <TimeAnomaliesCard />
        <MyScheduleCard storeNumber={store?.number} />
        {/* Na razie tylko właściciel; dostęp dla innych ról ustalimy później. */}
        {store && (me.owner || me.permissions.DASHBOARD) ? (
          <StoreResultsCard storeId={store.id} storeNumber={store.number} />
        ) : null}
      </ScrollView>
    </KeyboardScreen>
  )
}

/** Kończące się promocje: ile artykułów czeka na zdjęcie oznaczeń (po końcu i z ostatnim dniem dziś). */
function EndingPromotionsShortcut({ storeId }: { storeId: string }) {
  const t = useTheme()
  const ending = useEndingPromotions(storeId)
  const today = ending.data?.today ?? ''
  let overdue = 0
  let endsToday = 0
  for (const item of ending.data?.items ?? []) {
    const tab = tabOf(item, today)
    if (tab === 'AFTER') overdue += 1
    else if (tab === 'TODAY') endsToday += 1
  }
  const hint = ending.data
    ? overdue + endsToday === 0
      ? 'Wszystko zdjęte'
      : [overdue ? `${overdue} po końcu` : null, endsToday ? `${endsToday} kończy się dziś` : null]
          .filter(Boolean)
          .join(' · ')
    : null
  return (
    <Pressable
      onPress={() => router.push('/ending-promotions')}
      accessibilityRole="link"
      style={({ pressed }) => [
        styles.shortcut,
        { flex: 0, backgroundColor: t.card, borderColor: t.border, opacity: pressed ? 0.8 : 1 },
        pressed && { transform: [{ scale: 0.98 }] },
      ]}
    >
      <TagIcon color={overdue ? t.dangerText : t.chartNow} size={22} />
      <View style={{ flex: 1, gap: 1, paddingVertical: 8 }}>
        <Text style={{ color: t.text, fontSize: 15, fontWeight: '600' }}>Kończące się promocje</Text>
        {hint ? <Muted style={overdue ? { color: t.dangerText } : undefined}>{hint}</Muted> : null}
      </View>
      <ChevronRightIcon color={t.mutedText} size={18} />
    </Pressable>
  )
}

/** Karta PLU ze zdjęcia etykiety (edycja Wprowadzania danych). */
function PluCardShortcut() {
  const t = useTheme()
  return (
    <Pressable
      onPress={() => router.push('/plu-card')}
      accessibilityRole="link"
      style={({ pressed }) => [
        styles.shortcut,
        { flex: 0, backgroundColor: t.card, borderColor: t.border, opacity: pressed ? 0.8 : 1 },
        pressed && { transform: [{ scale: 0.98 }] },
      ]}
    >
      <ScanIcon color={t.chartNow} size={22} />
      <View style={{ flex: 1, gap: 1, paddingVertical: 8 }}>
        <Text style={{ color: t.text, fontSize: 15, fontWeight: '600' }}>Karta PLU ze zdjęcia</Text>
        <Muted>Skład, producent i przechowywanie z etykiety</Muted>
      </View>
      <ChevronRightIcon color={t.mutedText} size={18} />
    </Pressable>
  )
}

/** Asystent AI (uprawnienie Asystent AI). */
function AssistantShortcut() {
  const t = useTheme()
  return (
    <Pressable
      onPress={() => router.push('/assistant')}
      accessibilityRole="link"
      style={({ pressed }) => [
        styles.shortcut,
        { flex: 0, backgroundColor: t.card, borderColor: t.border, opacity: pressed ? 0.8 : 1 },
        pressed && { transform: [{ scale: 0.98 }] },
      ]}
    >
      <SparklesIcon color={t.chartNow} size={22} />
      <View style={{ flex: 1, gap: 1, paddingVertical: 8 }}>
        <Text style={{ color: t.text, fontSize: 15, fontWeight: '600' }}>Asystent AI</Text>
        <Muted>Sprzedaż, zakupy i towar po zdjęciu</Muted>
      </View>
      <ChevronRightIcon color={t.mutedText} size={18} />
    </Pressable>
  )
}

/** Zakup mięsa: zdjęcie WZ zakładu i porównanie cen. */
function MeatShortcut() {
  const t = useTheme()
  return (
    <Pressable
      onPress={() => router.push('/meat')}
      accessibilityRole="link"
      style={({ pressed }) => [
        styles.shortcut,
        { flex: 0, backgroundColor: t.card, borderColor: t.border, opacity: pressed ? 0.8 : 1 },
        pressed && { transform: [{ scale: 0.98 }] },
      ]}
    >
      <FileIcon color={t.chartNow} size={22} />
      <View style={{ flex: 1, gap: 1, paddingVertical: 8 }}>
        <Text style={{ color: t.text, fontSize: 15, fontWeight: '600' }}>Zakup mięsa</Text>
        <Muted>Zdjęcie WZ i porównanie cen</Muted>
      </View>
      <ChevronRightIcon color={t.mutedText} size={18} />
    </Pressable>
  )
}

/** Weryfikacja piekarni: zdjęcia WZ dostawcy, ilości odczytuje AI. */
function BakeryShortcut() {
  const t = useTheme()
  return (
    <Pressable
      onPress={() => router.push('/bakery')}
      accessibilityRole="link"
      style={({ pressed }) => [
        styles.shortcut,
        { flex: 0, backgroundColor: t.card, borderColor: t.border, opacity: pressed ? 0.8 : 1 },
        pressed && { transform: [{ scale: 0.98 }] },
      ]}
    >
      <FileIcon color={t.chartNow} size={22} />
      <View style={{ flex: 1, gap: 1, paddingVertical: 8 }}>
        <Text style={{ color: t.text, fontSize: 15, fontWeight: '600' }}>Weryfikacja piekarni</Text>
        <Muted>Zdjęcia WZ, ilości i zwroty odczytuje AI</Muted>
      </View>
      <ChevronRightIcon color={t.mutedText} size={18} />
    </Pressable>
  )
}

/** Przyjęcie dostawy z telefonu (sklep w trybie testowym, Przyjęcie dostaw). */
function DeliveryShortcut() {
  const t = useTheme()
  return (
    <Pressable
      onPress={() => router.push('/delivery-intake')}
      accessibilityRole="link"
      style={({ pressed }) => [
        styles.shortcut,
        { flex: 0, backgroundColor: t.card, borderColor: t.border, opacity: pressed ? 0.8 : 1 },
        pressed && { transform: [{ scale: 0.98 }] },
      ]}
    >
      <InboxIcon color={t.chartNow} size={22} />
      <View style={{ flex: 1, gap: 1, paddingVertical: 8 }}>
        <Text style={{ color: t.text, fontSize: 15, fontWeight: '600' }}>Przyjęcie dostawy</Text>
        <Muted>Zdjęcie dokumentu i palety, rozbieżności, temperatura</Muted>
      </View>
      <ChevronRightIcon color={t.mutedText} size={18} />
    </Pressable>
  )
}

/** Skróty do raportów i wyników sklepów pod wyszukiwarką; bez uprawnień ich nie ma. */
function ReportShortcuts({ reports, results }: { reports: boolean; results: boolean }) {
  const t = useTheme()
  if (!reports && !results) return null
  const tile = (label: string, icon: React.ReactNode, href: '/reports' | '/store-results') => (
    <Pressable
      key={href}
      onPress={() => router.push(href)}
      accessibilityRole="link"
      style={({ pressed }) => [
        styles.shortcut,
        { backgroundColor: t.card, borderColor: t.border, opacity: pressed ? 0.8 : 1 },
        pressed && { transform: [{ scale: 0.98 }] },
      ]}
    >
      {icon}
      <Text style={{ color: t.text, fontSize: 15, fontWeight: '600' }}>{label}</Text>
    </Pressable>
  )
  return (
    <View style={{ flexDirection: 'row', gap: 10 }}>
      {reports ? tile('Raporty', <ChartIcon color={t.chartNow} size={22} />, '/reports') : null}
      {results ? tile('Wyniki sklepów', <StoreIcon color={t.chartNow} size={22} />, '/store-results') : null}
    </View>
  )
}

const styles = StyleSheet.create({
  shortcut: {
    flex: 1,
    flexDirection: 'row',
    alignItems: 'center',
    gap: 10,
    minHeight: 56,
    borderRadius: 14,
    borderWidth: StyleSheet.hairlineWidth,
    paddingHorizontal: 14,
  },
  search: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 10,
    minHeight: 54,
    borderRadius: 14,
    borderWidth: 1,
    paddingLeft: 14,
    paddingRight: 7,
  },
  searchButton: { width: 40, height: 40, borderRadius: 10, alignItems: 'center', justifyContent: 'center' },
})
