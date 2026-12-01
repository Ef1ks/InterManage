import { router } from 'expo-router'
import { Pressable, Text } from 'react-native'

import { ChevronDownIcon, StoreIcon } from '@/components/icons'
import { useAuth } from '@/lib/auth'
import { useTheme } from '@/lib/theme'

/**
 * Bieżący sklep w prawym rogu nagłówka: kapsuła tej samej wysokości co inicjały konta. Przy kilku sklepach dotknięcie
 * otwiera arkusz wyboru (`store-picker`).
 */
export function StoreSwitcher() {
  const t = useTheme()
  const { me, store } = useAuth()

  if (!me || !store) return null
  const several = me.stores.length > 1

  return (
    <Pressable
      onPress={() => router.push('/store-picker')}
      disabled={!several}
      hitSlop={8}
      accessibilityRole="button"
      accessibilityLabel={`Sklep ${store.number}${several ? ', zmień sklep' : ''}`}
      style={({ pressed }) => ({
        height: 34,
        flexDirection: 'row',
        alignItems: 'center',
        gap: 6,
        paddingLeft: 11,
        paddingRight: several ? 9 : 12,
        borderRadius: 17,
        backgroundColor: t.muted,
        opacity: pressed ? 0.7 : 1,
      })}
    >
      <StoreIcon size={15} color={t.mutedText} />
      <Text style={{ color: t.text, fontWeight: '700', fontSize: 15, fontVariant: ['tabular-nums'] }}>
        {store.number}
      </Text>
      {several ? <ChevronDownIcon size={15} color={t.mutedText} strokeWidth={2.4} /> : null}
    </Pressable>
  )
}
