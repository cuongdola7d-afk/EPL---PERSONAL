import { useEffect, useState } from 'react'

const LIVE_CLOCK_TICK_MS = 5000

// The displayed minute only moves between server updates while the match is LIVE and not standing at 45'/90'.
export function isLiveMinuteTicking(liveState) {
  return liveState?.status === 'LIVE' &&
    Number.isInteger(liveState.minute) &&
    liveState.minute > 0 &&
    liveState.minute !== 45 &&
    liveState.minute !== 90
}

/** Current time for live minute labels; re-renders every few seconds only while the minute can advance. */
export function useLiveClock(liveState) {
  const isTicking = isLiveMinuteTicking(liveState)
  const [nowMs, setNowMs] = useState(() => Date.now())

  useEffect(() => {
    setNowMs(Date.now())
    if (!isTicking) {
      return undefined
    }
    const timer = setInterval(() => {
      setNowMs(Date.now())
    }, LIVE_CLOCK_TICK_MS)
    return () => clearInterval(timer)
  }, [isTicking, liveState?.minute, liveState?.updatedAt, liveState?.minuteUpdatedAt])

  return nowMs
}
