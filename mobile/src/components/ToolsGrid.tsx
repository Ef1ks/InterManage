import { router, type Href } from 'expo-router'
import type { ReactNode } from 'react'
import { Pressable, StyleSheet, Text, useWindowDimensions, View } from 'react-native'

import {
  ArrowLeftRightIcon,
  BeefIcon,
  ChartIcon,
  CroissantIcon,
  ScaleIcon,
  SparklesIcon,
  StoreIcon,
  TagIcon,
  TruckIcon,
} from '@/components/icons'
import { useAuth } from '@/lib/auth'
import { useDeliveryOutbox } from '@/lib/deliveries'
import { useIncomingNotes } from '@/lib/transfer-notes'
import { tabOf, useEndingPromotions } from '@/lib/promotions'
import { useTheme } from '@/lib/theme'

type Tool = {
  href: Href
  /** Krótko, żeby zmieściło się pod ikoną w dwóch wierszach. */
  label: string
  /** Pełna nazwa dla czytnika ekranu, razem z tym, co czeka. */
  spoken?: string
  icon: (color: string, size: number) => ReactNode
  badge?: { count: number; urgent: boolean }
}

/**
 * Narzędzia na ekranie głównym: ikona z podpisem, cztery w rzędzie, tylko te, do których konto ma dostęp. Wcześniej
 * każde miało kartę na całą szerokość i zadania, grafik i wyniki zaczynały się dopiero pod nimi. Znaczek liczy to, co
 * czeka: promocje do zdjęcia i dostawy, których nie udało się wysłać.
 */
export function ToolsGrid() {
  const t = useTheme()
  const { fontScale } = useWindowDimensions()
  const tools = useTools()
  if (tools.length === 0) return null

  // Przy dużej czcionce podpisy potrzebują szerszych pól; jedno albo dwa narzędzia mają podpis obok ikony.
  const inline = tools.length <= 2
  const columns = inline ? tools.length : Math.min(tools.length, fontScale > 1.6 ? 2 : fontScale > 1.25 ? 3 : 4)

  return (
    <View style={[styles.grid, { backgroundColor: t.card, borderColor: t.border }]}>
      {tools.map((tool) => (
        <Pressable
          key={tool.label}
          onPress={() => router.push(tool.href)}
          accessibilityRole="link"
          accessibilityLabel={tool.spoken ?? tool.label}
          style={({ pressed }) => [
            styles.cell,
            { width: `${100 / columns}%` },
            inline && styles.cellInline,
            pressed && { backgroundColor: t.muted },
          ]}
        >
          <View>
            {tool.icon(t.chartNow, 26)}
            {tool.badge ? (
              <View
                style={[
                  styles.badge,
                  { borderColor: t.card, backgroundColor: tool.badge.urgent ? t.dangerBg : t.warnBg },
                ]}
              >
                <Text
                  maxFontSizeMultiplier={1.2}
                  style={[styles.badgeText, { color: tool.badge.urgent ? t.dangerText : t.warnText }]}
                >
                  {tool.badge.count > 99 ? '99+' : tool.badge.count}
                </Text>
              </View>
            ) : null}
          </View>
          <Text
            numberOfLines={2}
            style={[styles.label, inline && styles.labelInline, { color: t.text }]}
            textBreakStrategy="balanced"
          >
            {tool.label}
          </Text>
        </Pressable>
      ))}
    </View>
  )
}

