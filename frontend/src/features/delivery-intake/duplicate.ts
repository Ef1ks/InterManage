import type { DeliveryDuplicate } from '@/lib/types'

const duplicateDate = new Intl.DateTimeFormat('pl-PL', {
  day: 'numeric',
  month: 'short',
  hour: '2-digit',
  minute: '2-digit',
})

/** Opis drugiego zgłoszenia tego samego dokumentu: kto i kiedy, i jak daleko jest tamta dostawa. */
export function duplicateText(duplicate: DeliveryDuplicate) {
  const state = duplicate.entered
    ? 'jest już wprowadzona'
    : duplicate.invoiceNumber
      ? `ma fakturę ${duplicate.invoiceNumber}`
      : 'zgłoszona wcześniej'
  return `ten sam dokument zgłosił(a) ${duplicate.createdBy}, ${duplicateDate.format(new Date(duplicate.createdAt))}; tamta dostawa ${state}`
}
