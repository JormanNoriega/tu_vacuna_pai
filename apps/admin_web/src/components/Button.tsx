import type { ButtonHTMLAttributes } from 'react'

type Variant = 'primary' | 'secondary'

export function Button({ variant = 'primary', className = '', ...rest }: ButtonHTMLAttributes<HTMLButtonElement> & { variant?: Variant }) {
  const styles =
    variant === 'primary'
      ? 'bg-primary text-white hover:bg-primary-hover disabled:opacity-60'
      : 'border border-line bg-surface text-ink hover:bg-canvas'
  return (
    <button
      type="button"
      className={`inline-flex items-center justify-center gap-2 rounded-md px-4 py-2 text-sm font-medium ${styles} ${className}`}
      {...rest}
    />
  )
}
