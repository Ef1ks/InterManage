import { EraserIcon, MonitorPlayIcon, PencilIcon, Undo2Icon } from 'lucide-react'
import { useState, type ReactNode } from 'react'
import { toast } from 'sonner'

import { Form, FormActions, TextField, TextareaField } from '@/components/form'
import { LoadingPanel } from '@/components/LoadingPanel'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { formatDocumentDate } from '@/features/documents/format'
import { ArticleOrderState } from '@/features/inventory/ArticleOrderState'
import {
  useChangePluCard,
  usePluCardArticle,
  type PluCardArticle,
  type PluCardFieldName,
  type SentPluText,
} from '@/features/inventory/plu-card-api'
import { orderWorking } from '@/features/inventory/price-change-api'
import { ApiError } from '@/lib/api'
import type { SalesArticle } from '@/lib/types'

/** Tyle znaków przyjmuje waga; serwer przycina dłuższe teksty na granicy słowa. */
const LIMITS = { COMPOSITION: 500, PRODUCER: 100, STORAGE: 100 } as const

/** „Zmień” przy numerze PLU na karcie artykułu i stan ostatniego zlecenia. */
export function PluCardChange({ storeId, article }: { storeId: string; article: SalesArticle }) {
  const [open, setOpen] = useState(false)
  const plu = usePluCardArticle(storeId, article.itm8)
  const order = plu.data?.order ?? null
  const working = orderWorking(order?.status)
  return (
    <>
      <Button
        variant="outline"
        size="xs"
        className="ml-2 align-middle"
        disabled={working}
        title={working ? 'Poprzednie zlecenie PLU jeszcze trwa' : 'Skład, producent, przechowywanie i termin'}
        onClick={() => setOpen(true)}
      >
        <PencilIcon />
        Zmień Kartę PLU
      </Button>
      {order && (
        <div className="max-w-md">
          <ArticleOrderState
            storeId={storeId}
            tool="plu-codes"
            order={order}
            createdAt={order.createdAt}
            label={order.removePlu ? 'Usunięcie PLU' : order.textsOnly ? 'Karta PLU' : 'Kod PLU'}
            done={
              order.removePlu
                ? 'Kod PLU usunięty w Mercalys'
                : order.textsOnly
                  ? 'Karta PLU zmieniona w Mercalys'
                  : 'Kod PLU założony w Mercalys'
            }
            actions
          />
        </div>
      )}
      <Dialog open={open} onOpenChange={setOpen}>
        <DialogContent className="gap-5 p-6 sm:max-w-2xl">
          <DialogHeader>
            <DialogTitle>Zmień Kartę PLU {plu.data?.pluCode}</DialogTitle>
            <DialogDescription>
              {article.name ?? `ITM8 ${article.itm8}`}
              {plu.data?.scaleEan && ` · kod wagi ${plu.data.scaleEan}`}
            </DialogDescription>
          </DialogHeader>
          {plu.isPending ? (
            <LoadingPanel className="h-72 rounded-xl" />
          ) : plu.isError ? (
            <Note>{plu.error instanceof ApiError ? plu.error.message : 'Nie udało się wczytać danych PLU.'}</Note>
          ) : !plu.data.pluCode || !plu.data.scaleEan ? (
            <Note>
              Ten artykuł nie ma teraz kodu PLU na kodzie wagi, więc nie ma Karty PLU do zmiany. Kod PLU założy
              asystent.
            </Note>
          ) : (
            <PluCardForm storeId={storeId} article={plu.data} onDone={() => setOpen(false)} />
          )}
        </DialogContent>
      </Dialog>
    </>
  )
}

function Note({ children }: { children: ReactNode }) {
  return <p className="rounded-lg bg-muted px-4 py-3 text-sm">{children}</p>
}

