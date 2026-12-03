import { useState } from 'react'

import { Form, FormActions } from '@/components/form'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { useCan } from '@/features/auth/api'
import { useSuppliers } from '@/features/documents/api'
import { AddSupplierForm, SupplierPicker } from '@/features/documents/SupplierPicker'
import type { Supplier } from '@/lib/types'

type Props = {
  storeId: string
  open: boolean
  onOpenChange: (open: boolean) => void
  saving: boolean
  onChoose: (supplier: Supplier) => void
}

/**
 * Dostawca samego pliku CADBEZP, gdy tabela nie ma ani faktury, ani wybranego dostawcy: bez niego plik nie ma numeru
 * dostawcy, więc artykuły nie miałyby na kogo przejść. Dostawca dokumentu się nie zmienia.
 */
export function ProductFileSupplierDialog({ open, onOpenChange, ...props }: Props) {
  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent className="gap-5 p-6 sm:max-w-xl">
        {open && <ProductFileSupplierBody {...props} onCancel={() => onOpenChange(false)} />}
      </DialogContent>
    </Dialog>
  )
}

function ProductFileSupplierBody({
  storeId,
  saving,
  onChoose,
  onCancel,
}: Omit<Props, 'open' | 'onOpenChange'> & { onCancel: () => void }) {
  const { data: suppliers } = useSuppliers(storeId)
  const canAddSupplier = useCan('SUPPLIERS', 'EDIT')
  const canAddInDocuments = useCan('DOCUMENTS', 'EDIT')
  const canAdd = canAddSupplier || canAddInDocuments
  const [adding, setAdding] = useState<string | null>(null)
  const [picked, setPicked] = useState<string | null>(null)
  const selected = suppliers?.find((supplier) => supplier.id === picked) ?? null

  if (adding != null) {
    return (
      <AddSupplierForm
        storeId={storeId}
        initialName={adding}
        onAdded={(supplier) => {
          setPicked(supplier.id)
          setAdding(null)
        }}
        onBack={() => setAdding(null)}
      />
    )
  }

  return (
    <Form
      onSubmit={(event) => {
        event.preventDefault()
        if (selected) onChoose(selected)
      }}
    >
      <DialogHeader>
        <DialogTitle className="text-lg">Dostawca pliku artykułów</DialogTitle>
        <DialogDescription>
          Tabela nie ma faktury ani wybranego dostawcy. Wybierz, na którego dostawcę przejdą artykuły z pliku.
        </DialogDescription>
      </DialogHeader>

      <SupplierPicker
        storeId={storeId}
        selectedId={picked}
        onSelect={setPicked}
        suggested={null}
        onAdd={canAdd ? setAdding : undefined}
        autoFocus
      />

      <FormActions>
        <Button type="button" variant="outline" size="lg" onClick={onCancel}>
          Anuluj
        </Button>
        <Button type="submit" size="lg" disabled={!selected} loading={saving}>
          Utwórz plik
        </Button>
      </FormActions>
    </Form>
  )
}