function useTools(): Tool[] {
  const { me, store, canSeeArticles, canSeeReports, resultStores } = useAuth()
  const seesPromotions = store != null && canSeeArticles
  const ending = useEndingPromotions(seesPromotions ? store.id : undefined)
  const outbox = useDeliveryOutbox()
  const seesTransfers = store != null && !!me && (me.owner || !!me.permissions.DOCUMENTS)
  const transfers = useIncomingNotes(store?.id, seesTransfers)
  if (!me) return []

  const permissions = me.permissions
  const tools: Tool[] = []
  if (canSeeReports) {
    tools.push({ href: '/reports', label: 'Raporty', icon: (color, size) => <ChartIcon color={color} size={size} /> })
  }
  if (resultStores.length > 0) {
    tools.push({
      href: '/store-results',
      label: 'Wyniki sklepów',
      icon: (color, size) => <StoreIcon color={color} size={size} />,
    })
  }
  if (!store) return tools

  if (me.owner || permissions.ASSISTANT) {
    tools.push({
      href: '/assistant',
      label: 'Asystent AI',
      icon: (color, size) => <SparklesIcon color={color} size={size} />,
    })
  }
  if (canSeeArticles && store.testMode && (me.owner || permissions.DELIVERY_INTAKE)) {
    const failed = outbox.filter((entry) => entry.storeId === store.id && entry.state === 'failed').length
    tools.push({
      href: '/delivery-intake',
      label: 'Przyjęcie dostawy',
      spoken: failed ? `Przyjęcie dostawy, niewysłane: ${failed}` : undefined,
      icon: (color, size) => <TruckIcon color={color} size={size} />,
      badge: failed ? { count: failed, urgent: true } : undefined,
    })
  }
  if (seesTransfers) {
    const waiting = transfers.data?.waiting.length ?? 0
    tools.push({
      href: '/transfers',
      label: 'MM między sklepami',
      spoken: waiting ? `MM między sklepami, do przyjęcia: ${waiting}` : undefined,
      icon: (color, size) => <ArrowLeftRightIcon color={color} size={size} />,
      badge: waiting ? { count: waiting, urgent: false } : undefined,
    })
  }
  if (seesPromotions) {
    const today = ending.data?.today ?? ''
    let overdue = 0
    let endsToday = 0
    for (const item of ending.data?.items ?? []) {
      const tab = tabOf(item, today)
      if (tab === 'AFTER') overdue += 1
      else if (tab === 'TODAY') endsToday += 1
    }
    const waiting = overdue + endsToday
    tools.push({
      href: '/ending-promotions',
      label: 'Kończące się promocje',
      spoken: waiting
        ? `Kończące się promocje, po końcu: ${overdue}, kończy się dziś: ${endsToday}`
        : 'Kończące się promocje',
      icon: (color, size) => <TagIcon color={color} size={size} />,
      badge: waiting ? { count: waiting, urgent: overdue > 0 } : undefined,
    })
  }
  if (canSeeArticles && (me.owner || permissions.DATA_ENTRY === 'EDIT')) {
    tools.push({
      href: '/plu-card',
      label: 'Karta PLU ze zdjęcia',
      icon: (color, size) => <ScaleIcon color={color} size={size} />,
    })
  }
  if (me.owner || permissions.MEAT_PURCHASES) {
    tools.push({ href: '/meat', label: 'Zakup mięsa', icon: (color, size) => <BeefIcon color={color} size={size} /> })
  }
  if (me.owner || permissions.DATA_ENTRY) {
    tools.push({
      href: '/bakery',
      label: 'Weryfikacja piekarni',
      icon: (color, size) => <CroissantIcon color={color} size={size} />,
    })
  }
  return tools
}

const styles = StyleSheet.create({
  grid: {
    flexDirection: 'row',
    flexWrap: 'wrap',
    borderRadius: 14,
    borderWidth: StyleSheet.hairlineWidth,
    overflow: 'hidden',
    paddingVertical: 4,
  },
  cell: { alignItems: 'center', gap: 8, paddingHorizontal: 6, paddingTop: 14, paddingBottom: 12, minHeight: 88 },
  cellInline: {
    flexDirection: 'row',
    gap: 12,
    paddingHorizontal: 16,
    paddingTop: 10,
    paddingBottom: 10,
    minHeight: 56,
  },
  label: { fontSize: 12.5, lineHeight: 16, fontWeight: '600', textAlign: 'center' },
  labelInline: { flex: 1, fontSize: 15, lineHeight: 20, textAlign: 'left' },
  badge: {
    position: 'absolute',
    top: -8,
    left: 15,
    minWidth: 22,
    height: 22,
    borderRadius: 11,
    borderWidth: 2,
    paddingHorizontal: 4,
    alignItems: 'center',
    justifyContent: 'center',
  },
  badgeText: { fontSize: 11, fontWeight: '800', fontVariant: ['tabular-nums'] },
})
