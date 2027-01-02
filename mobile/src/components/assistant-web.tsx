import { Alert, Linking, Pressable, StyleSheet, Text, View } from 'react-native'
import { WebView } from 'react-native-webview'

import { AnswerText } from '@/components/assistant-answer'
import { Card, Muted } from '@/components/ui'
import type { AssistantWebResult } from '@/lib/assistant'
import { useTheme } from '@/lib/theme'

const open = (url: string) => {
  Linking.openURL(url).catch(() => Alert.alert('Nie udało się otworzyć przeglądarki'))
}

/**
 * Informacja z internetu, osobno od danych sklepu. Tekst, źródła i podpowiedzi Google stoją razem i bez zmian, bo tego
 * wymagają warunki Google; linki otwierają się w przeglądarce, nie w aplikacji.
 */
export function WebResultCard({ result }: { result: AssistantWebResult }) {
  const t = useTheme()
  return (
    <Card>
      <View style={{ gap: 2 }}>
        <Text style={[styles.title, { color: t.text }]}>Z internetu</Text>
        <Muted>{result.subject}</Muted>
      </View>
      <AnswerText text={result.text} />
      <View>
        <Muted>Źródła</Muted>
        {result.sources.map((source) => (
          <Pressable
            key={source.url}
            accessibilityRole="link"
            onPress={() => open(source.url)}
            style={({ pressed }) => [styles.source, pressed ? { opacity: 0.6 } : null]}
          >
            <Text numberOfLines={1} style={[styles.link, { color: t.text }]}>
              {source.title}
            </Text>
          </Pressable>
        ))}
      </View>
      {result.suggestions ? (
        <WebView
          accessibilityLabel="Podpowiedzi wyszukiwania Google"
          originWhitelist={['*']}
          source={{
            html: `<!doctype html><meta name="viewport" content="width=device-width,initial-scale=1"><style>body{margin:0}</style>${result.suggestions}`,
          }}
          javaScriptEnabled={false}
          domStorageEnabled={false}
          setSupportMultipleWindows={false}
          nestedScrollEnabled
          onShouldStartLoadWithRequest={({ url }) => {
            if (!/^https?:/.test(url)) return true
            open(url)
            return false
          }}
          style={styles.suggestions}
        />
      ) : null}
    </Card>
  )
}

const styles = StyleSheet.create({
  title: { fontSize: 16, fontWeight: '700' },
  source: { minHeight: 44, justifyContent: 'center' },
  link: { fontSize: 14, textDecorationLine: 'underline' },
  suggestions: { height: 64, backgroundColor: 'transparent' },
})
