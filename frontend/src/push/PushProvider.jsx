import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState } from 'react'
import {
  PushError, clearMatchBell, fetchPushConfig, fetchPushInbox, fetchPushMe, followClub, markInboxSeen, saveSubscription,
  savePreferences, sendTestPush, setMatchBell, unfollowClub,
} from '../api/push.js'
import { fetchClubs } from '../api/clubs.js'
import { helpSheetFor, isReceiving, matchBellRequest, matchBellWanted, newestInboxId, pushVisible } from '../utils/push.js'
import { askPermission, currentPermission, currentSubscription, deviceEnvironment, pushSupported, registerWorker, subscribe } from './browser.js'
import PushDialogs from './PushDialogs.jsx'

const PushContext = createContext({ available: false })

// One start per page: /me issues the device cookie, so it must never run twice in parallel (StrictMode included).
let started = null

async function start() {
  const config = await fetchPushConfig()
  // Hidden (push off, or a dry run): no /me, no device cookie, no service worker.
  if (!pushVisible(config)) return null
  const me = await fetchPushMe()
  if (!me.enabled) return null
  const state = {
    vapidKey: config.vapidPublicKey, permission: currentPermission(), subscribed: false,
    registered: me.registered, clubs: me.clubs, matches: me.matches, preferences: me.preferences, unread: me.unread,
  }
  if (!pushSupported()) return state
  await registerWorker()
  let subscription = await currentSubscription(state.vapidKey)
  const hasFollows = me.clubs.length > 0 || me.matches.some(bell => bell.enabled)
  // Silent repair, never a prompt: permission is already granted but the browser or the server lost the subscription
  // (or the VAPID key changed: subscribe() drops the old one first).
  if (state.permission === 'granted' && hasFollows && (!subscription || !me.registered)) {
    try {
      subscription = await subscribe(state.vapidKey)
      await saveSubscription(subscription.toJSON())
      state.registered = true
    } catch {
      subscription = null
    }
  }
  state.subscribed = Boolean(subscription)
  return state
}

function failureText(failure) {
  if (failure instanceof PushError) return failure.message
  return 'Không bật được thông báo trên trình duyệt này.'
}

