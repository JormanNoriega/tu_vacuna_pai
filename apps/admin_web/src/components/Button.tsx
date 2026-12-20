import type { ButtonHTMLAttributes } from 'react'

type Variant = 'primary' | 'secondary'

const styles: Record<Variant, string> = {
  primary: 'bg-primary text-white hover:bg-primary-hover active:bg-primary-hover',
  secondary: 'border border-line-strong bg-surface text-ink hover:border-primary/40 hover:bg-primary-soft/60',
}

export function Button({ variant = 'primary', className = '', ...rest }: ButtonHTMLAttributes<HTMLButtonElement> & { variant?: Variant }) {
  return (
    <button
      type="button"
      className={`inline-flex items-center justify-center gap-2 whitespace-nowrap h-10 rounded-lg px-4 text-sm font-semibold transition-colors duration-100 disabled:cursor-not-allowed disabled:opacity-55 ${styles[variant]} ${className}`}
      {...rest}
    />
  )
}
