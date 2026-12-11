import { useEffect, useMemo, useRef, useState } from 'react'
import { useForm } from 'react-hook-form'
import { FileIcon, ImageIcon, Trash2Icon, UploadIcon } from 'lucide-react'
import { toast } from 'sonner'

import { Form, FormActions, SwitchField, TextareaField, TextField } from '@/components/form'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import {
  downloadIconUrl,
  useCreateDownload,
  useRestoreDownloadIcon,
  useUpdateDownload,
  type Download,
  type DownloadForm,
} from '@/features/downloads/api'
import { DownloadIcon } from '@/features/downloads/DownloadIcon'
import { formatSize } from '@/features/downloads/format'
import { applyServerErrors } from '@/lib/form-errors'

/** Tyle przyjmuje serwer (`DownloadService.MAX_FILE_BYTES`). */
const MAX_FILE_MB = 50
/** Ikona: `DownloadService.MAX_ICON_BYTES`, typ sprawdza serwer po bajtach. */
const MAX_ICON_MB = 1
const ICON_TYPES = 'image/png,image/jpeg,image/webp,image/x-icon,.ico'

type Props = {
  open: boolean
  onOpenChange: (open: boolean) => void
  /** Brak = nowa pozycja. */
  download?: Download
}

type Values = Omit<DownloadForm, 'file' | 'announce' | 'agentPackage' | 'icon' | 'removeIcon'>

export function DownloadFormDialog({ open, onOpenChange, download }: Props) {
  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent className="gap-5 p-6 sm:max-w-lg">
        {open && <Body key={download?.id ?? 'new'} download={download} onDone={() => onOpenChange(false)} />}
      </DialogContent>
    </Dialog>
  )
}

function Body({ download, onDone }: { download?: Download; onDone: () => void }) {
  const create = useCreateDownload()
  const update = useUpdateDownload()
  const restoreIcon = useRestoreDownloadIcon()
  const [icon, setIcon] = useState<File | null>(null)
  const [removeIcon, setRemoveIcon] = useState(false)
  const [formError, setFormError] = useState<string | null>(null)
  const [file, setFile] = useState<File | null>(null)
  const [announce, setAnnounce] = useState(true)
  const [agentPackage, setAgentPackage] = useState(download?.agentPackage ?? false)
  const input = useRef<HTMLInputElement>(null)
  const isNew = download === undefined
  const current = download?.file ?? null

  const {
    register,
    handleSubmit,
    setError,
    formState: { errors },
  } = useForm<Values>({
    defaultValues: {
      title: download?.title ?? '',
      description: download?.description ?? '',
      version: '',
    },
  })

  const onSubmit = handleSubmit((values) => {
    setFormError(null)
    const form: DownloadForm = { ...values, file, announce, agentPackage, icon, removeIcon }
    const done = {
      onSuccess: () => {
        if (download && removeIcon && !icon) {
          toast.success('Usunięto ikonę', {
            action: { label: 'Przywróć', onClick: () => restoreIcon.mutate(download.id) },
          })
        }
        toast.success(
          isNew
            ? `Dodano „${values.title.trim()}”`
            : file
              ? announce
                ? 'Wgrano nową wersję. Pracownicy z włączonymi powiadomieniami zobaczą pasek.'
                : 'Wgrano nową wersję bez powiadomienia'
              : 'Zapisano zmiany',
        )
        onDone()
      },
      onError: (error: unknown) => setFormError(applyServerErrors(error, setError, ['title', 'description'])),
    }
    if (isNew) create.mutate(form, done)
    else update.mutate({ id: download.id, form }, done)
  })

  const pick = (picked: File | undefined) => {
    if (!picked) return
    if (picked.size > MAX_FILE_MB * 1024 * 1024) {
      toast.error(`Plik jest za duży (najwyżej ${MAX_FILE_MB} MB)`)
      return
    }
    setFile(picked)
  }

  const pickIcon = (picked: File | undefined) => {
    if (!picked) return
    if (picked.size > MAX_ICON_MB * 1024 * 1024) {
      toast.error(`Ikona jest za duża (najwyżej ${MAX_ICON_MB} MB)`)
      return
    }
    setIcon(picked)
    setRemoveIcon(false)
  }

  return (
    <Form onSubmit={onSubmit} error={formError}>
      <DialogHeader>
        <DialogTitle className="text-lg">{isNew ? 'Nowy plik do pobrania' : download.title}</DialogTitle>
        <DialogDescription>
          Pobrać go może każdy zalogowany pracownik. Nowa wersja zastępuje poprzednią (stara zostaje w bazie). Co się
          zmieniło, opisuje Lista zmian w Ustawieniach.
        </DialogDescription>
      </DialogHeader>

      <TextField
        label="Nazwa"
        autoComplete="off"
        autoFocus={isNew}
        hint="Np. RetiloDo - odtwarzacz makr."
        error={errors.title?.message}
        {...register('title', {
          required: 'Podaj nazwę',
          maxLength: { value: 120, message: 'Maksymalnie 120 znaków' },
        })}
      />

      <TextareaField
        label="Opis i instrukcja (opcjonalnie)"
        rows={3}
        hint="Do czego służy i jak zainstalować. Każda linia to osobny akapit."
        error={errors.description?.message}
        {...register('description', { maxLength: { value: 2000, message: 'Maksymalnie 2000 znaków' } })}
      />

      <IconPicker
        icon={icon}
        currentIconId={removeIcon ? null : (download?.iconId ?? null)}
        onPick={pickIcon}
        onRemove={() => {
          setIcon(null)
          setRemoveIcon(download?.iconId != null)
        }}
      />

      <SwitchField
        label="Paczka agenta sklepu"
        description={
          agentPackage
            ? 'Agenty w sklepach pokażą przy ikonie, że czeka ta wersja. Paczkę pobiera i podmienia człowiek raz na sklep w P:\\Production\\INTERMANAGE\\AGENT. Plik: ZIP z zawartością bin\\Release\\net48, wersja jak w Intermanage.Agent.csproj (np. 1.14.0).'
            : 'Włącz dla pozycji z agentem sklepu, żeby agenty pokazywały, że czeka nowa wersja.'
        }
        checked={agentPackage}
        onCheckedChange={setAgentPackage}
      />

      <div className="flex flex-col gap-3 rounded-lg border border-dashed p-3">
        <input
          ref={input}
          type="file"
          className="hidden"
          onChange={(event) => {
            pick(event.target.files?.[0])
            event.target.value = ''
          }}
        />
        <div className="flex items-center gap-3">
          <FileIcon className="size-5 shrink-0 text-muted-foreground" aria-hidden />
          <div className="min-w-0 flex-1 text-sm">
            {file ? (
              <>
                <div className="truncate font-medium">{file.name}</div>
                <div className="text-xs text-muted-foreground">{formatSize(file.size)}</div>
              </>
            ) : current ? (
              <>
                <div className="truncate">
                  {current.fileName}
                  {current.version && <span className="text-muted-foreground"> · {current.version}</span>}
                </div>
                <div className="text-xs text-muted-foreground">Obecna wersja; wybierz plik, żeby wgrać nową.</div>
              </>
            ) : (
              <div className="text-muted-foreground">Bez pliku pracownicy nie zobaczą tej pozycji.</div>
            )}
          </div>
          <Button type="button" variant="outline" onClick={() => input.current?.click()}>
            <UploadIcon />
            {file || current ? 'Zmień plik' : 'Wybierz plik'}
          </Button>
        </div>
        {file && (
          <>
            <TextField
              label={agentPackage ? 'Wersja agenta' : 'Wersja (opcjonalnie)'}
              autoComplete="off"
              hint={
                agentPackage
                  ? 'Jak w Intermanage.Agent.csproj, np. 1.14.0. Agenty mówią tylko o wersji nowszej od swojej.'
                  : 'Np. v37 - widać ją w powiadomieniu i przy przycisku pobierania.'
              }
              {...register('version', {
                maxLength: { value: 40, message: 'Maksymalnie 40 znaków' },
                validate: (value) =>
                  !agentPackage || /^v?\d+\.\d+(\.\d+){0,2}$/.test(value.trim()) || 'Podaj wersję agenta, np. 1.5.0',
              })}
              error={errors.version?.message}
            />
            <SwitchField
              label="Powiadom pracowników"
              description={
                announce
                  ? 'Kto ma włączone powiadomienia w Moim koncie, zobaczy u góry aplikacji „Nowa wersja”, dopóki jej nie pobierze albo nie potwierdzi, że ją ma.'
                  : 'Wersja podmieni się po cichu, np. przy drobnej poprawce.'
              }
              checked={announce}
              onCheckedChange={setAnnounce}
            />
          </>
        )}
      </div>

      <FormActions>
        <Button type="button" variant="ghost" size="lg" onClick={onDone}>
          Anuluj
        </Button>
        <Button type="submit" size="lg" loading={create.isPending || update.isPending}>
          {isNew ? 'Dodaj' : file ? 'Wgraj nową wersję' : 'Zapisz'}
        </Button>
      </FormActions>
    </Form>
  )
}