export function PushProvider({ children }) {
  const [state, setState] = useState(null)
  const stateRef = useRef(null)
  stateRef.current = state
  const [pending, setPending] = useState({})
  const pendingRef = useRef({})
  const [dialog, setDialog] = useState(null)
  const [confirm, setConfirm] = useState(null)
  const [notice, setNotice] = useState('')
  const [clubNames, setClubNames] = useState(null)
  // The inbox as the server last sent it; null until loaded. ring counts arrivals (the bell rings on each).
  const [inbox, setInbox] = useState(null)
  const inboxRef = useRef(null)
  inboxRef.current = inbox
  const [ring, setRing] = useState(0)
  const inboxLoad = useRef(0)
  // While the box is open: ids that were unread when it opened (they stay green until it closes).
  const [fresh, setFresh] = useState(null)
  const freshRef = useRef(null)
  freshRef.current = fresh

  useEffect(() => {
    let live = true
    // After the first paint: the page never waits for push.
    const timer = setTimeout(() => {
      started ??= start()
      started.then(next => { if (live && next) setState(next) }).catch(() => {})
    }, 0)
    return () => { live = false; clearTimeout(timer) }
  }, [])

  const seenSent = useRef(null)
  const markSeen = useCallback(data => {
    const newest = newestInboxId(data)
    if (!newest || data.unread === 0) return
    setInbox(current => (current === data ? { ...current, unread: 0 } : current))
    if (seenSent.current === newest) return // once per newest message
    seenSent.current = newest
    markInboxSeen(newest).catch(() => { seenSent.current = null }) // the next load shows the count again
  }, [])

  /** Loads the inbox; a newer load wins. More unread than before: the bell rings. */
  const loadInbox = useCallback(() => {
    const load = ++inboxLoad.current
    fetchPushInbox().then(data => {
      if (load !== inboxLoad.current) return
      const before = inboxRef.current
      if (before && data.unread > before.unread) setRing(count => count + 1)
      if (freshRef.current) {
        // Open box: what arrives now is seen as it comes in; it stays green with the others until the box closes.
        const ids = new Set(freshRef.current)
        for (const match of data.matches) for (const item of match.items) if (!item.read) ids.add(item.id)
        setFresh(ids)
      }
      setInbox(data)
    }).catch(() => {})
  }, [])

  const loaded = Boolean(state)
  useEffect(() => {
    if (!loaded) return undefined
    loadInbox()
    // A message arriving while the page is open (the service worker tells the page), and a return to the tab.
    const onMessage = event => { if (event.data?.type === 'prismaxi:push') loadInbox() }
    const onVisible = () => { if (document.visibilityState === 'visible') loadInbox() }
    navigator.serviceWorker?.addEventListener('message', onMessage)
    document.addEventListener('visibilitychange', onVisible)
    return () => {
      navigator.serviceWorker?.removeEventListener('message', onMessage)
      document.removeEventListener('visibilitychange', onVisible)
    }
  }, [loaded, loadInbox])

  /** The box opens: everything unread is read now (count to 0); it stays green until the box closes. */
  const inboxOpened = useCallback(() => {
    const data = inboxRef.current
    const ids = new Set()
    for (const match of data?.matches ?? []) for (const item of match.items) if (!item.read) ids.add(item.id)
    setFresh(ids)
    if (data) markSeen(data)
  }, [markSeen])

  const inboxClosed = useCallback(() => {
    setFresh(null)
    const data = inboxRef.current
    if (!data) return
    if (data.unread > 0) markSeen(data) // arrived while the box was open
    setInbox(current => current && { ...current, unread: 0,
      matches: current.matches.map(match => ({ ...match, items: match.items.map(item => ({ ...item, read: true })) })) })
  }, [markSeen])

  useEffect(() => {
    if (!notice) return undefined
    const timer = setTimeout(() => setNotice(''), 4000)
    return () => clearTimeout(timer)
  }, [notice])

  const patch = useCallback(changes => setState(current => ({ ...current, ...changes })), [])

  const mark = useCallback((key, value) => {
    pendingRef.current = { ...pendingRef.current, [key]: value }
    setPending(pendingRef.current)
  }, [])
  const unmark = useCallback(key => {
    const next = { ...pendingRef.current }
    delete next[key]
    pendingRef.current = next
    setPending(next)
  }, [])

  const openDialog = useCallback((next, trigger) => setDialog({ ...next, trigger: trigger ?? null }), [])

  /**
   * Synchronous start of "turn something on". Returns null when a help sheet replaces the prompt, otherwise a
   * promise of whether the device now receives notifications. Permission is asked before any network await.
   */
  const gate = useCallback(trigger => {
    const current = stateRef.current
    const help = helpSheetFor(deviceEnvironment())
    if (help) {
      setDialog(open => ({ kind: 'help', help, trigger: open?.trigger ?? trigger ?? null }))
      return null
    }
    if (isReceiving(current)) return Promise.resolve(true)
    return askPermission().then(async permission => {
      patch({ permission })
      if (permission === 'denied') {
        setDialog(open => ({ kind: 'help', help: 'denied', trigger: open?.trigger ?? trigger ?? null }))
        return false
      }
      if (permission !== 'granted') return false // prompt dismissed: do nothing
      const subscription = await subscribe(current.vapidKey)
      await saveSubscription(subscription.toJSON())
      patch({ subscribed: true, registered: true })
      return true
    })
  }, [patch])

  /** Optimistic change of one control, locked while it is in flight; returns false when nothing started. */
  const run = useCallback((key, wanted, needsGate, trigger, work) => {
    if (key in pendingRef.current) return false
    let ready = Promise.resolve(true)
    if (needsGate) {
      ready = gate(trigger)
      if (!ready) return false
    }
    mark(key, wanted)
    ready
      .then(ok => (ok ? work() : undefined))
      .catch(failure => setNotice(failureText(failure)))
      .finally(() => unmark(key))
    return true
  }, [gate, mark, unmark])

  const follow = useCallback((clubId, trigger) => run(`club:${clubId}`, true, true, trigger, async () => {
    if (!stateRef.current.clubs.includes(clubId)) await followClub(clubId)
    setState(current => ({ ...current, clubs: current.clubs.includes(clubId) ? current.clubs : [...current.clubs, clubId] }))
  }), [run])

  const unfollow = useCallback(clubId => run(`club:${clubId}`, false, false, null, async () => {
    await unfollowClub(clubId)
    setState(current => ({ ...current, clubs: current.clubs.filter(id => id !== clubId) }))
  }), [run])

  const setMatch = useCallback((match, wanted, trigger) => run(`match:${match.id}`, wanted, wanted, trigger, async () => {
    const current = stateRef.current
    if (matchBellWanted(current, match) === wanted) return
    const request = matchBellRequest(match, current.clubs, wanted)
    if (request.method === 'DELETE') await clearMatchBell(match.id)
    else await setMatchBell(match.id, request.enabled)
    setState(now => {
      const others = now.matches.filter(bell => bell.fixtureId !== match.id)
      const bell = { fixtureId: match.id, enabled: request.enabled,
        home: { id: match.homeClubId, name: match.homeClub }, away: { id: match.awayClubId, name: match.awayClub } }
      return { ...now, matches: request.method === 'DELETE' ? others : [...others, bell] }
    })
  }), [run])

  const setPreference = useCallback((name, value) => run(`pref:${name}`, value, false, null, async () => {
    const inFlight = Object.fromEntries(Object.entries(pendingRef.current)
      .filter(([key]) => key.startsWith('pref:')).map(([key, on]) => [key.slice(5), on]))
    const next = { ...stateRef.current.preferences, ...inFlight, [name]: value }
    await savePreferences(next)
    setState(current => ({ ...current, preferences: { ...current.preferences, [name]: value } }))
  }), [run])

  const sendTest = useCallback(async () => {
    const notRegistered = 'Thiết bị này chưa nhận thông báo. Hãy bật chuông ở một trận hoặc theo dõi một đội trước.'
    if (!isReceiving(stateRef.current)) return { ok: false, message: notRegistered }
    try {
      await sendTestPush()
      return { ok: true, message: 'Đã gửi. Thông báo sẽ hiện sau vài giây.' }
    } catch (failure) {
      return { ok: false, message: failure.code === 'SUBSCRIPTION_REQUIRED' ? notRegistered : failureText(failure) }
    }
  }, [])

  const loadClubNames = useCallback(() => {
    if (clubNames) return
    fetchClubs('', undefined, 2026)
      .then(list => setClubNames(new Map(list.map(club => [club.id, club.name]))))
      .catch(() => {})
  }, [clubNames])

  const unread = inbox ? inbox.unread : state?.unread ?? 0
  const value = useMemo(() => ({
    available: Boolean(state), state, pending, clubNames, inbox, unread, ring, fresh,
    follow, unfollow, setMatch, setPreference, sendTest, gate, loadClubNames, inboxOpened, inboxClosed,
    /** A device that cannot receive gets the help sheet, unless it already has messages to read. */
    helpInstead: trigger => {
      const help = helpSheetFor(deviceEnvironment())
      if (!help || (inboxRef.current?.matches.length ?? 0) > 0) return false
      openDialog({ kind: 'help', help }, trigger)
      return true
    },
    askUnfollow: (club, trigger) => setConfirm({ ...club, trigger }),
  }), [state, pending, clubNames, inbox, unread, ring, fresh, follow, unfollow, setMatch, setPreference, sendTest, gate,
    loadClubNames, inboxOpened, inboxClosed, openDialog])

  return <PushContext.Provider value={value}>
    {children}
    {state && <PushDialogs dialog={dialog} confirm={confirm} onCloseDialog={() => setDialog(null)}
      onCloseConfirm={() => setConfirm(null)} />}
    {notice && <p className="push-notice" role="alert">{notice}</p>}
  </PushContext.Provider>
}

export function usePush() {
  return useContext(PushContext)
}
