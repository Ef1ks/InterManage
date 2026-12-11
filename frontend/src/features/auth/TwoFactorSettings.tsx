import { useState } from 'react'
import { MailIcon, ShieldCheckIcon, SmartphoneIcon } from 'lucide-react'
import { useForm } from 'react-hook-form'
import { toast } from 'sonner'

import { Form, FormActions, FormNote, TextField } from '@/components/form'
import { LoadingPanel } from '@/components/LoadingPanel'
import { Button } from '@/components/ui/button'
import { Card, CardContent } from '@/components/ui/card'
import {
  useConfirmEmailTwoFactor,
  useConfirmTotp,
  useDisableTwoFactor,
  useStartEmailTwoFactor,
  useStartTotp,
  useTwoFactorStatus,
} from '@/features/auth/api'
import { ApiError } from '@/lib/api'
import { applyServerErrors } from '@/lib/form-errors'
import type { TotpSetup, TwoFactorStatus } from '@/lib/types'

/** Co robi formularz z obecnym hasłem. */
type Action = 'totp' | 'email' | 'disable'

type Step =
  | { kind: 'status' }
  | { kind: 'password'; action: Action }
  | { kind: 'totp'; setup: TotpSetup }
  | { kind: 'email'; password: string }

const date = new Intl.DateTimeFormat('pl-PL', { dateStyle: 'medium' })

/**
 * Weryfikacja dwuetapowa w Moim koncie: kod z aplikacji uwierzytelniającej albo kod na e-mail przy każdym logowaniu.
 * Włączenie, zmiana i wyłączenie wymagają obecnego hasła; metoda obowiązuje po pierwszym poprawnym kodzie.
 */
export function TwoFactorSettings() {
  const status = useTwoFactorStatus()
  const [step, setStep] = useState<Step>({ kind: 'status' })

  const done = (message: string) => {
    toast.success(message)
    setStep({ kind: 'status' })
  }

  return (
    <Card className="lg:col-span-2">
      <CardContent>
        <h2 className="text-base font-semibold">Weryfikacja dwuetapowa</h2>
        <p className="mt-1 mb-5 text-sm text-pretty text-muted-foreground">
          Przy logowaniu oprócz hasła podajesz kod: z aplikacji na telefonie albo z maila. Ktoś, kto pozna Twoje hasło,
          bez kodu się nie zaloguje. Przełączanie na konto zalogowane już na tym komputerze dalej wymaga tylko PIN-u.
        </p>
        {!status.data ? (
          <LoadingPanel className="h-24 rounded-xl" />
        ) : step.kind === 'status' ? (
          <Overview status={status.data} onAction={(action) => setStep({ kind: 'password', action })} />
        ) : step.kind === 'password' ? (
          <PasswordStep
            action={step.action}
            email={status.data.email}
            onCancel={() => setStep({ kind: 'status' })}
            onTotp={(setup) => setStep({ kind: 'totp', setup })}
            onEmailSent={(password) => setStep({ kind: 'email', password })}
            onDisabled={() => done('Weryfikacja dwuetapowa wyłączona')}
          />
        ) : step.kind === 'totp' ? (
          <TotpStep
            setup={step.setup}
            onCancel={() => setStep({ kind: 'status' })}
            onDone={() => done('Weryfikacja aplikacją włączona')}
          />
        ) : (
          <EmailStep
            password={step.password}
            email={status.data.email}
            onCancel={() => setStep({ kind: 'status' })}
            onDone={() => done('Kody logowania na e-mail włączone')}
          />
        )}
      </CardContent>
    </Card>
  )
}

