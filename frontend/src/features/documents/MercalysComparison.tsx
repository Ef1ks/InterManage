import { useState } from 'react'
import { FileSpreadsheetIcon, ScaleIcon, XIcon } from 'lucide-react'
import { toast } from 'sonner'

import { FileDropZone } from '@/components/FileDropZone'
import { FormActions } from '@/components/form'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { useMercalysComparison } from '@/features/documents/api'
import { ApiError } from '@/lib/api'

/** Tyle plików serwer przyjmuje w jednym porównaniu. */
const MAX_FILES = 20

const sameFile = (a: File, b: File) => a.name === b.name && a.size === b.size && a.lastModified === b.lastModified

/**
 * Raport zgodności z Mercalys: raporty dokumentów z Mercalys (też kilku sklepów) obok danych z aplikacji, linia po
 * linii, w jednym Excelu. Niczego nie zapisuje.
 */
export function MercalysComparison({ storeId }: { storeId: string }) {
  const [open, setOpen] = useState(false)
  const [files, setFiles] = useState<File[]>([])
  const [progress, setProgress] = useState('')
  const comparison = useMercalysComparison(storeId)

  const compare = () =>
    comparison.mutate(
      { files, onProgress: setProgress },
      {
        onSuccess: () => toast.success('Raport zgodności jest gotowy'),
        onError: (error) =>
          toast.error(error instanceof ApiError ? error.message : 'Nie udało się przygotować raportu zgodności'),
      },
    )

  return (
    <>
      <Button variant="outline" onClick={() => setOpen(true)}>
        <ScaleIcon />
        Zgodność z Mercalys
      </Button>
      <Dialog open={open} onOpenChange={setOpen}>
        <DialogContent className="gap-5 p-6 sm:max-w-2xl">
          <DialogHeader>
            <DialogTitle className="text-lg">Zgodność z Mercalys</DialogTitle>
            <DialogDescription>
              Wybierz raporty dokumentów (Wejścia/Wyjścia) z Mercalys, także kilku sklepów naraz. W jednym Excelu
              dostaniesz każdą linię raportu obok tej samej linii z aplikacji, zestawienie sklepów i listę różnic.
            </DialogDescription>
          </DialogHeader>
          <FileDropZone
            accept={['.xlsx', '.xlsm']}
            multiple
            className="min-h-28 py-5"
            title="Przeciągnij raporty z Mercalys albo kliknij"
            hint="Sklep i okres odczytamy z każdego raportu"
            onReject={(name) => toast.error(`${name}: wybierz raport zapisany w Excelu (.xlsx)`)}
            onFile={(file) =>
              setFiles((current) =>
                current.length >= MAX_FILES || current.some((item) => sameFile(item, file))
                  ? current
                  : [...current, file],
              )
            }
          />
          {files.length > 0 && (
            <ul className="divide-y rounded-xl border">
              {files.map((file, index) => (
                <li
                  key={`${file.name}-${file.size}-${file.lastModified}`}
                  className="flex items-center gap-3 px-3 py-2"
                >
                  <FileSpreadsheetIcon aria-hidden className="size-4 shrink-0 text-muted-foreground" />
                  <span className="min-w-0 flex-1 truncate text-sm">{file.name}</span>
                  <Button
                    variant="ghost"
                    size="icon-sm"
                    aria-label={`Usuń ${file.name} z listy`}
                    disabled={comparison.isPending}
                    onClick={() => setFiles((current) => current.filter((_, position) => position !== index))}
                  >
                    <XIcon />
                  </Button>
                </li>
              ))}
            </ul>
          )}
          {comparison.isPending && (
            <p role="status" className="text-sm text-muted-foreground">
              {progress}…
            </p>
          )}
          <FormActions>
            <Button loading={comparison.isPending} disabled={files.length === 0} onClick={compare}>
              Porównaj i pobierz Excel
            </Button>
          </FormActions>
        </DialogContent>
      </Dialog>
    </>
  )
}
