import type { ReactNode } from 'react'
import { Modal, Platform, Pressable, ScrollView, StyleSheet, Text, View } from 'react-native'
import { useSafeAreaInsets } from 'react-native-safe-area-context'

import { useTheme } from '@/lib/theme'

/*
 * Lista czynności wysuwana z dołu (menu rozmowy, wyciszenie na czas). Okno systemowe (`Alert`) mieści na Androidzie
 * tylko trzy przyciski, więc dłuższy wybór idzie tędy.
 */

export type SheetOption = {
  key?: string
  label: string
  detail?: string
  icon?: (color: string) => ReactNode
  danger?: boolean
  /** Czynność otwiera kolejne okno: iPhone pokaże je dopiero, gdy to zniknie. */
  opens?: boolean
  onPress: () => void
}

/** Uruchamia czynność po zamknięciu okna; na iPhonie następne okno czeka, aż poprzednie zniknie. */
export function runAfterClose(run: () => void, opens = false) {
  if (opens && Platform.OS === 'ios') setTimeout(run, 320)
  else run()
}

export function OptionSheet({
  visible,
  title,
  options,
  onClose,
}: {
  visible: boolean
  title?: string
  options: SheetOption[]
  onClose: () => void
}) {
  return (
    <SheetFrame visible={visible} onClose={onClose} title={title}>
      {options.map((option) => (
        <SheetItem
          key={option.key ?? option.label}
          {...option}
          onPress={() => {
            onClose()
            runAfterClose(option.onPress, option.opens)
          }}
        />
      ))}
    </SheetFrame>
  )
}

/** Karta u dołu ekranu z przyciemnionym tłem: dotknięcie tła albo „Wstecz” zamyka. */
export function SheetFrame({
  visible,
  title,
  header,
  onClose,
  children,
}: {
  visible: boolean
  title?: string
  header?: ReactNode
  onClose: () => void
  children: ReactNode
}) {
  const t = useTheme()
  const insets = useSafeAreaInsets()
  return (
    <Modal
      visible={visible}
      transparent
      animationType="fade"
      onRequestClose={onClose}
      statusBarTranslucent
      navigationBarTranslucent
    >
      <View style={styles.wrap}>
        <Pressable
          style={[StyleSheet.absoluteFill, styles.backdrop]}
          onPress={onClose}
          accessibilityRole="button"
          accessibilityLabel="Zamknij"
        />
        <View
          style={[
            styles.card,
            { backgroundColor: t.card, marginBottom: Math.max(insets.bottom, 12) + 4, marginTop: insets.top + 24 },
          ]}
        >
          {title ? (
            <Text numberOfLines={2} style={[styles.title, { color: t.mutedText }]}>
              {title}
            </Text>
          ) : null}
          {header}
          <ScrollView bounces={false} keyboardShouldPersistTaps="handled" style={{ flexShrink: 1 }}>
            {children}
          </ScrollView>
        </View>
      </View>
    </Modal>
  )
}

export function SheetItem({ label, detail, icon, danger, onPress }: SheetOption) {
  const t = useTheme()
  const color = danger ? t.danger : t.text
  return (
    <Pressable
      onPress={onPress}
      accessibilityRole="button"
      style={({ pressed }) => [styles.item, pressed ? { backgroundColor: t.muted } : null]}
    >
      <View style={{ width: 22, alignItems: 'center' }}>{icon?.(color)}</View>
      <View style={{ flex: 1 }}>
        <Text numberOfLines={1} style={{ color, fontSize: 16 }}>
          {label}
        </Text>
        {detail ? <Text style={{ color: t.mutedText, fontSize: 12.5, marginTop: 1 }}>{detail}</Text> : null}
      </View>
    </Pressable>
  )
}

const styles = StyleSheet.create({
  wrap: { flex: 1, justifyContent: 'flex-end', paddingHorizontal: 12 },
  backdrop: { backgroundColor: 'rgba(0,0,0,0.4)' },
  card: { borderRadius: 18, borderCurve: 'continuous', overflow: 'hidden', paddingVertical: 6, flexShrink: 1 },
  title: { fontSize: 13, lineHeight: 18, fontWeight: '600', paddingHorizontal: 18, paddingTop: 10, paddingBottom: 6 },
  item: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 14,
    paddingHorizontal: 18,
    minHeight: 48,
    paddingVertical: 8,
  },
})