function Overview({ status, onAction }: { status: TwoFactorStatus; onAction: (action: Action) => void }) {
  const since = status.enabledAt ? ` od ${date.format(new Date(status.enabledAt))}` : ''
  return (
    <div className="grid gap-4">
      <div className="flex items-start gap-3 rounded-xl bg-muted/60 p-3 text-sm">
        <ShieldCheckIcon
          className={
            status.method ? 'mt-0.5 size-5 shrink-0 text-success' : 'mt-0.5 size-5 shrink-0 text-muted-foreground'
          }
          aria-hidden
        />
        <p className="text-pretty">
          {status.method === 'TOTP' ? (
            <>
              <span className="font-medium">Włączona: aplikacja uwierzytelniająca</span>
              {since}.
            </>
          ) : status.method === 'EMAIL' ? (
            <>
              <span className="font-medium">Włączona: kod na e-mail</span> {status.email}
              {since}.
            </>
          ) : (
            <span className="font-medium">Wyłączona. Logujesz się samym hasłem.</span>
          )}
        </p>
      </div>
      <div className="flex flex-wrap gap-2">
        {status.method !== 'TOTP' && (
          <Button variant="outline" onClick={() => onAction('totp')}>
            <SmartphoneIcon />
            {status.method ? 'Zmień na aplikację' : 'Włącz aplikacją na telefonie'}
          </Button>
        )}
        {status.method !== 'EMAIL' && (
          <Button
            variant="outline"
            disabled={!status.email}
            title={status.email ? undefined : 'Konto nie ma adresu e-mail'}
            onClick={() => onAction('email')}
          >
            <MailIcon />
            {status.method ? 'Zmień na kod na e-mail' : 'Włącz kodem na e-mail'}
          </Button>
        )}
        {status.method && (
          <Button variant="ghost" onClick={() => onAction('disable')}>
            Wyłącz
          </Button>
        )}
      </div>
      {!status.email && status.method !== 'EMAIL' && (
        <FormNote>Kod na e-mail wymaga adresu przy koncie. Poproś przełożonego o jego dodanie.</FormNote>
      )}
    </div>
  )
}

function PasswordStep({
  action,
  email,
  onCancel,
  onTotp,
  onEmailSent,
  onDisabled,
}: {
  action: Action
  email: string | null
  onCancel: () => void
  onTotp: (setup: TotpSetup) => void
  onEmailSent: (password: string) => void
  onDisabled: () => void
}) {
  const startTotp = useStartTotp()
  const startEmail = useStartEmailTwoFactor()
  const disable = useDisableTwoFactor()
  const [formError, setFormError] = useState<string | null>(null)
  const {
    register,
    handleSubmit,
    setError,
    formState: { errors },
  } = useForm<{ currentPassword: string }>({ defaultValues: { currentPassword: '' } })

  const onSubmit = handleSubmit(({ currentPassword }) => {
    setFormError(null)
    const onError = (error: unknown) => setFormError(applyServerErrors(error, setError, ['currentPassword']))
    if (action === 'totp') startTotp.mutate(currentPassword, { onSuccess: onTotp, onError })
    else if (action === 'email')
      startEmail.mutate(currentPassword, { onSuccess: () => onEmailSent(currentPassword), onError })
    else disable.mutate(currentPassword, { onSuccess: onDisabled, onError })
  })

  const intro =
    action === 'totp'
      ? 'Podaj hasło, a pokażemy kod QR do zeskanowania w aplikacji uwierzytelniającej.'
      : action === 'email'
        ? `Podaj hasło, a wyślemy kod na ${email}. Kody na e-mail zaczną obowiązywać po jego wpisaniu.`
        : 'Podaj hasło, żeby wyłączyć weryfikację. Potem do logowania wystarczy samo hasło.'

  return (
    <Form onSubmit={onSubmit} error={formError}>
      <p className="text-sm text-pretty">{intro}</p>
      <TextField
        label="Obecne hasło"
        type="password"
        noSave
        autoFocus
        error={errors.currentPassword?.message}
        {...register('currentPassword', { required: 'Podaj obecne hasło' })}
      />
      <FormActions>
        <Button type="button" variant="ghost" size="lg" onClick={onCancel}>
          Anuluj
        </Button>
        <Button
          type="submit"
          size="lg"
          variant={action === 'disable' ? 'destructive' : 'default'}
          loading={startTotp.isPending || startEmail.isPending || disable.isPending}
        >
          {action === 'totp' ? 'Pokaż kod QR' : action === 'email' ? 'Wyślij kod' : 'Wyłącz weryfikację'}
        </Button>
      </FormActions>
    </Form>
  )
}

