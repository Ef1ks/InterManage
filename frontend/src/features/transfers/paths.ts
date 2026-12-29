import { TOOL_ROUTES } from '@/features/tools/categories'

import type { MovementId } from './api'

const base = TOOL_ROUTES.TRANSFERS.path

export const transferPaths = {
  /** Panel z MM przychodzącymi, `widok=wydane` pokazuje wydane. */
  panel: base,
  issued: `${base}?widok=wydane`,
  report: `${base}/raport`,
  /** Jedna MM: z aplikacji, z raportu dokumentów albo samo przyjęcie. */
  movement: ({ noteId, documentId, receiptId }: MovementId) =>
    noteId ? `${base}/mm/${noteId}` : documentId ? `${base}/dokument/${documentId}` : `${base}/przyjecie/${receiptId}`,
}
