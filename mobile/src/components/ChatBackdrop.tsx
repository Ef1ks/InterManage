import { memo } from 'react'
import { StyleSheet, View } from 'react-native'
import { SvgXml } from 'react-native-svg'

import { DOODLE_SHAPES, DOODLE_SIZE } from '@/lib/chat-doodle'

const doodle = (color: string) =>
  `<svg xmlns="http://www.w3.org/2000/svg" width="100%" height="100%"><defs><pattern id="doodle" width="${DOODLE_SIZE}" height="${DOODLE_SIZE}" patternUnits="userSpaceOnUse"><g fill="none" stroke="${color}" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round">${DOODLE_SHAPES}</g></pattern></defs><rect width="100%" height="100%" fill="url(#doodle)"/></svg>`

/** Tapeta rozmowy: kolor motywu i rysunki (jak w przeglądarce); „Gładki” jest bez rysunków. */
export const ChatBackdrop = memo(function ChatBackdrop({
  background,
  doodle: color,
}: {
  background: string
  doodle: string | null
}) {
  return (
    <View pointerEvents="none" style={[StyleSheet.absoluteFill, { backgroundColor: background }]}>
      {color ? <SvgXml xml={doodle(color)} width="100%" height="100%" /> : null}
    </View>
  )
})
