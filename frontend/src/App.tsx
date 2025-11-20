import axios from "axios"
import type { ReactNode } from "react"
import { useCallback, useEffect, useRef, useState } from "react"

type TrackMeta = {
  title: string
  filename: string
  duration: number
}

type AlbumMeta = {
  album: string
  cover_url?: string
  tracks: TrackMeta[]
}

type PlayerStatus = {
  album: string | null
  track: string | null
  title: string | null
  position: number
  duration: number
  is_playing: boolean
  mode: "sequential" | "random"
  cover_url?: string | null
}

type TrackBufferEntry = {
  arrayBuffer?: ArrayBuffer
  audioBuffer?: AudioBuffer
  duration?: number
}

const MAX_TRACK_CACHE = 4
const STATUS_POLL_MS = 3000

const API_BASE = (import.meta.env.VITE_API_BASE ?? "").replace(/\/$/, "")

const api = axios.create({
  baseURL: API_BASE || undefined,
  timeout: 10_000,
})

const buildUrl = (path?: string | null) => {
  if (!path) return ""
  if (path.startsWith("http://") || path.startsWith("https://")) {
    return path
  }
  if (!API_BASE) {
    return path
  }
  return path.startsWith("/") ? `${API_BASE}${path}` : `${API_BASE}/${path}`
}

const formatTime = (seconds?: number | null) => {
  if (seconds === undefined || seconds === null || Number.isNaN(seconds)) {
    return "--:--"
  }
  const total = Math.floor(seconds)
  const mins = Math.floor(total / 60)
  const secs = (total % 60).toString().padStart(2, "0")
  return `${mins}:${secs}`
}

const classNames = (...classes: Array<string | undefined | null | false>) =>
  classes.filter(Boolean).join(" ")

const IconButton = ({
  label,
  onClick,
  children,
  disabled,
  active = false,
}: {
  label: string
  onClick: () => void
  children: ReactNode
  disabled?: boolean
  active?: boolean
}) => (
  <button
    type="button"
    onClick={onClick}
    disabled={disabled}
    aria-label={label}
    className={classNames(
      "rounded-full border border-transparent p-2 transition",
      active
        ? "bg-brand-500 text-white shadow"
        : "bg-white/90 text-slate-600 hover:text-slate-900 dark:bg-slate-800 dark:text-slate-200",
      disabled && "opacity-60 cursor-not-allowed"
    )}
  >
    {children}
  </button>
)