function TotpStep({ setup, onCancel, onDone }: { setup: TotpSetup; onCancel: () => void; onDone: () => void }) {
  const confirm = useConfirmTotp()
  const {
    register,
    handleSubmit,
    formState: { errors },
  } = useForm<{ code: string }>({ defaultValues: { code: '' } })

  const onSubmit = handleSubmit(({ code }) => confirm.mutate(code.replace(/\s/g, ''), { onSuccess: onDone }))

  return (
    <div className="grid gap-5 sm:grid-cols-[auto_1fr] sm:items-start">
      <div className="grid justify-items-center gap-2">
        <img
          src={`data:image/svg+xml;utf8,${encodeURIComponent(setup.qrSvg)}`}
          alt="Kod QR do aplikacji uwierzytelniającej"
          className="w-48 rounded-xl bg-white ring-1 ring-foreground/10"
        />
      </div>
      <Form onSubmit={onSubmit} error={errorText(confirm.error)}>
        <ol className="grid list-decimal gap-1 pl-5 text-sm text-pretty">
          <li>Otwórz na telefonie aplikację uwierzytelniającą (np. Google Authenticator, Microsoft Authenticator).</li>
          <li>Dodaj konto i zeskanuj kod QR.</li>
          <li>Wpisz 6 cyfr, które pokazuje aplikacja.</li>
        </ol>
        <FormNote>
          Nie możesz zeskanować? Dodaj konto ręcznie, klucz:{' '}
          <span className="font-mono break-all text-foreground select-all">
            {setup.secret.replace(/(.{4})/g, '$1 ').trim()}
          </span>
        </FormNote>
        <TextField
          label="Kod z aplikacji"
          inputMode="numeric"
          autoComplete="one-time-code"
          maxLength={7}
          autoFocus
          error={errors.code?.message}
          {...register('code', {
            required: 'Podaj kod z aplikacji',
            pattern: { value: /^\d{3}\s?\d{3}$/, message: 'Kod ma 6 cyfr' },
          })}
        />
        <FormActions>
          <Button type="button" variant="ghost" size="lg" onClick={onCancel}>
            Anuluj
          </Button>
          <Button type="submit" size="lg" loading={confirm.isPending}>
            Włącz
          </Button>
        </FormActions>
      </Form>
    </div>
  )
}

function EmailStep({
  password,
  email,
  onCancel,
  onDone,
}: {
  password: string
  email: string | null
  onCancel: () => void
  onDone: () => void
}) {
  const confirm = useConfirmEmailTwoFactor()
  const resend = useStartEmailTwoFactor()
  const {
    register,
    handleSubmit,
    formState: { errors },
  } = useForm<{ code: string }>({ defaultValues: { code: '' } })

  const onSubmit = handleSubmit(({ code }) => confirm.mutate(code.replace(/\s/g, ''), { onSuccess: onDone }))

  return (
    <Form onSubmit={onSubmit} error={errorText(confirm.error)}>
      <p className="text-sm text-pretty">
        Wysłaliśmy kod na <span className="font-medium">{email}</span>. Wpisz go, żeby przy każdym logowaniu dostawać
        kod na ten adres.
      </p>
      <TextField
        label="Kod z maila"
        inputMode="numeric"
        autoComplete="one-time-code"
        maxLength={7}
        autoFocus
        error={errors.code?.message}
        {...register('code', {
          required: 'Podaj kod z maila',
          pattern: { value: /^\d{3}\s?\d{3}$/, message: 'Kod ma 6 cyfr' },
        })}
      />
      <FormActions>
        <Button
          type="button"
          variant="ghost"
          loading={resend.isPending}
          onClick={() =>
            resend.mutate(password, {
              onSuccess: () => toast.success('Wysłano nowy kod'),
              onError: (error) => toast.error(errorText(error) ?? 'Nie udało się wysłać kodu'),
            })
          }
        >
          Wyślij ponownie
        </Button>
        <Button type="button" variant="ghost" size="lg" onClick={onCancel}>
          Anuluj
        </Button>
        <Button type="submit" size="lg" loading={confirm.isPending}>
          Włącz
        </Button>
      </FormActions>
    </Form>
  )
}

function errorText(error: unknown): string | null {
  if (!error) return null
  return error instanceof ApiError ? error.message : 'Nie udało się połączyć z serwerem.'
}
