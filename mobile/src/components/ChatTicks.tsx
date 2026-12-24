import { View } from 'react-native'

import { CheckCheckIcon, CheckIcon } from '@/components/icons'
import type { ChatColors } from '@/lib/chat-themes'
import type { ChatMessageStatus } from '@/lib/types'

const LABELS: Record<ChatMessageStatus, string> = {
  SENT: 'Wysłana',
  DELIVERED: 'Dostarczona',
  READ: 'Wyświetlona',
}

/** Ptaszki jak w WhatsAppie: wysłana, doszła do wszystkich (dwa szare), wyświetlili wszyscy (dwa niebieskie). */
export function ChatTicks({
  status,
  colors: c,
  size = 16,
  onPicture = false,
}: {
  status: ChatMessageStatus
  colors: ChatColors
  size?: number
  /** Na zdjęciu: jasne na ciemnym tle. */
  onPicture?: boolean
}) {
  const color = status === 'READ' ? (onPicture ? '#7dd3fc' : c.tick) : onPicture ? '#fff' : c.meta
  return (
    <View accessible accessibilityLabel={LABELS[status]}>
      {status === 'SENT' ? <CheckIcon color={color} size={size} /> : <CheckCheckIcon color={color} size={size} />}
    </View>
  )
}
