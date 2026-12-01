import * as Haptics from 'expo-haptics'
import { router } from 'expo-router'
import { Pressable, ScrollView, Text, View } from 'react-native'
import { useSafeAreaInsets } from 'react-native-safe-area-context'

import { CheckIcon } from '@/components/icons'
import { useAuth } from '@/lib/auth'
import { useTheme } from '@/lib/theme'

/** Arkusz wyboru sklepu z nagłówka ekranu głównego: numer w kafelku, nazwa, zaznaczony bieżący. */
export default function StorePickerScreen() {
  const t = useTheme()
  const insets = useSafeAreaInsets()
  const { me, store, selectStore } = useAuth()

  if (!me) return null

  const choose = (id: string) => {
    if (id !== store?.id) {
      void Haptics.selectionAsync().catch(() => undefined)
      selectStore(id)
    }
    router.back()
  }

  return (
    <ScrollView
      style={{ backgroundColor: t.background }}
      contentContainerStyle={{ padding: 20, paddingTop: 28, paddingBottom: insets.bottom + 20, gap: 14 }}
    >
      <Text style={{ color: t.text, fontSize: 20, fontWeight: '700' }}>Wybierz sklep</Text>
      <View style={{ borderRadius: 16, backgroundColor: t.card, overflow: 'hidden' }}>
        {me.stores.map((item, index) => {
          const active = item.id === store?.id
          return (
            <Pressable
              key={item.id}
              onPress={() => choose(item.id)}
              accessibilityRole="button"
              accessibilityState={{ selected: active }}
              accessibilityLabel={`Sklep ${item.number}, ${item.name}`}
              style={({ pressed }) => ({
                flexDirection: 'row',
                alignItems: 'center',
                gap: 14,
                paddingHorizontal: 14,
                paddingVertical: 12,
                borderTopWidth: index === 0 ? 0 : 1,
                borderTopColor: t.border,
                backgroundColor: pressed ? t.muted : 'transparent',
              })}
            >
              <View
                style={{
                  minWidth: 64,
                  height: 40,
                  paddingHorizontal: 8,
                  borderRadius: 10,
                  alignItems: 'center',
                  justifyContent: 'center',
                  backgroundColor: active ? t.primary : t.muted,
                }}
              >
                <Text
                  style={{
                    color: active ? t.primaryText : t.text,
                    fontWeight: '700',
                    fontSize: 15,
                    fontVariant: ['tabular-nums'],
                  }}
                >
                  {item.number}
                </Text>
              </View>
              <Text
                style={{ flex: 1, color: t.text, fontSize: 16, fontWeight: active ? '600' : '400' }}
                numberOfLines={2}
              >
                {item.name}
              </Text>
              {active ? <CheckIcon size={20} color={t.text} strokeWidth={2.5} /> : null}
            </Pressable>
          )
        })}
      </View>
    </ScrollView>
  )
}
