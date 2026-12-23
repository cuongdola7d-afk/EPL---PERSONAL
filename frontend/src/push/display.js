// What a control shows: the optimistic wish while its request is in flight, otherwise the real state.
import { clubBellOn, matchBellOn } from '../utils/push.js'

export function clubOn(push, clubId) {
  return push.pending[`club:${clubId}`] ?? clubBellOn(push.state, clubId)
}

export function matchOn(push, match) {
  return push.pending[`match:${match.id}`] ?? matchBellOn(push.state, match)
}
