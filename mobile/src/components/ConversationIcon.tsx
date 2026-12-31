import { useState } from 'react'
import { Image, View } from 'react-native'

import { Avatar } from '@/components/Avatar'
import { StoreIcon, UsersIcon } from '@/components/icons'
import { imageSource } from '@/lib/api'
import type { Theme } from '@/lib/theme'
import type { ChatConversation } from '@/lib/types'

/** Zdjęcie drugiej osoby, logo grupy albo czatu sklepu, a bez logo (albo gdy się nie wczyta) ikona. */
export function ConversationIcon({
  conversation,
  title,
  size,
  theme: t,
}: {
  conversation: ChatConversation
  title: string
  size: number
  theme: Theme
}) {
  const [failed, setFailed] = useState<string | null>(null)
  if (conversation.kind === 'DIRECT') {
    return <Avatar name={conversation.peer?.name ?? title} size={size} url={conversation.peer?.avatarUrl} />
  }
  if (conversation.kind === 'SYSTEM') {
    return (
      <Image
        source={require('../../assets/icon.png')}
        accessibilityIgnoresInvertColors
        style={{ width: size, height: size, borderRadius: size / 2 }}
      />
    )
  }
  const logo = conversation.logoUrl
  if (logo && failed !== logo) {
    return (
      <Image
        source={imageSource(logo)}
        onError={() => setFailed(logo)}
        accessibilityIgnoresInvertColors
        style={{ width: size, height: size, borderRadius: size / 2, backgroundColor: t.muted }}
      />
    )
  }
  const store = conversation.kind === 'STORE'
  const icon = Math.round(size / 2)
  return (
    <View
      style={{
        width: size,
        height: size,
        borderRadius: size / 2,
        alignItems: 'center',
        justifyContent: 'center',
        backgroundColor: store ? t.infoBg : t.promoBg,
      }}
    >
      {store ? <StoreIcon color={t.infoText} size={icon} /> : <UsersIcon color={t.promoText} size={icon} />}
    </View>
  )
}
