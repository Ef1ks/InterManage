import { toast } from 'sonner'

import { ApiError } from '@/lib/api'

/** Komunikat serwera, a przy braku sieci zdanie o tym, co się nie udało. */
export function showError(fallback: string) {
  return (error: unknown) => void toast.error(error instanceof ApiError ? error.message : fallback)
}
