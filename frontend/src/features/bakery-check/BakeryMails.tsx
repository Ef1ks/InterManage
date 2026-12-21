import { useState, type FormEvent } from 'react'
import { ArrowDownLeftIcon, ArrowUpRightIcon, MailIcon, PencilIcon, RefreshCwIcon, ReplyIcon } from 'lucide-react'
import { toast } from 'sonner'

import { LoadingPanel } from '@/components/LoadingPanel'
import { TextareaField, TextField } from '@/components/form'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import {
  useBakeryMail,
  useBakeryMails,
  useRefreshBakeryMails,
  useSendBakeryMail,
  useSetBakeryEmail,
  type BakeryMailPayload,
} from '@/features/bakery-check/api'
import { formatDateTime } from '@/features/suppliers/format'
import { ApiError } from '@/lib/api'
import type { BakeryCheck, BakeryMailItem } from '@/lib/types'
import { cn } from '@/lib/utils'

const errorText = (failure: unknown, fallback: string) => (failure instanceof ApiError ? failure.message : fallback)

/** Szkic maila do okna wysyłki: błędy faktury, odpowiedź albo nowy mail. */
export type MailDraft = BakeryMailPayload & { title: string }

/**
 * Korespondencja z piekarnią: maile wysłane z aplikacji (ze skrzynki ofert) i odpowiedzi piekarni, które przyszły na
 * tę skrzynkę. Kliknięcie otwiera mail, z niego „Odpowiedz”.
 */
export function BakeryMails({
  storeId,
  check,
  onCompose,
}: {
  storeId: string
  check: BakeryCheck
  onCompose: (draft: MailDraft) => void
}) {
  const { data, isPending, isError } = useBakeryMails(storeId, check.id)
  const refresh = useRefreshBakeryMails(storeId, check.id)
  const [open, setOpen] = useState<BakeryMailItem | null>(null)

  const write = () =>
    onCompose({
      title: 'Mail do piekarni',
      to: check.supplierEmail ?? '',
      subject: '',
      body: '',
      invoiceId: null,
      replyToId: null,
    })

  return (
    <div className="rounded-xl border bg-card">
      <div className="flex flex-wrap items-center gap-x-4 gap-y-2 border-b px-4 py-3">
        <BakeryEmail storeId={storeId} check={check} />
        <div className="ml-auto flex flex-wrap gap-2">
          {data?.inbox && (
            <Button
              variant="outline"
              size="sm"
              loading={refresh.isPending}
              onClick={() =>
                refresh.mutate(undefined, {
                  onError: (failure) => toast.error(errorText(failure, 'Nie udało się pobrać poczty')),
                })
              }
            >
              <RefreshCwIcon />
              Odśwież pocztę
            </Button>
          )}
          <Button variant="outline" size="sm" onClick={write} disabled={!check.mailbox}>
            <MailIcon />
            Napisz
          </Button>
        </div>
      </div>
      {!check.mailbox && (
        <p className="border-b px-4 py-2 text-sm text-muted-foreground">
          Wysyłka maili nie jest ustawiona na serwerze (skrzynka ofert).
        </p>
      )}
      {isPending ? (
        <LoadingPanel className="m-3 h-20 rounded-lg" />
      ) : isError ? (
        <p className="px-4 py-6 text-center text-sm text-destructive">Nie udało się wczytać korespondencji.</p>
      ) : data.mails.length === 0 ? (
        <p className="px-4 py-6 text-center text-sm text-muted-foreground">
          Brak maili z ostatnich {data.days} dni. Odpowiedzi piekarni przychodzą na {data.mailbox ?? 'skrzynkę ofert'}.
        </p>
      ) : (
        <ul className="divide-y">
          {data.mails.map((mail) => (
            <li key={`${mail.outgoing}-${mail.id}`}>
              <button
                type="button"
                className="flex w-full items-center gap-3 px-4 py-2 text-left hover:bg-muted focus-visible:bg-muted focus-visible:outline-none"
                onClick={() => setOpen(mail)}
              >
                {mail.outgoing ? (
                  <ArrowUpRightIcon aria-label="Wysłany" className="size-4 shrink-0 text-muted-foreground" />
                ) : (
                  <ArrowDownLeftIcon aria-label="Odebrany" className="size-4 shrink-0 text-sky-700 dark:text-sky-300" />
                )}
                <span className="min-w-0 flex-1">
                  <span className={cn('block truncate text-sm', !mail.outgoing && 'font-medium')}>
                    {mail.subject || '(bez tematu)'}
                  </span>
                  <span className="block truncate text-xs text-muted-foreground">
                    {[
                      mail.outgoing ? `do ${mail.toAddress}` : `od ${mail.fromName ?? mail.fromAddress}`,
                      mail.invoiceNumber && `faktura ${mail.invoiceNumber}`,
                      mail.sentBy,
                      mail.attachments && `załączniki: ${mail.attachments}`,
                    ]
                      .filter(Boolean)
                      .join(' · ')}
                  </span>
                </span>
                <span className="shrink-0 text-xs text-muted-foreground tabular-nums">
                  {mail.date && formatDateTime(mail.date)}
                </span>
              </button>
            </li>
          ))}
        </ul>
      )}
      {open && (
        <MailView
          storeId={storeId}
          checkId={check.id}
          mail={open}
          canReply={!!check.mailbox}
          onClose={() => setOpen(null)}
          onReply={(draft) => {
            setOpen(null)
            onCompose(draft)
          }}
        />
      )}
    </div>
  )
}

