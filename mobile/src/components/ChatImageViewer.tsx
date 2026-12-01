import { Modal, Pressable, ScrollView, StyleSheet, Text, useWindowDimensions, View } from 'react-native'
import { useSafeAreaInsets } from 'react-native-safe-area-context'
import { Image } from 'expo-image'

import { imageSource } from '@/lib/api'
import { chatImagePath } from '@/lib/chat'
import type { ChatAttachment } from '@/lib/types'

/** Zdjęcie na cały ekran z przybliżaniem palcami. */
export function ImageViewer({ attachment, onClose }: { attachment: ChatAttachment | null; onClose: () => void }) {
  const insets = useSafeAreaInsets()
  const { width, height } = useWindowDimensions()
  return (
    <Modal
      visible={attachment !== null}
      animationType="fade"
      onRequestClose={onClose}
      statusBarTranslucent
      supportedOrientations={['portrait', 'landscape']}
    >
      <View style={{ flex: 1, backgroundColor: '#000', paddingTop: insets.top, paddingBottom: insets.bottom }}>
        {attachment ? (
          <ScrollView
            maximumZoomScale={4}
            minimumZoomScale={1}
            centerContent
            contentContainerStyle={{ flexGrow: 1, justifyContent: 'center' }}
          >
            <Image
              source={imageSource(chatImagePath(attachment.id))}
              contentFit="contain"
              cachePolicy="memory-disk"
              accessibilityLabel={attachment.fileName}
              style={{ width, height: height - insets.top - insets.bottom - 64 }}
            />
          </ScrollView>
        ) : null}
        <View style={styles.viewerBar}>
          <Text style={styles.viewerCaption} numberOfLines={1}>
            {attachment?.fileName ?? ''}
          </Text>
          <Pressable
            onPress={onClose}
            accessibilityRole="button"
            accessibilityLabel="Zamknij"
            hitSlop={8}
            style={({ pressed }) => [styles.viewerClose, { opacity: pressed ? 0.7 : 1 }]}
          >
            <Text style={{ color: '#fff', fontWeight: '600' }}>Zamknij</Text>
          </Pressable>
        </View>
      </View>
    </Modal>
  )
}

const styles = StyleSheet.create({
  viewerBar: { height: 64, flexDirection: 'row', alignItems: 'center', gap: 12, paddingHorizontal: 16 },
  viewerCaption: { flex: 1, color: '#d6d3d1', fontSize: 13 },
  viewerClose: {
    paddingHorizontal: 14,
    paddingVertical: 8,
    borderRadius: 999,
    backgroundColor: 'rgba(255,255,255,0.18)',
  },
})
