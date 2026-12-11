import { useState } from 'react'
import { CheckIcon } from 'lucide-react'
import { useForm, useWatch } from 'react-hook-form'
import { Link, useNavigate, useSearchParams } from 'react-router'
import { toast } from 'sonner'

import { Form, TextField } from '@/components/form'
import { LoadingPanel } from '@/components/LoadingPanel'
import { AuthLayout } from '@/components/layout/AuthLayout'
import { Button } from '@/components/ui/button'
import { usePasswordResetCheck, useResetPassword } from '@/features/auth/api'
import { ApiError } from '@/lib/api'
import { applyServerErrors } from '@/lib/form-errors'
import { cn } from '@/lib/utils'

type ResetForm = { newPassword: string; confirmPassword: string }

const MIN_LENGTH = 8

/** Nowe hasło z linku z maila („Nie pamiętasz hasła?”). Po zapisie zwykłe logowanie, także z kodem, jeśli konto go ma. */
export function ResetPasswordPage() {
  const [params] = useSearchParams()
  const token = params.get('token') ?? ''
  const check = usePasswordResetCheck(token)
  const reset = useResetPassword()
  const navigate = useNavigate()
  const [formError, setFormError] = useState<string | null>(null)
  const {
    register,
    control,
    handleSubmit,
    setError,
    getValues,
    formState: { errors },
  } = useForm<ResetForm>({ defaultValues: { newPassword: '', confirmPassword: '' } })
  const newPassword = useWatch({ control, name: 'newPassword' })

  const footer = (
    <Link to="/logowanie" className="font-medium text-foreground underline-offset-4 hover:underline">
      Wróć do logowania
    </Link>
  )

  if (!token || check.isError) {
    return (
      <AuthLayout
        title="Link nie działa"
        description={
          check.error instanceof ApiError
            ? check.error.message
            : 'Link do nowego hasła jest nieprawidłowy albo wygasł. Poproś o nowy.'
        }
        footer={footer}
      >
        <Button size="xl" className="w-full" render={<Link to="/nie-pamietam-hasla" />}>
          Wyślij nowy link
        </Button>
      </AuthLayout>
    )
  }

  if (!check.data) {
    return (
      <AuthLayout title="Nowe hasło" footer={footer}>
        <LoadingPanel className="h-48 rounded-xl" />
      </AuthLayout>
    )
  }

  const onSubmit = handleSubmit(({ newPassword }) => {
    setFormError(null)
    reset.mutate(
      { token, newPassword },
      {
        onSuccess: () => {
          toast.success('Hasło zmienione', { description: 'Zaloguj się nowym hasłem.' })
          navigate('/logowanie', { replace: true })
        },
        onError: (error) => setFormError(applyServerErrors(error, setError, ['newPassword'])),
      },
    )
  })

  const longEnough = newPassword.length >= MIN_LENGTH

  return (
    <AuthLayout
      title="Nowe hasło"
      description={
        <>
          {check.data.displayName}, ustaw nowe hasło do konta{' '}
          <span className="font-medium text-foreground">{check.data.username}</span>. Zostaniesz wylogowany na
          wszystkich urządzeniach.
        </>
      }
      footer={footer}
    >
      <Form onSubmit={onSubmit} error={formError}>
        <TextField
          label="Nowe hasło"
          type="password"
          autoComplete="new-password"
          autoFocus
          error={errors.newPassword?.message}
          hint={
            <span className={cn('inline-flex items-center gap-1 transition-colors', longEnough && 'text-foreground')}>
              <CheckIcon
                aria-hidden
                className={cn(
                  'size-3.5 transition-[opacity,transform] duration-200 ease-snappy',
                  longEnough ? 'scale-100 opacity-100' : 'scale-75 opacity-40',
                )}
              />
              Co najmniej {MIN_LENGTH} znaków
            </span>
          }
          {...register('newPassword', {
            required: 'Podaj nowe hasło',
            minLength: { value: MIN_LENGTH, message: `Hasło musi mieć co najmniej ${MIN_LENGTH} znaków` },
            maxLength: { value: 72, message: 'Hasło może mieć maksymalnie 72 znaki' },
          })}
        />
        <TextField
          label="Powtórz hasło"
          type="password"
          autoComplete="new-password"
          error={errors.confirmPassword?.message}
          {...register('confirmPassword', {
            validate: (value) => value === getValues('newPassword') || 'Hasła nie są takie same',
          })}
        />
        <Button type="submit" size="xl" loading={reset.isPending} className="mt-2 w-full">
          Ustaw nowe hasło
        </Button>
      </Form>
    </AuthLayout>
  )
}
