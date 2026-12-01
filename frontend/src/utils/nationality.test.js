import { readFileSync } from 'node:fs'
import test from 'node:test'
import assert from 'node:assert/strict'
import { KNOWN_NATIONALITIES_2026, nationalityCode, nationalityLabel } from './nationality.js'

test('every known 2026 Premier League nationality maps to a valid flag-icons ISO code', () => {
  assert.ok(KNOWN_NATIONALITIES_2026.length >= 64)
  for (const country of KNOWN_NATIONALITIES_2026) {
    const code = nationalityCode(country)
    assert.ok(code, `Missing ISO code for nationality: ${country}`)
    assert.match(code, /^[a-z]{2}(-[a-z]{3})?$/, `Unexpected ISO format for ${country}: ${code}`)
    assert.ok(nationalityLabel(country).length > 0, `Missing label for ${country}`)
  }
})

test('special UK nations, aliases, and unknown nationalities behave as expected', () => {
  assert.equal(nationalityCode('England'), 'gb-eng')
  assert.equal(nationalityCode('Scotland'), 'gb-sct')
  assert.equal(nationalityCode('Wales'), 'gb-wls')
  assert.equal(nationalityCode('Northern Ireland'), 'gb-nir')
  assert.equal(nationalityCode('Ivory Coast'), 'ci')
  assert.equal(nationalityCode("Côte d'Ivoire"), 'ci')
  assert.equal(nationalityCode('DR Congo'), 'cd')
  assert.equal(nationalityCode('South Korea'), 'kr')
  assert.equal(nationalityCode('USA'), 'us')
  assert.equal(nationalityCode('Czechia'), 'cz')
  assert.equal(nationalityCode('Bosnia and Herzegovina'), 'ba')

  assert.equal(nationalityLabel('England'), 'Anh')
  assert.equal(nationalityLabel('Ivory Coast'), 'Bờ Biển Ngà')
  assert.equal(nationalityLabel("Côte d'Ivoire"), 'Bờ Biển Ngà')
  assert.equal(nationalityLabel('Wales'), 'Xứ Wales')
  assert.equal(nationalityLabel('Northern Ireland'), 'Bắc Ireland')
  assert.equal(nationalityLabel('Sweden'), 'Thụy Điển')

  // Unknown nationality returns null code and keeps original name
  assert.equal(nationalityCode('Atlantis'), null)
  assert.equal(nationalityCode(''), null)
  assert.equal(nationalityCode(null), null)
  assert.equal(nationalityLabel('Atlantis'), 'Atlantis')
  assert.equal(nationalityLabel(null), '')
})

test('FlagIcon component exposes aria-label and fallback when ISO code is missing', () => {
  const source = readFileSync(new URL('../components/FlagIcon.jsx', import.meta.url), 'utf8')
  assert.ok(source.includes('aria-label={label}'), 'FlagIcon must set aria-label')
  assert.ok(source.includes('title={label}'), 'FlagIcon must set title')
  assert.ok(source.includes('flag-icon-fallback'), 'FlagIcon must render fallback class when code is missing')
  assert.ok(source.includes("fi fi-${code}"), 'FlagIcon must use flag-icons SVG class')
})
