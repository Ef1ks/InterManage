import { useState } from 'react'
import { MailCheckIcon } from 'lucide-react'
import { useForm } from 'react-hook-form'
import { Link } from 'react-router'

import { Form, TextField } from '@/components/form'
import { AuthLayout } from '@/components/layout/AuthLayout'
import { Button } from '@/components/ui/button'
import { useRequestPasswordReset } from '@/features/auth/api'
import { ApiError } from '@/lib/api'

const backLink = (
  <Link to="/logowanie" className="font-medium text-foreground underline-offset-4 hover:underline">
    Wróć do logowania
  </Link>
)

/**
 * „Nie pamiętasz hasła?”: link do nowego hasła idzie na adres e-mail konta. Odpowiedź jest zawsze ta sama, żeby nie
 * zdradzała, które konta istnieją; konto bez adresu musi poprosić przełożonego o hasło tymczasowe.
 */
export function ForgotPasswordPage() {
  const request = useRequestPasswordReset()
  const [sentTo, setSentTo] = useState<string | null>(null)
  const {
    register,
    handleSubmit,
    formState: { errors },
  } = useForm<{ login: string }>({ defaultValues: { login: '' } })

  const onSubmit = handleSubmit(({ login }) =>
    request.mutate(login.trim(), { onSuccess: () => setSentTo(login.trim()) }),
  )

  if (sentTo) {
    return (
      <AuthLayout title="Sprawdź pocztę" footer={backLink}>
        <div className="grid justify-items-start gap-4 text-sm">
          <MailCheckIcon className="size-8 text-success" aria-hidden />
          <p className="text-pretty">
            Jeśli konto <span className="font-medium">{sentTo}</span> ma adres e-mail, za chwilę dostaniesz na niego
            link do ustawienia nowego hasła. Link działa przez godzinę i tylko raz.
          </p>
          <p className="text-pretty text-muted-foreground">
            Nie ma maila po kilku minutach? Sprawdź folder Spam. Konto bez adresu e-mail: poproś przełożonego o hasło
            tymczasowe.
          </p>
        </div>
      </AuthLayout>
    )
  }

  const errorMessage =
    request.error instanceof ApiError
      ? request.error.message
      : request.error
        ? 'Nie udało się połączyć z serwerem.'
        : null

  return (
    <AuthLayout
      title="Nie pamiętasz hasła?"
      description="Podaj login albo e-mail konta. Wyślemy link do ustawienia nowego hasła."
      footer={backLink}
    >
      <Form onSubmit={onSubmit} error={errorMessage}>
        <TextField
          label="Login lub e-mail"
          autoComplete="username"
          autoCapitalize="none"
          spellCheck={false}
          autoFocus
          error={errors.login?.message}
          {...register('login', {
            required: 'Podaj login lub e-mail',
            validate: (value) => !!value.trim() || 'Podaj login lub e-mail',
          })}
        />
        <Button type="submit" size="xl" loading={request.isPending} className="mt-2 w-full">
          Wyślij link
        </Button>
      </Form>
    </AuthLayout>
  )
}
