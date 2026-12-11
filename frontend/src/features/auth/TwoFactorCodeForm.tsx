import { useState } from 'react'
import { ArrowLeftIcon, MailIcon, SmartphoneIcon } from 'lucide-react'
import { toast } from 'sonner'

import { Form, FormActions, TextField } from '@/components/form'
import { Button } from '@/components/ui/button'
import { useResendTwoFactorCode } from '@/features/auth/api'
import { ApiError } from '@/lib/api'
import type { TwoFactorChallenge } from '@/lib/types'

type Props = {
  challenge: TwoFactorChallenge
  /** Wysyła kod; po błędzie formularz zostaje, po sukcesie rodzic przechodzi dalej. */
  onSubmit: (code: string) => void
  pending: boolean
  error: unknown
  /** Wraca do loginu i hasła (np. inne konto albo krok wygasł). */
  onBack: () => void
  /** Nowy krok po „Wyślij kod ponownie” (kody na e-mail). */
  onChallengeChange: (challenge: TwoFactorChallenge) => void
  submitLabel?: string
}

/**
 * Drugi krok logowania: kod z aplikacji uwierzytelniającej albo z maila. Sześć cyfr wysyła się samo (jak PIN przy
 * przełączaniu kont), żeby na telefonie nie trzeba było szukać przycisku.
 */
export function TwoFactorCodeForm({
  challenge,
  onSubmit,
  pending,
  error,
  onBack,
  onChallengeChange,
  submitLabel = 'Zaloguj się',
}: Props) {
  const [code, setCode] = useState('')
  const [sentCode, setSentCode] = useState<string | null>(null)
  const resend = useResendTwoFactorCode()
  const email = challenge.method === 'EMAIL'

  const send = (value: string) => {
    const digits = value.replace(/\D/g, '')
    if (digits.length !== 6) return
    setSentCode(digits)
    onSubmit(digits)
  }

  const change = (value: string) => {
    const digits = value.replace(/\D/g, '').slice(0, 6)
    setCode(digits)
    // Ten sam błędny kod drugi raz nie idzie sam (zostaje przycisk).
    if (digits.length === 6 && !pending && digits !== sentCode) send(digits)
  }

  const resendCode = () =>
    resend.mutate(challenge.challenge, {
      onSuccess: (next) => {
        onChallengeChange(next)
        setCode('')
        setSentCode(null)
        toast.success('Wysłano nowy kod', { description: `Na adres ${next.destination ?? 'konta'}.` })
      },
      onError: (failure) => toast.error(failure instanceof ApiError ? failure.message : 'Nie udało się wysłać kodu'),
    })

  const message = error ? (error instanceof ApiError ? error.message : 'Nie udało się połączyć z serwerem.') : null
  const Icon = email ? MailIcon : SmartphoneIcon

  return (
    <Form
      onSubmit={(event) => {
        event.preventDefault()
        send(code)
      }}
      error={message}
    >
      <div className="flex items-start gap-3 rounded-xl bg-muted/60 p-3 text-sm">
        <Icon className="mt-0.5 size-5 shrink-0 text-muted-foreground" aria-hidden />
        <p className="text-pretty">
          {email ? (
            <>
              Wysłaliśmy kod na adres <span className="font-medium">{challenge.destination}</span>. Sprawdź pocztę
              (także folder Spam).
            </>
          ) : (
            'Otwórz aplikację uwierzytelniającą na telefonie i wpisz kod, który pokazuje dla retilo.'
          )}
        </p>
      </div>
      <TextField
        label={email ? 'Kod z maila' : 'Kod z aplikacji'}
        inputMode="numeric"
        autoComplete="one-time-code"
        autoFocus
        maxLength={6}
        className="[&_input]:text-lg [&_input]:tracking-[0.3em] [&_input]:tabular-nums"
        value={code}
        onChange={(event) => change(event.target.value)}
      />
      <Button type="submit" size="xl" loading={pending} disabled={code.length !== 6} className="mt-1 w-full">
        {submitLabel}
      </Button>
      <FormActions className="justify-between">
        <Button type="button" variant="ghost" onClick={onBack}>
          <ArrowLeftIcon />
          Wróć
        </Button>
        {email && (
          <Button type="button" variant="ghost" loading={resend.isPending} onClick={resendCode}>
            Wyślij kod ponownie
          </Button>
        )}
      </FormActions>
    </Form>
  )
}
