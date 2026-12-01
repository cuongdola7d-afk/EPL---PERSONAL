import { nationalityCode, nationalityLabel } from '../utils/nationality.js'
import './FlagIcon.css'

export function resolveFlagIconProps(nationality, size = 'sm', className = '') {
  const safeSize = size === 'md' || size === 'lg' ? size : 'sm'
  const code = nationalityCode(nationality)
  const label = nationalityLabel(nationality) || 'Không rõ quốc tịch'
  const baseClass = code
    ? `fi fi-${code} flag-icon flag-icon-${safeSize}`
    : `flag-icon flag-icon-${safeSize} flag-icon-fallback`
  return {
    code,
    label,
    className: className ? `${baseClass} ${className}` : baseClass,
  }
}

export default function FlagIcon({ nationality, size = 'sm', className = '' }) {
  const { label, className: fullClass } = resolveFlagIconProps(nationality, size, className)
  return (
    <span
      className={fullClass}
      role="img"
      title={label}
      aria-label={label}
    />
  )
}
