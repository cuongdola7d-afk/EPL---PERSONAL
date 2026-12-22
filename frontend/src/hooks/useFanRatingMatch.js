import { useCallback, useEffect, useRef, useState } from 'react'
import { fetchFanMatch } from '../api/fanRatings.js'
import { fanTabVisible } from '../utils/fanRating.js'

/**
 * API 1 of "Fan chấm điểm" for one 2026 match. Re-read when `refreshKey` changes (tab opened,
 * sign-in or sign-out). Any failure hides the tab; it never redirects to the login page.
 */
export function useFanRatingMatch(matchId, enabled, refreshKey) {
  const [view, setView] = useState(null)
  const latest = useRef(0)

  const reload = useCallback(async signal => {
    const request = ++latest.current
    try {
      const data = await fetchFanMatch(matchId, signal)
      if (request === latest.current) setView(data)
      return data
    } catch (error) {
      if (error?.name === 'AbortError') throw error
      if (request === latest.current) setView(null)
      return null
    }
  }, [matchId])

  useEffect(() => {
    if (!enabled) {
      setView(null)
      return undefined
    }
    const controller = new AbortController()
    reload(controller.signal).catch(() => {})
    return () => controller.abort()
  }, [enabled, reload, refreshKey])

  const updateClub = useCallback(club => {
    setView(previous => previous?.clubs
      ? { ...previous, clubs: previous.clubs.map(item => item.clubId === club.clubId ? club : item) }
      : previous)
  }, [])

  return { view: fanTabVisible(view) ? view : null, reload, updateClub }
}