function App() {
  const [albums, setAlbums] = useState<AlbumMeta[]>([])
  const [selectedAlbum, setSelectedAlbum] = useState<string | null>(null)
  const [status, setStatus] = useState<PlayerStatus | null>(null)
  const [errorMessage, setErrorMessage] = useState<string | null>(null)
  const [isLoading, setIsLoading] = useState(true)
  const [mutatingAction, setMutatingAction] = useState<string | null>(null)
  const [isSeeking, setIsSeeking] = useState(false)
  const [seekValue, setSeekValue] = useState(0)
  const playbackUnlockedRef = useRef(false)
  const audioCtxRef = useRef<AudioContext | null>(null)
  const gainNodeRef = useRef<GainNode | null>(null)
  const trackCacheRef = useRef<Map<string, TrackBufferEntry>>(new Map())
  const cacheOrderRef = useRef<string[]>([])
  const currentTrackKeyRef = useRef<string | null>(null)
  const currentSourceRef = useRef<AudioBufferSourceNode | null>(null)
  const playbackRequestIdRef = useRef(0)
  const playbackAnchorRef = useRef<{
    trackKey: string
    startPosition: number
    contextStart: number
  } | null>(null)
  const pausedPositionRef = useRef<number | null>(null)
  const [darkMode, setDarkMode] = useState(() => window.matchMedia("(prefers-color-scheme: dark)").matches)
  const [isDocumentVisible, setIsDocumentVisible] = useState(() => !document.hidden)

  const getTrackKey = useCallback((album?: string | null, track?: string | null) => {
    return album && track ? `${album}::${track}` : null
  }, [])

  const touchCacheKey = useCallback((key: string) => {
    const order = cacheOrderRef.current
    const existingIndex = order.indexOf(key)
    if (existingIndex !== -1) {
      order.splice(existingIndex, 1)
    }
    order.push(key)
  }, [])

  const enforceCacheLimit = useCallback(
    (protectedKey?: string) => {
      const cache = trackCacheRef.current
      const order = cacheOrderRef.current
      if (order.length <= MAX_TRACK_CACHE) return

      for (let i = 0; i < order.length && order.length > MAX_TRACK_CACHE; i++) {
        const candidate = order[i]
        if (candidate === protectedKey || candidate === currentTrackKeyRef.current) {
          continue
        }
        cache.delete(candidate)
        order.splice(i, 1)
        i -= 1
      }

      while (order.length > MAX_TRACK_CACHE) {
        const fallback = order.shift()
        if (!fallback) break
        cache.delete(fallback)
      }
    },
    []
  )

  const stopCurrentSource = useCallback(() => {
    if (currentSourceRef.current) {
      try {
        currentSourceRef.current.stop()
      } catch {
        // ignore stopping errors
      }
      currentSourceRef.current.disconnect()
      currentSourceRef.current = null
    }
  }, [])

  const cancelPendingPlayback = useCallback(() => {
    playbackRequestIdRef.current += 1
  }, [])

  const resetPlaybackState = useCallback(() => {
    cancelPendingPlayback()
    playbackAnchorRef.current = null
    pausedPositionRef.current = null
    stopCurrentSource()
    if (audioCtxRef.current) {
      audioCtxRef.current.close().catch(() => undefined)
      audioCtxRef.current = null
      gainNodeRef.current = null
    }
  }, [cancelPendingPlayback, stopCurrentSource])

  const ensureAudioContext = useCallback(() => {
    if (!audioCtxRef.current) {
      const ctx = new AudioContext()
      const gain = ctx.createGain()
      gain.connect(ctx.destination)
      audioCtxRef.current = ctx
      gainNodeRef.current = gain
    }
    return audioCtxRef.current!
  }, [])

  const ensureTrackEntry = useCallback(
    async (album: string, track: string, durationHint?: number) => {
      const key = getTrackKey(album, track)
      if (!key) {
        return null
      }
      const cache = trackCacheRef.current
      let entry = cache.get(key)
      if (!entry) {
        entry = {}
        cache.set(key, entry)
      }
      touchCacheKey(key)
      if (!entry.audioBuffer) {
        if (!entry.arrayBuffer) {
          const encodedAlbum = encodeURIComponent(album)
          const encodedTrack = encodeURIComponent(track)
          const { data } = await api.get<ArrayBuffer>(
            `/api/tracks/${encodedAlbum}/${encodedTrack}`,
            {
              responseType: "arraybuffer",
            }
          )
          entry.arrayBuffer = data
          entry.duration = durationHint
        }
        const bufferData = entry.arrayBuffer
        if (!bufferData) {
          return null
        }
        const ctx = ensureAudioContext()
        const buffer = await ctx.decodeAudioData(bufferData.slice(0))
        entry.audioBuffer = buffer
        entry.duration = buffer.duration
        entry.arrayBuffer = undefined
      }
      enforceCacheLimit(key)
      return { key, entry }
    },
    [ensureAudioContext, enforceCacheLimit, getTrackKey, touchCacheKey]
  )

  const playBufferAt = useCallback(
    async (album: string, track: string, position: number, durationHint?: number) => {
      const requestId = ++playbackRequestIdRef.current
      const ctx = ensureAudioContext()
      const result = await ensureTrackEntry(album, track, durationHint)
      if (!result || !result.entry.audioBuffer) {
        return
      }
      if (requestId !== playbackRequestIdRef.current) {
        return
      }
      const { key, entry } = result
      const buffer = entry.audioBuffer!
      const clampedPosition = Math.max(0, Math.min(position, buffer.duration))
      stopCurrentSource()
      if (requestId !== playbackRequestIdRef.current) {
        return
      }
      const source = ctx.createBufferSource()
      source.buffer = buffer
      const destination = gainNodeRef.current ?? ctx.destination
      source.connect(destination)
      currentSourceRef.current = source
      if (ctx.state === "suspended") {
        await ctx.resume()
      }
      if (requestId !== playbackRequestIdRef.current) {
        stopCurrentSource()
        return
      }
      const startTime = ctx.currentTime + 0.02
      source.start(startTime, clampedPosition)
      playbackAnchorRef.current = {
        trackKey: key,
        startPosition: clampedPosition,
        contextStart: startTime,
      }
      pausedPositionRef.current = null
      setSeekValue(clampedPosition)
      source.onended = () => {
        if (requestId !== playbackRequestIdRef.current) {
          return
        }
        if (playbackAnchorRef.current?.trackKey === key) {
          playbackAnchorRef.current = null
          pausedPositionRef.current = entry.duration ?? buffer.duration
        }
        currentSourceRef.current = null
      }
    },
    [ensureAudioContext, ensureTrackEntry, stopCurrentSource]
  )

  const pausePlayback = useCallback(
    (position: number) => {
      cancelPendingPlayback()
      stopCurrentSource()
      playbackAnchorRef.current = null
      pausedPositionRef.current = position
      setSeekValue(position)
    },
    [cancelPendingPlayback, stopCurrentSource]
  )

  const attemptPlayback = useCallback(() => {
    const ctx = ensureAudioContext()
    if (ctx.state === "suspended") {
      return ctx.resume().then(() => {
        playbackUnlockedRef.current = true
      })
    }
    playbackUnlockedRef.current = true
    return Promise.resolve()
  }, [ensureAudioContext])

  const fetchAlbums = useCallback(async () => {
    try {
      const { data } = await api.get<AlbumMeta[]>("/api/albums")
      setAlbums(data)
      setErrorMessage(null)
    } catch {
      setErrorMessage("Unable to load the library. Please verify the Flask backend is running.")
    }
  }, [])

  const fetchStatus = useCallback(async () => {
    try {
      const { data } = await api.get<PlayerStatus>("/api/status")
      setStatus(data)
      setErrorMessage(null)
    } catch {
      setErrorMessage("Cannot reach the backend. Please check the service or your network.")
    }
  }, [])


  useEffect(() => {
    let mounted = true
    ;(async () => {
      setIsLoading(true)
      await Promise.all([fetchAlbums(), fetchStatus()])
      if (mounted) {
        setIsLoading(false)
      }
    })()
    return () => {
      mounted = false
    }
  }, [fetchAlbums, fetchStatus])

  useEffect(() => {
    if (!isDocumentVisible) return
    const interval = window.setInterval(fetchStatus, STATUS_POLL_MS)
    return () => window.clearInterval(interval)
  }, [fetchStatus, isDocumentVisible])

  useEffect(() => {
    if (isDocumentVisible) {
      void fetchStatus()
    }
  }, [fetchStatus, isDocumentVisible])

  useEffect(() => {
    if (!selectedAlbum && status?.album) {
      setSelectedAlbum(status.album)
    }
  }, [selectedAlbum, status])

  useEffect(() => {
    if (!selectedAlbum && albums.length) {
      setSelectedAlbum(albums[0].album)
    }
  }, [albums, selectedAlbum])

  useEffect(() => {
    const key = getTrackKey(status?.album, status?.track)
    if (!key || !status?.album || !status?.track) {
      currentTrackKeyRef.current = null
      resetPlaybackState()
      setSeekValue(0)
      return
    }
    if (currentTrackKeyRef.current === key) {
      return
    }
    currentTrackKeyRef.current = key
    resetPlaybackState()
    pausedPositionRef.current = status.position ?? 0
    setSeekValue(status.position ?? 0)
    ensureTrackEntry(status.album, status.track, status.duration).catch(() => {
      setErrorMessage("Failed to fetch audio data.")
    })
  }, [
    ensureTrackEntry,
    getTrackKey,
    resetPlaybackState,
    status?.album,
    status?.duration,
    status?.position,
    status?.track,
  ])

  useEffect(() => {
    if (!status || isSeeking) return
    if (!status.is_playing) {
      setSeekValue(status.position ?? 0)
    }
  }, [status, isSeeking])

  useEffect(() => {
    if (!status?.album || !status?.track) {
      return
    }
    const key = getTrackKey(status.album, status.track)
    if (!key) {
      return
    }
    const desiredPosition = status.position ?? 0
    const syncPlayback = async () => {
      if (!status.is_playing) {
        pausePlayback(desiredPosition)
        return
      }
      const ctx = audioCtxRef.current
      const anchor = playbackAnchorRef.current
      if (ctx && anchor && anchor.trackKey === key) {
        const elapsed = Math.max(0, ctx.currentTime - anchor.contextStart)
        const localPosition = anchor.startPosition + elapsed
        if (Math.abs(localPosition - desiredPosition) <= 0.5) {
          return
        }
      }
      await attemptPlayback()
      await playBufferAt(status.album!, status.track!, desiredPosition, status.duration)
    }
    void syncPlayback()
  }, [
    attemptPlayback,
    getTrackKey,
    pausePlayback,
    playBufferAt,
    status?.album,
    status?.duration,
    status?.is_playing,
    status?.position,
    status?.track,
  ])

  useEffect(() => {
    document.documentElement.classList.toggle("dark", darkMode)
  }, [darkMode])

  useEffect(() => {
    const handleVisibility = () => {
      setIsDocumentVisible(!document.hidden)
    }
    document.addEventListener("visibilitychange", handleVisibility)
    return () => {
      document.removeEventListener("visibilitychange", handleVisibility)
    }
  }, [])

  useEffect(() => {
    return () => {
      resetPlaybackState()
    }
  }, [resetPlaybackState])

  useEffect(() => {
    let frameId: number
    const updatePosition = () => {
      if (!isSeeking) {
        const ctx = audioCtxRef.current
        const anchor = playbackAnchorRef.current
        if (ctx && anchor && status?.is_playing) {
          const elapsed = Math.max(0, ctx.currentTime - anchor.contextStart)
          setSeekValue(anchor.startPosition + elapsed)
        } else if (!status?.is_playing && pausedPositionRef.current != null) {
          setSeekValue(pausedPositionRef.current)
        }
      }
      frameId = requestAnimationFrame(updatePosition)
    }
    frameId = requestAnimationFrame(updatePosition)
    return () => cancelAnimationFrame(frameId)
  }, [isSeeking, status?.is_playing])

  useEffect(() => {
    return () => {
      if (currentSourceRef.current) {
        try {
          currentSourceRef.current.stop()
        } catch {
          // ignore
        }
      }
    }
  }, [])
  useEffect(() => {
    if (playbackUnlockedRef.current) return
    const handleInteraction = () => {
      if (playbackUnlockedRef.current) {
        window.removeEventListener("pointerdown", handleInteraction)
        window.removeEventListener("keydown", handleInteraction)
        return
      }
      attemptPlayback()
        .then(() => {
          window.removeEventListener("pointerdown", handleInteraction)
          window.removeEventListener("keydown", handleInteraction)
        })
        .catch(() => undefined)
    }
    window.addEventListener("pointerdown", handleInteraction)
    window.addEventListener("keydown", handleInteraction)
    return () => {
      window.removeEventListener("pointerdown", handleInteraction)
      window.removeEventListener("keydown", handleInteraction)
    }
  }, [attemptPlayback])

  const sendCommand = useCallback(
    async (endpoint: string, payload?: Record<string, unknown>) => {
      if (mutatingAction) return
      setMutatingAction(endpoint)
      try {
        const { data } = await api.post<PlayerStatus>(endpoint, payload ?? {})
        setStatus(data)
        setErrorMessage(null)
      } catch {
        setErrorMessage("Action failed, please try again later.")
      } finally {
        setMutatingAction(null)
      }
    },
    [mutatingAction]
  )

  const togglePlay = () => {
    if (!status?.album || !status?.track) return
    if (status.is_playing) {
      const ctx = audioCtxRef.current
      const anchor = playbackAnchorRef.current
      let currentPosition = seekValue
      if (ctx && anchor) {
        const elapsed = Math.max(0, ctx.currentTime - anchor.contextStart)
        currentPosition = anchor.startPosition + elapsed
      }
      pausePlayback(currentPosition)
      sendCommand("/api/pause")
    } else {
      const resumePosition = pausedPositionRef.current ?? status.position ?? 0
      void attemptPlayback()
        .then(() => playBufferAt(status.album!, status.track!, resumePosition, status.duration))
        .catch(() => undefined)
      sendCommand("/api/play")
    }
  }

  const handleNext = () => {
    cancelPendingPlayback()
    pausedPositionRef.current = null
    playbackAnchorRef.current = null
    stopCurrentSource()
    setSeekValue(0)
    sendCommand("/api/next")
  }

  const handlePrevious = () => {
    cancelPendingPlayback()
    pausedPositionRef.current = null
    playbackAnchorRef.current = null
    stopCurrentSource()
    setSeekValue(0)
    sendCommand("/api/previous")
  }

  const toggleMode = () => {
    if (!status) return
    const mode = status.mode === "random" ? "sequential" : "random"
    sendCommand("/api/set_mode", { mode })
  }

  const handleSeekCommit = () => {
    setIsSeeking(false)
    pausePlayback(seekValue)
    sendCommand("/api/seek", { position: seekValue })
  }

  const handlePlayTrack = (albumName: string, filename: string) => {
    void attemptPlayback().catch(() => undefined)
    pausedPositionRef.current = null
    resetPlaybackState()
    sendCommand("/api/play_track", { album: albumName, filename })
  }

  const activeAlbum =
    albums.find((album) => album.album === selectedAlbum) ||
    (status?.album ? albums.find((album) => album.album === status.album) : undefined)

  const coverImage = buildUrl(status?.cover_url || activeAlbum?.cover_url)

  const duration = status?.duration ?? 0
  const currentPosition = seekValue

  const isBusy = Boolean(mutatingAction)

  return (
    <div className="flex min-h-screen flex-col bg-slate-100 text-slate-900 transition dark:bg-slate-900 dark:text-white">
      <header className="flex items-center justify-between gap-4 border-b border-slate-200 bg-white/90 px-6 py-4 shadow-sm backdrop-blur dark:border-slate-800 dark:bg-slate-900/80">
        <div>
          <p className="text-xs font-semibold uppercase tracking-widest text-brand-500">Live Radio</p>
          <h1 className="text-2xl font-semibold">Video Killed the Radio Star</h1>
        </div>
        <div className="flex items-center gap-3">
          {errorMessage && (
            <span className="rounded-full bg-red-100 px-3 py-1 text-sm text-red-600 dark:bg-red-500/20 dark:text-red-200">
              {errorMessage}
            </span>
          )}
          <button
            type="button"
            className="flex items-center gap-2 rounded-full border border-slate-200 bg-white px-4 py-2 text-sm font-medium shadow hover:bg-slate-50 dark:border-slate-700 dark:bg-slate-800"
            onClick={() => setDarkMode((prev) => !prev)}
          >
            {darkMode ? <SunIcon className="h-4 w-4" /> : <MoonIcon className="h-4 w-4" />}
            {darkMode ? "Light" : "Dark"}
          </button>
        </div>
      </header>

      <div className="flex flex-1 overflow-hidden">
        <aside className="hidden w-64 flex-shrink-0 border-r border-slate-200 bg-white/80 p-4 backdrop-blur lg:block dark:border-slate-800 dark:bg-slate-900/40">
          <div className="flex items-center justify-between">
            <h2 className="text-lg font-semibold">Albums</h2>
            <span className="text-xs text-slate-500">{albums.length}</span>
          </div>
          <div className="mt-4 space-y-2 overflow-y-auto pr-2">
            {albums.map((album) => {
              const isActive = album.album === selectedAlbum
              return (
                <button
                  key={album.album}
                  type="button"
                  onClick={() => setSelectedAlbum(album.album)}
                  className={classNames(
                    "flex w-full items-center gap-3 rounded-xl border px-3 py-2 text-left transition",
                    isActive
                      ? "border-brand-200 bg-brand-50 text-brand-700 dark:border-brand-500/40 dark:bg-brand-500/10"
                      : "border-transparent bg-white/70 hover:border-brand-100 dark:bg-slate-800/60"
                  )}
                >
                  <div className="h-12 w-12 overflow-hidden rounded-lg bg-slate-200 shadow-inner dark:bg-slate-700">
                    {album.cover_url ? (
                      <img
                        src={buildUrl(album.cover_url)}
                        alt={album.album}
                        className="h-full w-full object-cover"
                        loading="lazy"
                      />
                    ) : (
                      <div className="flex h-full w-full items-center justify-center text-xs text-slate-400">
                        No Cover
                      </div>
                    )}
                  </div>
                  <div className="flex-1">
                    <p className="font-medium leading-tight">{album.album}</p>
                    <p className="text-xs text-slate-500">{album.tracks.length} tracks</p>
                  </div>
                </button>
              )
            })}
            {!albums.length && !isLoading && (
              <p className="text-sm text-slate-500">No albums found yet. Place FLAC files inside the music directory.</p>
            )}
          </div>
        </aside>

        <main className="flex flex-1 flex-col overflow-hidden">
          <section className="flex-1 overflow-y-auto p-4 sm:p-6">
            <div className="rounded-3xl bg-white/90 p-6 shadow dark:bg-slate-800/60">
              <div className="flex flex-col gap-4 sm:flex-row sm:items-center sm:justify-between">
                <div>
                  <p className="text-xs uppercase tracking-[0.3em] text-brand-500">On Air</p>
                  <h2 className="text-2xl font-semibold">
                    {activeAlbum ? activeAlbum.album : isLoading ? "Loading..." : "Not selected"}
                  </h2>
                </div>
                <div className="flex items-center gap-3">
                  <IconButton label="Previous track" onClick={handlePrevious} disabled={isBusy || !status}>
                    <PrevIcon className="h-5 w-5" />
                  </IconButton>
                  <IconButton label={status?.is_playing ? "Pause" : "Play"} onClick={togglePlay} disabled={isBusy || !status}>
                    {status?.is_playing ? <PauseIcon className="h-6 w-6" /> : <PlayIcon className="h-6 w-6" />}
                  </IconButton>
                  <IconButton label="Next track" onClick={handleNext} disabled={isBusy || !status}>
                    <NextIcon className="h-5 w-5" />
                  </IconButton>
                  <IconButton
                    label="Toggle shuffle"
                    onClick={toggleMode}
                    disabled={isBusy || !status}
                    active={status?.mode === "random"}
                  >
                    {status?.mode === "random" ? (
                      <ShuffleIcon className="h-5 w-5" />
                    ) : (
                      <RepeatIcon className="h-5 w-5" />
                    )}
                  </IconButton>
                </div>
              </div>

              <div className="mt-6">
                {isLoading ? (
                  <div className="space-y-3">
                    {Array.from({ length: 6 }).map((_, idx) => (
                      <div key={idx} className="h-14 animate-pulse rounded-2xl bg-slate-200/80 dark:bg-slate-700/40" />
                    ))}
                  </div>
                ) : activeAlbum ? (
                  <div className="divide-y divide-slate-100 overflow-hidden rounded-2xl border border-slate-100 dark:divide-slate-700 dark:border-slate-700/50">
                    {activeAlbum.tracks.map((track) => {
                      const isCurrent = status?.album === activeAlbum.album && status?.track === track.filename
                      return (
                        <button
                          key={track.filename}
                          type="button"
                          onClick={() => handlePlayTrack(activeAlbum.album, track.filename)}
                          className={classNames(
                            "flex w-full items-center justify-between gap-4 px-4 py-3 text-left transition hover:bg-slate-50 dark:hover:bg-slate-700/40",
                            isCurrent && "bg-brand-50/80 text-brand-700 dark:bg-brand-500/20"
                          )}
                          disabled={isBusy}
                        >
                          <div>
                            <p className="text-sm font-medium">{track.title}</p>
                            <p className="text-xs text-slate-500">{track.filename}</p>
                          </div>
                          <div className="flex items-center gap-3 text-xs text-slate-500">
                            {isCurrent && (
                              <span className="rounded-full bg-brand-100 px-2 py-0.5 text-[10px] font-semibold uppercase tracking-widest text-brand-700 dark:bg-brand-500/30">
                                Now Playing
                              </span>
                            )}
                            <span>{formatTime(track.duration)}</span>
                          </div>
                        </button>
                      )
                    })}
                  </div>
                ) : (
                  <div className="rounded-2xl border border-dashed border-slate-300 p-10 text-center text-slate-500 dark:border-slate-700">
                    Select an album on the left to view its tracks.
                  </div>
                )}
              </div>
            </div>
          </section>
        </main>

        <aside className="hidden w-80 flex-shrink-0 border-l border-slate-200 bg-white/60 p-6 backdrop-blur xl:block dark:border-slate-800 dark:bg-slate-900/30">
          <div className="space-y-4">
            <div className="overflow-hidden rounded-3xl bg-slate-100 shadow-inner dark:bg-slate-800">
              {coverImage ? (
                <img src={coverImage} alt={status?.album ?? "Cover"} className="h-64 w-full object-cover" />
              ) : (
                <div className="flex h-64 w-full items-center justify-center bg-gradient-to-br from-brand-200/60 to-brand-500/20 text-sm text-brand-700">
                  Waiting for cover art
                </div>
              )}
            </div>
            <div>
              <p className="text-xs uppercase tracking-[0.3em] text-brand-500">Now Playing</p>
              <h3 className="mt-2 text-xl font-semibold">{status?.title ?? "Unavailable"}</h3>
              <p className="text-sm text-slate-500">{status?.album ?? "No album selected"}</p>
            </div>
            <dl className="space-y-3 text-sm">
              <div className="flex items-center justify-between">
                <dt className="text-slate-500">Mode</dt>
                <dd className="font-medium">{status?.mode === "random" ? "Shuffle" : "Sequential"}</dd>
              </div>
              <div className="flex items-center justify-between">
                <dt className="text-slate-500">Progress</dt>
                <dd className="font-mono text-sm">
                  {formatTime(currentPosition)} / {formatTime(duration)}
                </dd>
              </div>
            </dl>
          </div>
        </aside>
      </div>

      <footer className="border-t border-slate-200 bg-white/90 px-4 py-4 shadow-inner dark:border-slate-800 dark:bg-slate-900/80">
        <div className="mx-auto flex w-full max-w-5xl flex-col gap-3">
          <div className="flex flex-wrap items-center justify-between gap-3">
            <div>
              <p className="text-sm font-semibold">{status?.title ?? "Not playing"}</p>
              <p className="text-xs text-slate-500">{status?.album}</p>
            </div>
            <div className="flex gap-2">
              <IconButton label="Previous track" onClick={handlePrevious} disabled={isBusy || !status}>
                <PrevIcon className="h-4 w-4" />
              </IconButton>
              <IconButton label={status?.is_playing ? "Pause" : "Play"} onClick={togglePlay} disabled={isBusy || !status}>
                {status?.is_playing ? <PauseIcon className="h-5 w-5" /> : <PlayIcon className="h-5 w-5" />}
              </IconButton>
              <IconButton label="Next track" onClick={handleNext} disabled={isBusy || !status}>
                <NextIcon className="h-4 w-4" />
              </IconButton>
            </div>
          </div>
          <div className="flex items-center gap-3 text-xs text-slate-500">
            <span className="font-mono text-sm">{formatTime(currentPosition)}</span>
            <input
              type="range"
              min={0}
              max={duration || 0}
              step={1}
              value={Math.min(currentPosition, duration || 0)}
              disabled={!duration || isBusy}
              className="flex-1 accent-brand-500"
              onChange={(event) => {
                setIsSeeking(true)
                setSeekValue(Number(event.target.value))
              }}
              onPointerUp={handleSeekCommit}
              onKeyUp={(event) => {
                if (
                  [
                    "ArrowLeft",
                    "ArrowRight",
                    "ArrowUp",
                    "ArrowDown",
                    "Home",
                    "End",
                    "PageUp",
                    "PageDown",
                    "Enter",
                    " ",
                    "Spacebar",
                  ].includes(event.key)
                ) {
                  handleSeekCommit()
                }
              }}
            />
            <span className="font-mono text-sm">{formatTime(duration)}</span>
          </div>
        </div>
      </footer>

    </div>
  )
}

