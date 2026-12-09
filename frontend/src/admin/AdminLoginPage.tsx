import { useState } from 'react'
import { useForm } from 'react-hook-form'
import { Navigate, useNavigate } from 'react-router'

import { type AdminLoginStep, useAdminCode, useAdminEnrollment, useAdminLogin, useAdminSession } from '@/admin/api'
import { Form, FormNote, TextField } from '@/components/form'
import { AuthLayout } from '@/components/layout/AuthLayout'
import { LoadingPanel } from '@/components/LoadingPanel'
import { Button } from '@/components/ui/button'
import { ApiError } from '@/lib/api'

/** Logowanie do panelu administratora: hasło właściciela, potem kod z aplikacji uwierzytelniającej. */
export function AdminLoginPage() {
  const session = useAdminSession()
  const [step, setStep] = useState<AdminLoginStep | null>(null)

  if (session.data) return <Navigate to="/" replace />

  if (step === null) return <PasswordStep onDone={setStep} />
  return <CodeStep enroll={step === 'ENROLL'} onExpired={() => setStep(null)} />
}

function PasswordStep({ onDone }: { onDone: (step: AdminLoginStep) => void }) {
  const login = useAdminLogin()
  const {
    register,
    handleSubmit,
    formState: { errors },
  } = useForm({ defaultValues: { username: '', password: '' } })

  const onSubmit = handleSubmit((values) => login.mutate(values, { onSuccess: (result) => onDone(result.next) }))

  return (
    <AuthLayout
      title="Panel administratora"
      description="Tylko dla właściciela aplikacji. Po haśle poprosimy o kod z aplikacji w telefonie."
    >
      <Form onSubmit={onSubmit} error={errorText(login.error)}>
        <TextField
          label="Login lub e-mail"
          autoComplete="username"
          autoCapitalize="none"
          spellCheck={false}
          autoFocus
          error={errors.username?.message}
          {...register('username', { required: 'Podaj login lub e-mail' })}
        />
        <TextField
          label="Hasło"
          type="password"
          autoComplete="current-password"
          error={errors.password?.message}
          {...register('password', { required: 'Podaj hasło' })}
        />
        <Button type="submit" size="xl" loading={login.isPending} className="mt-2 w-full">
          Dalej
        </Button>
      </Form>
    </AuthLayout>
  )
}

function CodeStep({ enroll, onExpired }: { enroll: boolean; onExpired: () => void }) {
  const navigate = useNavigate()
  const verify = useAdminCode()
  const enrollment = useAdminEnrollment(enroll && !verify.isSuccess)
  const {
    register,
    handleSubmit,
    setValue,
    formState: { errors },
  } = useForm({ defaultValues: { code: '' } })

  const onSubmit = handleSubmit(({ code }) =>
    verify.mutate(code.replace(/\s/g, ''), {
      onSuccess: () => navigate('/', { replace: true }),
      onError: (error) => {
        setValue('code', '')
        if (error instanceof ApiError && error.status === 401 && error.message.startsWith('Logowanie wygasło')) {
          onExpired()
        }
      },
    }),
  )

  return (
    <AuthLayout
      title={enroll ? 'Połącz aplikację w telefonie' : 'Kod z aplikacji'}
      description={
        enroll
          ? 'Pierwsze logowanie: zeskanuj kod aplikacją uwierzytelniającą (Google Authenticator, Microsoft Authenticator, 1Password) i wpisz kod, który pokaże.'
          : 'Wpisz 6 cyfr, które teraz pokazuje aplikacja uwierzytelniająca w telefonie.'
      }
      footer={
        <button type="button" className="underline underline-offset-4 hover:text-foreground" onClick={onExpired}>
          Wróć do hasła
        </button>
      }
    >
      {enroll && (
        <div className="mb-6">
          {enrollment.isPending ? (
            <LoadingPanel className="mx-auto aspect-square w-56 rounded-xl" />
          ) : enrollment.data ? (
            <div className="grid justify-items-center gap-3">
              <img
                src={`data:image/svg+xml;utf8,${encodeURIComponent(enrollment.data.qrSvg)}`}
                alt="Kod QR do aplikacji uwierzytelniającej"
                className="w-56 rounded-xl ring-1 ring-foreground/10"
              />
              <FormNote>
                Nie możesz zeskanować? Dodaj konto ręcznie, klucz:{' '}
                <span className="font-mono text-foreground break-all select-all">
                  {enrollment.data.secret.replace(/(.{4})/g, '$1 ').trim()}
                </span>
              </FormNote>
            </div>
          ) : (
            <p className="text-sm text-destructive">{errorText(enrollment.error)}</p>
          )}
        </div>
      )}
      <Form onSubmit={onSubmit} error={errorText(verify.error)}>
        <TextField
          label="Kod (6 cyfr)"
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
        <Button type="submit" size="xl" loading={verify.isPending} className="mt-2 w-full">
          {enroll ? 'Połącz i zaloguj' : 'Zaloguj się'}
        </Button>
      </Form>
    </AuthLayout>
  )
}

function errorText(error: unknown) {
  if (!error) return null
  return error instanceof ApiError ? error.message : 'Nie udało się połączyć z serwerem.'
}
