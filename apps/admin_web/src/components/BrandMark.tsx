/** Icono de la app (el mismo de apps/mobile/assets/icon.png), servido desde public/. */
export function BrandMark({ size = 'md' }: { size?: 'md' | 'lg' }) {
  const box = size === 'lg' ? 'size-12 rounded-xl' : 'size-9 rounded-lg'
  return <img src="/icon-192.png" alt="" aria-hidden className={`shrink-0 bg-white shadow-sm ring-1 ring-line ${box}`} />
}
