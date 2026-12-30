/** „+48 600 100 200” → „tel:+48600100200”. */
export const telHref = (phone: string) => `tel:${phone.replace(/[^\d+]/g, '')}`
