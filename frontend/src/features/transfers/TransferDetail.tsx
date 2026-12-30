import { useParams } from 'react-router'

import { BackLink } from '@/components/BackLink'
import { CopyButton } from '@/components/CopyButton'
import { FullPageMessage } from '@/components/FullPageMessage'
import { LoadingPanel } from '@/components/LoadingPanel'
import { Card } from '@/components/ui/card'
import { positions } from '@/features/assistant/transfer-notes'
import { useCan } from '@/features/auth/api'
import { IncomingProductionCards } from '@/features/deli-production/TransferProductionCards'
import { incomingTransferPrintPath, useIncomingTransfer } from '@/features/documents/api'
import { DocumentPrintMenu } from '@/features/documents/DocumentPrintMenu'
import { formatDocumentDate } from '@/features/documents/format'
import { TransferReceiptSection } from '@/features/documents/TransferReceipt'

import { type MovementId, useTransferMovement } from './api'
import { FilesMenu } from './FilesMenu'
import { isIssuer, MovementActions, MovementFacts, MovementLines, MovementStatusPill } from './MovementView'
import { PairNotice } from './PairDialog'
import { transferPaths } from './paths'

/** Jedna MM: stan, kto co zrobił, akcje i artykuły. `kind` mówi, czyje jest id w adresie. */
export function TransferDetail({ storeId, kind }: { storeId: string; kind: keyof MovementId }) {
  const { id = '' } = useParams()
  const movementId: MovementId = { noteId: null, documentId: null, receiptId: null, [kind]: id }
  const { data: movement, isPending, isError } = useTransferMovement(storeId, movementId)
  const seesDocuments = useCan('DOCUMENTS')

  if (isError) {
    return (
      <>
        <BackLink to={transferPaths.panel}>MM między sklepami</BackLink>
        <FullPageMessage
          title="Nie znaleziono MM"
          description="Mogła zostać anulowana w sklepie, który ją wydał."
          inline
        />
      </>
    )
  }
  if (isPending) return <LoadingPanel className="h-72 rounded-xl" />

  const issuer = isIssuer(movement, storeId)
  return (
    <>
      <BackLink to={issuer ? transferPaths.issued : transferPaths.panel}>MM między sklepami</BackLink>
      <div className="mb-4 grid gap-3">
        <div className="grid gap-1">
          <h2 className="flex flex-wrap items-center gap-x-3 gap-y-1 text-xl font-semibold tracking-tight">
            {movement.receiptId && issuer
              ? `Przyjęta w ${movement.toStore}`
              : issuer
                ? `Wydana do ${movement.toStore}`
                : `Od ${movement.fromStore}`}
            <MovementStatusPill movement={movement} />
          </h2>
          <p className="text-sm text-muted-foreground tabular-nums">
            {movement.number}
            <CopyButton
              value={movement.number}
              label={`Kopiuj numer ${movement.number}`}
              className="mx-1 align-middle"
            />
            · {formatDocumentDate(movement.date)} · {positions(movement.lines.length)}
            {movement.issue?.by && ` · ${movement.issue.by}`}
          </p>
        </div>
        <PairNotice storeId={storeId} movement={movement} />
        <MovementFacts movement={movement} />
        <div className="flex flex-wrap items-center gap-2">
          <MovementActions storeId={storeId} movement={movement} />
          <FilesMenu storeId={storeId} movement={movement} />
          {!issuer && seesDocuments && movement.transferId && (
            <PricedPrint storeId={storeId} transferId={movement.transferId} />
          )}
        </div>
      </div>
      {!issuer && seesDocuments && movement.transferId && (
        <>
          {/* Zaległa zamknięta opisem nie ma dokumentu, więc nie ma czego przypinać. */}
          {!movement.receipts.some(({ note }) => note) && (
            <OwnDocument storeId={storeId} transferId={movement.transferId} />
          )}
          <IncomingProductionCards storeId={storeId} transferId={movement.transferId} />
        </>
      )}
      <Card className="overflow-hidden py-0">
        <MovementLines storeId={storeId} movement={movement} />
      </Card>
    </>
  )
}

/** Dokument z cenami i nomenklaturą, dopiero gdy przyjęcie jest wprowadzone: wcześniej zdradzałby ilości. */
function PricedPrint({ storeId, transferId }: { storeId: string; transferId: string }) {
  const { data: transfer } = useIncomingTransfer(storeId, transferId)
  if (!transfer?.enteredAt) return null
  return (
    <DocumentPrintMenu
      path={(format) => incomingTransferPrintPath(storeId, transfer.id, format)}
      number={transfer.number}
      size="default"
    />
  )
}

/** Przyjęcie z Mercalys przypina się samo; ręcznie tylko wtedy, gdy MM weszła poza aplikacją. */
function OwnDocument({ storeId, transferId }: { storeId: string; transferId: string }) {
  const { data: transfer } = useIncomingTransfer(storeId, transferId)
  if (!transfer || (!transfer.enteredAt && !transfer.receipt)) return null
  return <TransferReceiptSection storeId={storeId} transfer={transfer} />
}
