import type { ComponentProps } from 'react'
import { SheetIcon } from 'lucide-react'
import { Link } from 'react-router'

import { Button } from '@/components/ui/button'
import { useCan } from '@/features/auth/api'
import { TOOL_ROUTES } from '@/features/tools/categories'

/** Parametr adresu wprowadzania danych z id przyjęcia PZ, które strona ma od razu otworzyć. */
export const DELIVERY_PARAM = 'bon'

export const dataEntryDeliveryPath = (documentId: string) =>
  `${TOOL_ROUTES.DATA_ENTRY.path}?${DELIVERY_PARAM}=${encodeURIComponent(documentId)}`

/**
 * Przycisk przy bonie PZ w raportach: otwiera przyjęcie we wprowadzaniu danych. Strona wczytuje fakturę KSeF bonu (z niej
 * zmiana cen, korekta bonu, etykiety), a bez faktury wstawia artykuły z bonu z ilością i ceną zakupu po korektach.
 * Tylko dla przyjęcia z bieżącego sklepu; bez `DATA_ENTRY` przycisku nie ma.
 */
export function OpenDeliveryInDataEntry({
  documentId,
  label = 'Bon do wprowadzania danych',
  variant = 'outline',
  size = 'sm',
  className,
}: {
  documentId: string
  label?: string | null
  variant?: ComponentProps<typeof Button>['variant']
  size?: ComponentProps<typeof Button>['size']
  className?: string
}) {
  const canEnterData = useCan('DATA_ENTRY')
  if (!canEnterData) return null
  const title = 'Otwórz bon we wprowadzaniu danych: faktura do zmiany cen i korekty, a bez faktury artykuły z bonu'
  return (
    <Button
      variant={variant}
      size={size}
      nativeButton={false}
      render={<Link to={dataEntryDeliveryPath(documentId)} />}
      title={title}
      aria-label={label ? undefined : title}
      className={className}
    >
      <SheetIcon />
      {label}
    </Button>
  )
}
