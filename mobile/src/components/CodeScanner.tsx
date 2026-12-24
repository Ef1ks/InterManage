import { CameraView, useCameraPermissions, type BarcodeScanningResult } from 'expo-camera'
import * as Haptics from 'expo-haptics'
import { useRef, useState } from 'react'
import { Linking, Modal, Pressable, StyleSheet, Text, View } from 'react-native'
import { useSafeAreaInsets } from 'react-native-safe-area-context'

import { Button } from '@/components/ui'

// Jak na ekranie Skanuj: EAN-13/8, UPC i Code 128 z etykiet wewnętrznych.
const BARCODE_TYPES = ['ean13', 'ean8', 'upc_a', 'upc_e', 'code128'] as const
/** Aparat zgłasza kod kilka razy na sekundę: ten sam liczy się znowu dopiero po przerwie. */
const REPEAT_MS = 2_500

/**
 * Aparat na cały ekran do zbierania kodów; zostaje otwarty, aż osoba go zamknie. `onCode` zwraca napis do pokazania
 * („Dodano”, „Już jest na liście”).
 */
export function CodeScanner({
  visible,
  hint,
  doneTitle = 'Gotowe',
  onCode,
  onClose,
}: {
  visible: boolean
  hint: string
  doneTitle?: string
  onCode: (code: string) => string
  onClose: () => void
}) {
  return (
    <Modal
      visible={visible}
      animationType="slide"
      onRequestClose={onClose}
      statusBarTranslucent
      navigationBarTranslucent
    >
      {visible ? <Scanner hint={hint} doneTitle={doneTitle} onCode={onCode} onClose={onClose} /> : null}
    </Modal>
  )
}

function Scanner({
  hint,
  doneTitle,
  onCode,
  onClose,
}: {
  hint: string
  doneTitle: string
  onCode: (code: string) => string
  onClose: () => void
}) {
  const insets = useSafeAreaInsets()
  const [permission, requestPermission] = useCameraPermissions()
  const [torch, setTorch] = useState(false)
  const [last, setLast] = useState<{ code: string; result: string } | null>(null)
  const previous = useRef({ code: '', at: 0 })

  const onScanned = ({ data }: BarcodeScanningResult) => {
    const code = data.trim()
    const now = Date.now()
    const repeated = code === previous.current.code && now - previous.current.at < REPEAT_MS
    if (!code || repeated) {
      // Kod cały czas w kadrze przedłuża przerwę, więc sam się nie powtórzy.
      if (repeated) previous.current.at = now
      return
    }
    previous.current = { code, at: now }
    void Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success).catch(() => undefined)
    setLast({ code, result: onCode(code) })
  }

  return (
    <View style={[styles.screen, { paddingTop: insets.top }]}>
      {permission?.granted ? (
        <CameraView
          style={StyleSheet.absoluteFill}
          facing="back"
          enableTorch={torch}
          barcodeScannerSettings={{ barcodeTypes: [...BARCODE_TYPES] }}
          onBarcodeScanned={onScanned}
        />
      ) : null}
      <View pointerEvents="none" style={styles.frameWrap}>
        {permission?.granted ? <View style={styles.frame} /> : null}
        <Text style={styles.hint}>
          {permission && !permission.granted ? 'Aplikacja potrzebuje aparatu, żeby skanować kody.' : hint}
        </Text>
      </View>
      <View style={[styles.bottom, { paddingBottom: insets.bottom + 16 }]}>
        {last ? (
          <View style={styles.last} accessibilityLiveRegion="polite">
            <Text style={styles.lastCode}>{last.code}</Text>
            <Text style={styles.lastResult}>{last.result}</Text>
          </View>
        ) : null}
        {permission?.granted ? (
          <Pressable
            onPress={() => setTorch((value) => !value)}
            style={[styles.torch, torch ? styles.torchOn : null]}
            accessibilityRole="button"
            accessibilityLabel={torch ? 'Wyłącz latarkę' : 'Włącz latarkę'}
          >
            <Text style={{ color: torch ? '#000' : '#fff', fontWeight: '600' }}>
              {torch ? 'Latarka: wł.' : 'Latarka'}
            </Text>
          </Pressable>
        ) : permission ? (
          <Button
            title={permission.canAskAgain ? 'Zezwól na aparat' : 'Otwórz ustawienia'}
            onPress={() => void (permission.canAskAgain ? requestPermission() : Linking.openSettings())}
          />
        ) : null}
        <Button title={doneTitle} variant="secondary" onPress={onClose} />
      </View>
    </View>
  )
}

const styles = StyleSheet.create({
  screen: { flex: 1, backgroundColor: '#000' },
  frameWrap: { ...StyleSheet.absoluteFill, alignItems: 'center', justifyContent: 'center', gap: 16 },
  frame: { width: '78%', height: 150, borderWidth: 3, borderColor: '#fff', borderRadius: 16 },
  hint: {
    color: '#fff',
    fontSize: 15,
    fontWeight: '500',
    textAlign: 'center',
    paddingHorizontal: 32,
    textShadowColor: '#000',
    textShadowRadius: 6,
  },
  bottom: { position: 'absolute', left: 0, right: 0, bottom: 0, padding: 16, gap: 12 },
  last: { alignSelf: 'center', alignItems: 'center', gap: 2, borderRadius: 14, padding: 12, backgroundColor: '#fff' },
  lastCode: { color: '#1c1917', fontSize: 17, fontWeight: '700', fontVariant: ['tabular-nums'] },
  lastResult: { color: '#1c1917', fontSize: 14 },
  torch: {
    alignSelf: 'center',
    minHeight: 44,
    justifyContent: 'center',
    paddingHorizontal: 18,
    borderRadius: 999,
    backgroundColor: 'rgba(0,0,0,0.55)',
  },
  torchOn: { backgroundColor: '#fff' },
})
