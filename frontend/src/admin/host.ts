/**
 * Czy strona jest otwarta pod adresem panelu administratora: admin.intermanage.pl, beta admin-beta.intermanage.pl
 * (certyfikat Cloudflare obejmuje tylko jeden poziom subdomen), lokalnie admin.lvh.me.
 */
export function isAdminHost(hostname = window.location.hostname) {
  return hostname.startsWith('admin.') || hostname.startsWith('admin-beta.')
}

/**
 * Adres panelu administratora dla bieżącej aplikacji sklepu: intermanage.pl → admin.intermanage.pl,
 * beta.intermanage.pl → admin-beta.intermanage.pl, lokalnie intermanage.lvh.me → admin.lvh.me (z tym samym portem).
 */
export function adminPanelUrl(location: Pick<Location, 'protocol' | 'hostname' | 'port'> = window.location) {
  const host = location.hostname
  const adminHost = host.startsWith('beta.')
    ? `admin-beta.${host.slice('beta.'.length)}`
    : host.endsWith('.lvh.me')
      ? 'admin.lvh.me'
      : `admin.${host}`
  return `${location.protocol}//${adminHost}${location.port ? `:${location.port}` : ''}/konta`
}
