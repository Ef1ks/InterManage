import { Image, type ImageSource } from 'expo-image'
import { Modal, Pressable, ScrollView, StyleSheet, Text, useWindowDimensions, View } from 'react-native'
import { useSafeAreaInsets } from 'react-native-safe-area-context'

/** Zdjęcie na cały ekran z przybliżaniem palcami; `source` pusty = zamknięte. */
export function PhotoViewer({
  source,
  title,
  onClose,
}: {
  source: ImageSource | null
  title: string
  onClose: () => void
}) {
  const insets = useSafeAreaInsets()
  const { width, height } = useWindowDimensions()
  return (
    <Modal
      visible={source !== null}
      animationType="fade"
      onRequestClose={onClose}
      statusBarTranslucent
      supportedOrientations={['portrait', 'landscape']}
    >
      <View style={{ flex: 1, backgroundColor: '#000', paddingTop: insets.top, paddingBottom: insets.bottom }}>
        {source ? (
          <ScrollView
            maximumZoomScale={4}
            minimumZoomScale={1}
            centerContent
            contentContainerStyle={{ flexGrow: 1, justifyContent: 'center' }}
          >
            <Image
              source={source}
              contentFit="contain"
              cachePolicy="memory-disk"
              accessibilityLabel={title}
              style={{ width, height: height - insets.top - insets.bottom - 64 }}
            />
          </ScrollView>
        ) : null}
        <View style={styles.bar}>
          <Text style={styles.caption} numberOfLines={1}>
            {title}
          </Text>
          <Pressable
            onPress={onClose}
            accessibilityRole="button"
            accessibilityLabel="Zamknij"
            hitSlop={8}
            style={({ pressed }) => [styles.close, { opacity: pressed ? 0.7 : 1 }]}
          >
            <Text style={{ color: '#fff', fontWeight: '600' }}>Zamknij</Text>
          </Pressable>
        </View>
      </View>
    </Modal>
  )
}

const styles = StyleSheet.create({
  bar: { height: 64, flexDirection: 'row', alignItems: 'center', gap: 12, paddingHorizontal: 16 },
  caption: { flex: 1, color: '#d6d3d1', fontSize: 13 },
  close: {
    paddingHorizontal: 14,
    paddingVertical: 8,
    borderRadius: 999,
    backgroundColor: 'rgba(255,255,255,0.18)',
  },
})
