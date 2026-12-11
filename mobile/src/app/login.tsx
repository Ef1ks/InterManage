import { useRef, useState } from 'react'
import { Pressable, ScrollView, Text, useWindowDimensions, View, type TextInputInstance } from 'react-native'
import { SafeAreaView } from 'react-native-safe-area-context'

import { KeyboardScreen } from '@/components/KeyboardScreen'
import { Logo } from '@/components/Logo'
import { Button, ErrorText, Field } from '@/components/ui'
import { ApiError, currentServer, normalizeServer, serverPresets, setServer } from '@/lib/api'
import { useAuth } from '@/lib/auth'
import { useTheme } from '@/lib/theme'
import type { TwoFactorChallenge } from '@/lib/types'

export default function LoginScreen() {
  const t = useTheme()
  const { width } = useWindowDimensions()
  const { login, verifyTwoFactor, resendTwoFactor } = useAuth()
  // Konto z weryfikacją dwuetapową: po haśle kod z aplikacji albo z maila.
  const [challenge, setChallenge] = useState<TwoFactorChallenge | null>(null)
  const [code, setCode] = useState('')
  const [username, setUsername] = useState('')
  const [password, setPassword] = useState('')
  const [server, setServerText] = useState(currentServer)
  const [showServer, setShowServer] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const [busy, setBusy] = useState(false)
  const passwordRef = useRef<TextInputInstance>(null)

  const submit = async () => {
    if (!username.trim() || !password) {
      setError('Podaj login lub e-mail i hasło.')
      return
    }
    setBusy(true)
    setError(null)
    try {
      setServer(server)
      const step = await login(username.trim(), password)
      if (step) {
        setChallenge(step)
        setCode('')
      }
    } catch (e) {
      setError(e instanceof ApiError ? e.message : 'Nie udało się zalogować.')
    } finally {
      setBusy(false)
    }
  }

  const submitCode = async (value: string) => {
    if (!challenge || busy) return
    const digits = value.replace(/\D/g, '')
    if (digits.length !== 6) {
      setError('Kod ma 6 cyfr.')
      return
    }
    setBusy(true)
    setError(null)
    try {
      await verifyTwoFactor(challenge.challenge, digits)
    } catch (e) {
      setError(e instanceof ApiError ? e.message : 'Nie udało się zalogować.')
    } finally {
      setBusy(false)
    }
  }

  const changeCode = (value: string) => {
    const digits = value.replace(/\D/g, '').slice(0, 6)
    setCode(digits)
    if (digits.length === 6) void submitCode(digits)
  }

  const resend = async () => {
    if (!challenge) return
    setError(null)
    try {
      setChallenge(await resendTwoFactor(challenge.challenge))
      setCode('')
    } catch (e) {
      setError(e instanceof ApiError ? e.message : 'Nie udało się wysłać kodu.')
    }
  }

  if (challenge) {
    const email = challenge.method === 'EMAIL'
    return (
      <SafeAreaView style={{ flex: 1, backgroundColor: t.background }}>
        <KeyboardScreen>
          <ScrollView contentContainerStyle={{ flexGrow: 1, justifyContent: 'center', padding: 24, gap: 28 }}>
            <View style={{ gap: 10 }}>
              <Text style={{ color: t.text, fontSize: 24, fontWeight: '700' }}>Potwierdź logowanie</Text>
              <Text style={{ color: t.mutedText, fontSize: 15 }}>
                {email
                  ? `Wysłaliśmy kod na adres ${challenge.destination ?? 'konta'}. Sprawdź pocztę (także folder Spam).`
                  : 'Otwórz aplikację uwierzytelniającą i wpisz kod, który pokazuje dla retilo.'}
              </Text>
            </View>
            <View style={{ gap: 16 }}>
              <Field
                label={email ? 'Kod z maila' : 'Kod z aplikacji'}
                value={code}
                onChangeText={changeCode}
                keyboardType="number-pad"
                autoComplete="one-time-code"
                textContentType="oneTimeCode"
                maxLength={6}
                autoFocus
                returnKeyType="go"
                onSubmitEditing={() => submitCode(code)}
              />
              {error ? <ErrorText>{error}</ErrorText> : null}
              <Button title="Zaloguj" onPress={() => submitCode(code)} loading={busy} />
              {email ? (
                <Pressable onPress={resend} hitSlop={8} accessibilityRole="button">
                  <Text style={{ color: t.text, fontSize: 14, fontWeight: '600', textAlign: 'center' }}>
                    Wyślij kod ponownie
                  </Text>
                </Pressable>
              ) : null}
              <Pressable
                onPress={() => {
                  setChallenge(null)
                  setError(null)
                }}
                hitSlop={8}
                accessibilityRole="button"
              >
                <Text style={{ color: t.mutedText, fontSize: 13, textAlign: 'center' }}>Wróć do hasła</Text>
              </Pressable>
            </View>
          </ScrollView>
        </KeyboardScreen>
      </SafeAreaView>
    )
  }

  return (
    <SafeAreaView style={{ flex: 1, backgroundColor: t.background }}>
      <KeyboardScreen>
        <ScrollView contentContainerStyle={{ flexGrow: 1, justifyContent: 'center', padding: 24, gap: 28 }}>
          <View style={{ gap: 14 }}>
            <Logo variant="text" width={Math.min(width - 48, 220)} />
            <Text style={{ color: t.mutedText, fontSize: 15 }}>Zaloguj się tym samym kontem co w przeglądarce.</Text>
          </View>

          <View style={{ gap: 16 }}>
            <Field
              label="Login lub e-mail"
              value={username}
              onChangeText={setUsername}
              autoCapitalize="none"
              autoCorrect={false}
              autoComplete="username"
              textContentType="username"
              returnKeyType="next"
              onSubmitEditing={() => passwordRef.current?.focus()}
            />
            <Field
              ref={passwordRef}
              label="Hasło"
              value={password}
              onChangeText={setPassword}
              secureTextEntry
              autoComplete="current-password"
              textContentType="password"
              returnKeyType="go"
              onSubmitEditing={submit}
            />
            {showServer && (
              <View style={{ gap: 10 }}>
                <Field
                  label="Adres serwera"
                  value={server}
                  onChangeText={setServerText}
                  autoCapitalize="none"
                  autoCorrect={false}
                  keyboardType="url"
                />
                <View style={{ flexDirection: 'row', flexWrap: 'wrap', gap: 8 }}>
                  {serverPresets().map((preset) => {
                    const active = normalizeServer(server) === preset.url
                    return (
                      <Pressable
                        key={preset.url}
                        onPress={() => setServerText(preset.url)}
                        accessibilityRole="button"
                        accessibilityLabel={`${preset.label}: ${preset.url}`}
                        style={{
                          paddingHorizontal: 12,
                          paddingVertical: 7,
                          borderRadius: 999,
                          borderWidth: 1,
                          borderColor: active ? t.text : t.border,
                          backgroundColor: active ? t.text : 'transparent',
                        }}
                      >
                        <Text style={{ color: active ? t.background : t.text, fontSize: 13, fontWeight: '600' }}>
                          {preset.label}
                        </Text>
                      </Pressable>
                    )
                  })}
                </View>
              </View>
            )}
            {error && <ErrorText>{error}</ErrorText>}
            <Button title="Zaloguj" onPress={submit} loading={busy} />
            <Pressable onPress={() => setShowServer((value) => !value)} hitSlop={8}>
              <Text style={{ color: t.mutedText, fontSize: 13, textAlign: 'center' }}>
                {showServer ? 'Ukryj adres serwera' : `Serwer: ${server}`}
              </Text>
            </Pressable>
          </View>
        </ScrollView>
      </KeyboardScreen>
    </SafeAreaView>
  )
}