const PlayIcon = ({ className }: { className?: string }) => (
  <svg viewBox="0 0 24 24" fill="currentColor" className={className}>
    <path d="M7 4l14 8-14 8z" />
  </svg>
)

const PauseIcon = ({ className }: { className?: string }) => (
  <svg viewBox="0 0 24 24" fill="currentColor" className={className}>
    <path d="M6 4h4v16H6zM14 4h4v16h-4z" />
  </svg>
)

const NextIcon = ({ className }: { className?: string }) => (
  <svg viewBox="0 0 24 24" fill="currentColor" className={className}>
    <path d="M5 5l10 7-10 7zM17 5h2v14h-2z" />
  </svg>
)

const PrevIcon = ({ className }: { className?: string }) => (
  <svg viewBox="0 0 24 24" fill="currentColor" className={className}>
    <path d="M19 5L9 12l10 7zM5 5h2v14H5z" />
  </svg>
)

const ShuffleIcon = ({ className }: { className?: string }) => (
  <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.8" className={className}>
    <path d="M16 3h5v5" />
    <path d="M4 20l15-15" />
    <path d="M21 16v5h-5" />
    <path d="M15 15l6 6" />
    <path d="M4 4l5 5" />
  </svg>
)

const RepeatIcon = ({ className }: { className?: string }) => (
  <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.8" className={className}>
    <path d="M17 1l4 4-4 4" />
    <path d="M3 11V9a4 4 0 014-4h14" />
    <path d="M7 23l-4-4 4-4" />
    <path d="M21 13v2a4 4 0 01-4 4H3" />
  </svg>
)

const SunIcon = ({ className }: { className?: string }) => (
  <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.8" className={className}>
    <circle cx="12" cy="12" r="4" />
    <path d="M12 2v2m0 16v2M4.93 4.93l1.41 1.41m11.32 11.32l1.41 1.41M2 12h2m16 0h2m-3.07-7.07l-1.41 1.41M6.34 17.66l-1.41 1.41" />
  </svg>
)

const MoonIcon = ({ className }: { className?: string }) => (
  <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.8" className={className}>
    <path d="M21 12.79A9 9 0 1111.21 3a7 7 0 109.79 9.79z" />
  </svg>
)

export default App