/** Ikona pozycji: podgląd, wybór obrazka i usunięcie (usunięcie obecnej ikony idzie przy zapisie, z „Przywróć”). */
function IconPicker({
  icon,
  currentIconId,
  onPick,
  onRemove,
}: {
  icon: File | null
  currentIconId: string | null
  onPick: (file: File | undefined) => void
  onRemove: () => void
}) {
  const input = useRef<HTMLInputElement>(null)
  // Podgląd wybranego pliku: adres tworzony raz na plik, zwalniany przy zmianie i zamknięciu okna.
  const preview = useMemo(() => (icon ? URL.createObjectURL(icon) : null), [icon])
  useEffect(() => () => (preview ? URL.revokeObjectURL(preview) : undefined), [preview])

  const src = preview ?? (currentIconId ? downloadIconUrl(currentIconId) : null)
  return (
    <div className="flex items-center gap-3 rounded-lg border border-dashed p-3">
      <input
        ref={input}
        type="file"
        accept={ICON_TYPES}
        className="hidden"
        onChange={(event) => {
          onPick(event.target.files?.[0])
          event.target.value = ''
        }}
      />
      <DownloadIcon src={src} />
      <div className="min-w-0 flex-1 text-sm">
        <div className="font-medium">Ikona (opcjonalnie)</div>
        <div className="truncate text-xs text-muted-foreground">
          {icon
            ? icon.name
            : src
              ? 'Widać ją na karcie programu.'
              : 'PNG, JPEG, WebP albo ICO, do 1 MB, najlepiej kwadrat.'}
        </div>
      </div>
      {src && (
        <Button type="button" variant="ghost" size="icon-sm" title="Usuń ikonę" onClick={onRemove}>
          <Trash2Icon />
        </Button>
      )}
      <Button type="button" variant="outline" onClick={() => input.current?.click()}>
        <ImageIcon />
        {src ? 'Zmień' : 'Wybierz'}
      </Button>
    </div>
  )
}