function PluCardForm({ storeId, article, onDone }: { storeId: string; article: PluCardArticle; onDone: () => void }) {
  const change = useChangePluCard(storeId)
  const [texts, setTexts] = useState<Record<PluCardFieldName, string>>({
    COMPOSITION: '',
    PRODUCER: '',
    STORAGE: '',
    SHELF_LIFE: '',
  })
  const [clear, setClear] = useState<PluCardFieldName[]>([])
  const days = texts.SHELF_LIFE.trim()
  const daysWrong = days !== '' && !/^[1-9]\d{0,2}$/.test(days)
  const ready = !daysWrong && (clear.length > 0 || Object.values(texts).some((text) => text.trim() !== ''))

  const field = (name: PluCardFieldName, sent: SentPluText | null) => ({
    value: texts[name],
    sent,
    cleared: clear.includes(name),
    onText: (text: string) => setTexts((current) => ({ ...current, [name]: text })),
    onClear: (cleared: boolean) => {
      setClear((current) => (cleared ? [...current, name] : current.filter((other) => other !== name)))
      if (cleared) setTexts((current) => ({ ...current, [name]: '' }))
    },
  })

  const submit = () => {
    if (!ready) return
    change.mutate(
      {
        itm8: article.itm8,
        composition: texts.COMPOSITION.trim() || null,
        producer: texts.PRODUCER.trim() || null,
        storage: texts.STORAGE.trim() || null,
        shelfLifeDays: days ? Number(days) : null,
        clear,
      },
      {
        onSuccess: (request) => {
          if (request.status === 'FAILED') {
            toast.error('Makro nie ruszyło', { description: request.failure ?? undefined })
          } else {
            toast.success('Zmiana Karty PLU zlecona na komputer sklepu', {
              description: 'Stan zobaczysz na karcie artykułu, przy numerze PLU.',
            })
          }
          onDone()
        },
        onError: (error) =>
          toast.error(error instanceof ApiError ? error.message : 'Nie udało się zlecić zmiany Karty PLU'),
      },
    )
  }

  return (
    <Form
      onSubmit={(event) => {
        event.preventDefault()
        submit()
      }}
    >
      <PluField label="Skład" max={LIMITS.COMPOSITION} long {...field('COMPOSITION', article.composition)} />
      <PluField label="Producent" max={LIMITS.PRODUCER} {...field('PRODUCER', article.producer)} />
      <PluField label="Przechowywanie" max={LIMITS.STORAGE} {...field('STORAGE', article.storage)} />
      <PluField
        label="Termin przydatności (dni)"
        numeric
        error={daysWrong ? 'Wpisz liczbę dni od 1 do 999' : undefined}
        {...field('SHELF_LIFE', article.shelfLifeDays)}
      />
      <p className="text-sm text-muted-foreground">
        Puste pole zostaje w Mercalys bez zmian. Waga nie drukuje polskich liter, więc program zamieni je na zwykłe.
        Komputer sklepu zmieni Kartę PLU, wydrukuje oczekujące etykiety i wyśle ceny na kasy.
      </p>
      <FormActions>
        <Button type="submit" size="lg" loading={change.isPending} disabled={!ready}>
          <MonitorPlayIcon />
          Zmień Kartę PLU
        </Button>
      </FormActions>
    </Form>
  )
}

/** Pole Karty PLU: nowy tekst, „Wstaw” z ostatnio wpisanym z programu i wyczyszczenie w Mercalys. */
function PluField({
  label,
  value,
  sent,
  cleared,
  onText,
  onClear,
  max,
  long = false,
  numeric = false,
  error,
}: {
  label: string
  value: string
  sent: SentPluText | null
  cleared: boolean
  onText: (text: string) => void
  onClear: (cleared: boolean) => void
  max?: number
  long?: boolean
  numeric?: boolean
  error?: string
}) {
  if (cleared) {
    return (
      <div className="flex min-h-12 items-center justify-between gap-3 rounded-xl bg-amber-200 px-4 py-2 text-sm text-amber-950 dark:bg-amber-950/60 dark:text-amber-100">
        <span>{label}: zostanie wyczyszczone</span>
        <Button type="button" size="sm" variant="outline" onClick={() => onClear(false)}>
          <Undo2Icon />
          Cofnij
        </Button>
      </div>
    )
  }
  const props = {
    label,
    value,
    error:
      error ?? (max && value.trim().length > max ? `Waga przyjmie ${max} znaków, reszta zostanie ucięta` : undefined),
    hint: max && value ? `${value.trim().length} z ${max} znaków` : undefined,
  }
  return (
    <div className="grid gap-1.5">
      {long ? (
        <TextareaField {...props} rows={4} onChange={(event) => onText(event.target.value)} />
      ) : (
        <TextField
          {...props}
          inputMode={numeric ? 'numeric' : undefined}
          autoComplete="off"
          onChange={(event) => onText(event.target.value)}
        />
      )}
      <div className="flex items-start justify-between gap-3 px-1 text-xs text-muted-foreground">
        <p className="min-w-0 break-words">
          {sent
            ? `Ostatnio z programu, ${formatDocumentDate(sent.sentAt.slice(0, 10))}: ${sent.value}`
            : 'Z programu nikt tego jeszcze nie wpisywał, tekst może być w Mercalys.'}
        </p>
        <span className="flex shrink-0 gap-1">
          {sent && (
            <Button
              type="button"
              size="xs"
              variant="outline"
              aria-label={`Wstaw: ${label}`}
              onClick={() => onText(sent.value)}
            >
              Wstaw
            </Button>
          )}
          <Button
            type="button"
            size="xs"
            variant="ghost"
            aria-label={`Wyczyść: ${label}`}
            onClick={() => onClear(true)}
          >
            <EraserIcon />
            Wyczyść
          </Button>
        </span>
      </div>
    </div>
  )
}