/** E-mail piekarni do reklamacji; zapisany trafia też do kontaktów w karcie dostawcy. */
function BakeryEmail({ storeId, check }: { storeId: string; check: BakeryCheck }) {
  const save = useSetBakeryEmail(storeId, check.id, check.supplierId)
  const [editing, setEditing] = useState(false)
  const [value, setValue] = useState('')

  if (!editing) {
    return (
      <div className="flex min-w-0 items-center gap-2 text-sm">
        <span className="text-muted-foreground">E-mail piekarni:</span>
        {check.supplierEmail ? (
          <span className="truncate font-medium">{check.supplierEmail}</span>
        ) : (
          <span className="rounded-md bg-amber-200 px-1.5 py-0.5 text-amber-950 dark:bg-amber-900 dark:text-amber-50">
            brak
          </span>
        )}
        <Button
          variant="ghost"
          size="icon-sm"
          aria-label="Zmień e-mail piekarni"
          title="Zmień e-mail piekarni"
          onClick={() => {
            setValue(check.supplierEmail ?? '')
            setEditing(true)
          }}
        >
          <PencilIcon />
        </Button>
      </div>
    )
  }

  const submit = (event: FormEvent) => {
    event.preventDefault()
    save.mutate(value.trim() || null, {
      onSuccess: () => {
        setEditing(false)
        toast.success('Zapisano e-mail piekarni (w karcie dostawcy jako kontakt do reklamacji)')
      },
      onError: (failure) => toast.error(errorText(failure, 'Nie udało się zapisać e-maila')),
    })
  }

  return (
    <form className="flex min-w-0 flex-1 flex-wrap items-center gap-2" onSubmit={submit}>
      <TextField
        label="E-mail piekarni do reklamacji"
        type="email"
        value={value}
        onChange={(event) => setValue(event.target.value)}
        className="min-w-64 flex-1"
        autoFocus
      />
      <Button type="submit" size="sm" loading={save.isPending}>
        Zapisz
      </Button>
      <Button type="button" variant="ghost" size="sm" onClick={() => setEditing(false)}>
        Anuluj
      </Button>
    </form>
  )
}

