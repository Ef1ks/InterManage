import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { NoteView } from '@/features/assistant/TransferNotePanel'

/** Szkic przyjęcia albo poprawy MM w oknie: te same pozycje i zatwierdzenie co u asystenta. */
export function TransferNoteDialog({
  storeId,
  noteId,
  title,
  onClose,
}: {
  storeId: string
  noteId: string | null
  title: string
  onClose: () => void
}) {
  return (
    <Dialog open={noteId !== null} onOpenChange={(open) => !open && onClose()}>
      <DialogContent className="flex max-h-[min(90dvh,52rem)] flex-col gap-0 overflow-hidden p-0 sm:max-w-3xl">
        <DialogHeader className="border-b px-4 py-3 pr-12 sm:px-5">
          <DialogTitle>{title}</DialogTitle>
          <DialogDescription className="sr-only">Pozycje MM do sprawdzenia i zatwierdzenia</DialogDescription>
        </DialogHeader>
        {noteId && <NoteView key={noteId} storeId={storeId} id={noteId} />}
      </DialogContent>
    </Dialog>
  )
}
