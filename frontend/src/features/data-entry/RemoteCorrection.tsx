import { useAgentComputers } from '@/features/agent-macros/api'
import { RemoteMacroButton, RemoteMacroStatus, useRemoteMacro } from '@/features/agent-macros/RemoteMacro'
import { useCan } from '@/features/auth/api'

import { correctionArticleCode, type CorrectionMacroItem } from './correction-macro'
import type { CorrectionProtocolType } from './mercalys-macro'

/**
 * Korekta na komputerze sklepu (agent): serwer składa to samo makro co „Generuj makro”, ale bez pytania przed
 * „Zakończ”, bo przy komputerze nikt go nie zamknie. Wydruk wybiera się przed zleceniem. Stan zlecenia wraca po
 * odświeżeniu strony (zlecenie tej faktury albo, przy korekcie bonu bez faktury, ostatnia korekta).
 */
export function useRemoteCorrection(storeId: string, invoiceId: string | null, open: boolean) {
  const canRun = useCan('DATA_ENTRY', 'EDIT')
  const { data: computers = [] } = useAgentComputers(storeId, open && canRun)
  const remote = useRemoteMacro(storeId, {
    matches: (job) => job.kind === 'CORRECTION' && (invoiceId === null || job.reference === invoiceId),
  })
  const ready = canRun && computers.length > 0

  /** `supplierCode`: dostawca protokołu typu 10 (zwrot z bonu starszego niż półtora roku). */
  const run = (
    items: CorrectionMacroItem[],
    protocolType: CorrectionProtocolType,
    print: boolean,
    agentId?: string,
    supplierCode: string | null = null,
  ) =>
    remote.run({
      macro: 'correction',
      invoiceId,
      protocolType,
      supplierCode,
      print,
      confirmed: true,
      items: items.map((item) => ({
        bonNumber: item.bonNumber,
        code: correctionArticleCode(item),
        quantity: item.quantity,
        price: item.price,
        // Jak w makrze ze schowka: artykuł dopisany korektą i cena 0 na bonie nie mają na co czekać.
        waitForPrice: !item.added && item.bonPrice !== 0,
      })),
      agentId,
    })

  return { ...remote, computers, ready, run }
}

/** Stan zlecenia nad przyciskami okna. */
export function RemoteCorrectionStatus({ remote }: { remote: ReturnType<typeof useRemoteCorrection> }) {
  if (!remote.job) return null
  return <RemoteMacroStatus job={remote.job} onCancel={remote.cancel} onClose={remote.close} />
}

export function RemoteCorrectionButton({
  remote,
  disabled,
  onRun,
}: {
  remote: ReturnType<typeof useRemoteCorrection>
  disabled: boolean
  onRun: (agentId?: string) => void
}) {
  if (!remote.ready) return null
  return (
    <RemoteMacroButton
      computers={remote.computers}
      label="Wykonaj na komputerze sklepu"
      busy={remote.busy}
      disabled={disabled || remote.busy}
      onRun={onRun}
    />
  )
}