function MailView({
  storeId,
  checkId,
  mail,
  canReply,
  onClose,
  onReply,
}: {
  storeId: string
  checkId: string
  mail: BakeryMailItem
  canReply: boolean
  onClose: () => void
  onReply: (draft: MailDraft) => void
}) {
  const { data, isPending, isError } = useBakeryMail(storeId, checkId, mail)

  const reply = () => {
    const subject = mail.subject ?? ''
    const quoted = (data?.text ?? '')
      .split('\n')
      .map((line) => `> ${line}`)
      .join('\n')
    onReply({
      title: 'Odpowiedź do piekarni',
      to: mail.outgoing ? (mail.toAddress ?? '') : mail.fromAddress,
      subject: /^re:/i.test(subject) ? subject : `Re: ${subject}`,
      body: `\n\n${mail.date ? `${formatDateTime(mail.date)} ` : ''}${mail.outgoing ? 'napisaliśmy' : `${mail.fromName ?? mail.fromAddress} napisał(a)`}:\n${quoted}`,
      invoiceId: null,
      replyToId: mail.outgoing ? null : mail.id,
    })
  }

  return (
    <Dialog open onOpenChange={(open) => !open && onClose()}>
      <DialogContent className="gap-4 p-6 sm:max-w-2xl">
        <DialogHeader>
          <DialogTitle className="pr-6">{mail.subject || '(bez tematu)'}</DialogTitle>
          <DialogDescription>
            {mail.outgoing
              ? `Wysłany do ${mail.toAddress}${mail.sentBy ? ` przez ${mail.sentBy}` : ''}`
              : `Od ${mail.fromName ? `${mail.fromName} <${mail.fromAddress}>` : mail.fromAddress}`}
            {mail.date && ` · ${formatDateTime(mail.date)}`}
          </DialogDescription>
        </DialogHeader>
        {isPending ? (
          <LoadingPanel className="h-40 rounded-lg" />
        ) : isError ? (
          <p className="text-sm text-destructive">Nie udało się wczytać maila.</p>
        ) : (
          <pre className="max-h-[55svh] overflow-y-auto rounded-lg border bg-muted/40 p-3 font-sans text-sm whitespace-pre-wrap">
            {data.text || '(pusty mail)'}
          </pre>
        )}
        {mail.attachments && (
          <p className="text-xs text-muted-foreground">Załączniki: {mail.attachments} (otwórz w skrzynce pocztowej)</p>
        )}
        {canReply && (
          <div className="flex justify-end">
            <Button onClick={reply} disabled={isPending}>
              <ReplyIcon />
              Odpowiedz
            </Button>
          </div>
        )}
      </DialogContent>
    </Dialog>
  )
}

/** Okno wysyłki: adres, temat i treść do poprawienia; wysyła ze skrzynki ofert. */
export function MailCompose({
  storeId,
  check,
  draft,
  onClose,
}: {
  storeId: string
  check: BakeryCheck
  draft: MailDraft
  onClose: () => void
}) {
  const send = useSendBakeryMail(storeId, check.id)
  const [to, setTo] = useState(draft.to)
  const [subject, setSubject] = useState(draft.subject)
  const [body, setBody] = useState(draft.body)
  const [errors, setErrors] = useState<Record<string, string>>({})

  const submit = (event: FormEvent) => {
    event.preventDefault()
    send.mutate(
      { to: to.trim(), subject, body, invoiceId: draft.invoiceId, replyToId: draft.replyToId },
      {
        onSuccess: () => {
          toast.success(
            draft.invoiceId ? `Wysłano do ${to.trim()}. Faktura czeka na korektę.` : `Wysłano do ${to.trim()}`,
          )
          onClose()
        },
        onError: (failure) => {
          const fields = failure instanceof ApiError ? failure.fieldErrors : undefined
          if (fields) setErrors(fields)
          toast.error(errorText(failure, 'Nie udało się wysłać maila'))
        },
      },
    )
  }

  return (
    <Dialog open onOpenChange={(open) => !open && !send.isPending && onClose()}>
      <DialogContent className="gap-4 p-6 sm:max-w-2xl">
        <DialogHeader>
          <DialogTitle>{draft.title}</DialogTitle>
          <DialogDescription>
            Idzie ze skrzynki {check.mailbox}, więc odpowiedź piekarni będzie w korespondencji niżej.
          </DialogDescription>
        </DialogHeader>
        <form className="grid gap-3" onSubmit={submit}>
          <TextField
            label="Do"
            type="email"
            value={to}
            onChange={(event) => setTo(event.target.value)}
            error={errors.to}
            hint={
              !check.supplierEmail && to.trim()
                ? 'Zapisz go też jako e-mail piekarni (ołówek nad listą maili).'
                : undefined
            }
            required
          />
          <TextField
            label="Temat"
            value={subject}
            onChange={(event) => setSubject(event.target.value)}
            error={errors.subject}
            required
          />
          <TextareaField
            label="Treść"
            value={body}
            onChange={(event) => setBody(event.target.value)}
            error={errors.body}
            rows={14}
            required
          />
          <div className="flex justify-end gap-2">
            <Button type="button" variant="outline" onClick={onClose} disabled={send.isPending}>
              Anuluj
            </Button>
            <Button type="submit" loading={send.isPending}>
              <MailIcon />
              Wyślij
            </Button>
          </div>
        </form>
      </DialogContent>
    </Dialog>
  )
}
