import { useEffect, useRef, useState } from 'react'
import { fetchLiveMatches } from '../api/liveStream.js'
import { createFeaturedLivePoller } from '../utils/clubFeaturedLive.js'

/**
 * Live state of one featured match without an SSE connection (see createFeaturedLivePoller). Disabled: no timer,
 * no request, null. The poller is dropped when the page unmounts or `enabled` turns off (club or season change
 * passes a new match, which resets the state).
 */
export function useFeaturedLiveScore(match, enabled) {
  const [state, setState] = useState(null)
  const pollerRef = useRef(null)

  useEffect(() => {
    if (!enabled) {
      setState(null)
      return undefined
    }
    const poller = createFeaturedLivePoller({
      fetchList: fetchLiveMatches,
      onLiveState: (fixtureId, liveState) => setState({ fixtureId, liveState }),
    })
    pollerRef.current = poller
    return () => {
      poller.stop()
      if (pollerRef.current === poller) pollerRef.current = null
    }
  }, [enabled])

  const matchId = match?.id
  const matchStatus = match?.status
  const kickoffUtc = match?.kickoffUtc
  useEffect(() => {
    if (enabled) pollerRef.current?.update(match ?? null)
    // The poller only needs the fields below; a new match object with the same values changes nothing.
  }, [enabled, matchId, matchStatus, kickoffUtc])

  return state && match && state.fixtureId === match.id ? state.liveState : null
}
