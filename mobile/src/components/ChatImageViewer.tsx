import { PhotoViewer } from '@/components/PhotoViewer'
import { imageSource } from '@/lib/api'
import { chatImagePath } from '@/lib/chat'
import type { ChatAttachment } from '@/lib/types'

/** Zdjęcie z czatu na cały ekran. */
export function ImageViewer({ attachment, onClose }: { attachment: ChatAttachment | null; onClose: () => void }) {
  return (
    <PhotoViewer
      source={attachment ? imageSource(chatImagePath(attachment.id)) : null}
      title={attachment?.fileName ?? ''}
      onClose={onClose}
    />
  )
}
