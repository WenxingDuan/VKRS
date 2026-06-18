import { type FormEvent, type ReactNode, useEffect, useMemo, useRef, useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import {
  Clock3,
  Disc3,
  FileAudio,
  KeyRound,
  ListMusic,
  Loader2,
  Lock,
  Pause,
  Play,
  Radio,
  RotateCw,
  Shuffle,
  SkipBack,
  SkipForward,
  Users,
  Volume2,
  Wifi,
  WifiOff
} from "lucide-react";
import {
  ApiError,
  api,
  apiUrl,
  clearControlToken,
  hasControlToken,
  setControlToken,
  type Album,
  type PlaybackMode,
  type StationSnapshot,
  type Track
} from "./api/client";
import { subscribeToStation, type StationConnectionState } from "./events/stationEvents";
import { detectAudioSupport } from "./audio/AudioEngine";
import { useAudioSync } from "./hooks/useAudioSync";

const STATION_ID = "main";
const stationQueryKey = ["station", STATION_ID] as const;

export default function App() {
  const queryClient = useQueryClient();
  const [selectedAlbumId, setSelectedAlbumId] = useState<string | null>(null);
  const [connectionState, setConnectionState] = useState<StationConnectionState>("connecting");
  const [eventErrorCount, setEventErrorCount] = useState(0);
  const [controlPassword, setControlPasswordValue] = useState("");
  const [controlDialogOpen, setControlDialogOpen] = useState(false);
  const [controlAuthError, setControlAuthError] = useState<string | null>(null);
  const [controlAuthorized, setControlAuthorized] = useState(() => hasControlToken());
  const [stationListenerCount, setStationListenerCount] = useState(0);
  const [serverOffsetMs, setServerOffsetMs] = useState<number | null>(null);
  const [lastSnapshotAt, setLastSnapshotAt] = useState<number | null>(null);
  const pendingControlAction = useRef<(() => void) | null>(null);

  const systemQuery = useQuery({
    queryKey: ["system"],
    queryFn: api.systemStatus
  });
  const albumsQuery = useQuery({
    queryKey: ["albums"],
    queryFn: api.listAlbums
  });
  const scanStatusQuery = useQuery({
    queryKey: ["scan-status"],
    queryFn: api.scanStatus,
    refetchInterval: (query) => (query.state.data?.scanning ? 1000 : false)
  });
  const stationQuery = useQuery({
    queryKey: stationQueryKey,
    queryFn: () => api.stationStatus(STATION_ID)
  });

  const albums = albumsQuery.data ?? [];
  const station = stationQuery.data ?? null;
  const selectedAlbum = albums.find((album) => album.id === selectedAlbumId) ?? albums[0] ?? null;
  const currentAlbum = station?.track ? albums.find((album) => album.id === station.track?.albumId) ?? null : null;
  const currentCoverUrl = station?.track?.coverUrl ?? currentAlbum?.coverUrl ?? null;
  const totalTracks = albums.reduce((sum, album) => sum + album.trackCount, 0);
  const { audioState, unlockAudio } = useAudioSync(station);
  const nowPosition = useDisplayPosition(station, audioState.currentTime, audioState.paused || audioState.locked);
  const [scrubPosition, setScrubPosition] = useState<number | null>(null);
  const displayPosition = scrubPosition ?? nowPosition;
  const duration = station?.track?.durationSeconds ?? audioState.duration;
  const controlAuthRequired = systemQuery.data?.controlAuthRequired ?? false;
  const displayListenerCount = stationListenerCount || station?.listenerCount || 0;
  const audioSupport = useMemo(() => detectAudioSupport(station?.track?.mimeType), [station?.track?.mimeType]);

  useEffect(() => {
    const preferredAlbumId = station?.track?.albumId ?? albums[0]?.id ?? null;
    if (!selectedAlbumId && preferredAlbumId) {
      setSelectedAlbumId(preferredAlbumId);
    }
  }, [albums, selectedAlbumId, station?.track?.albumId]);

  useEffect(() => {
    const subscription = subscribeToStation(
      STATION_ID,
      (snapshot) => {
        setStationListenerCount(snapshot.listenerCount);
        setServerOffsetMs(snapshot.serverTimeEpochMillis - Date.now());
        setLastSnapshotAt(Date.now());
        queryClient.setQueryData<StationSnapshot>(stationQueryKey, (current) => {
          if (current && current.version > snapshot.version) {
            return current;
          }
          return snapshot;
        });
      },
      setStationListenerCount,
      setConnectionState,
      () => setEventErrorCount((count) => count + 1)
    );
    return subscription.close;
  }, [queryClient]);

  const openControlDialog = (message: string | null = null) => {
    setControlPasswordValue("");
    setControlAuthError(message);
    setControlDialogOpen(true);
  };

  const runProtected = (action: () => void) => {
    if (controlAuthRequired && !hasControlToken()) {
      pendingControlAction.current = action;
      openControlDialog();
      return;
    }
    pendingControlAction.current = action;
    action();
  };

  const handleControlError = (error: Error) => {
    if (isUnauthorizedError(error)) {
      clearControlToken();
      setControlAuthorized(false);
      openControlDialog("密码不正确或已经失效");
    }
  };

  const commandMutation = useMutation({
    mutationFn: (command: () => Promise<StationSnapshot>) => command(),
    onSuccess: (snapshot) => {
      setControlAuthorized(controlAuthRequired && hasControlToken());
      queryClient.setQueryData(stationQueryKey, snapshot);
    },
    onError: handleControlError
  });

  const scanMutation = useMutation({
    mutationFn: api.rescan,
    onSuccess: () => {
      setControlAuthorized(controlAuthRequired && hasControlToken());
      void queryClient.invalidateQueries({ queryKey: ["albums"] });
      void queryClient.invalidateQueries({ queryKey: ["scan-status"] });
      void queryClient.invalidateQueries({ queryKey: stationQueryKey });
    },
    onError: handleControlError
  });

  const runCommand = (command: () => Promise<StationSnapshot>) => {
    runProtected(() => commandMutation.mutate(command));
  };

  const commandErrorMessage = commandMutationErrorMessage(commandMutation.error);

  const submitControlPassword = (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    const password = controlPassword.trim();
    if (!password) {
      setControlAuthError("请输入控制密码");
      return;
    }

    setControlToken(password);
    setControlAuthorized(true);
    setControlDialogOpen(false);
    setControlAuthError(null);
    setControlPasswordValue("");

    const action = pendingControlAction.current;
    if (action) {
      action();
    }
  };

  const cancelControlPassword = () => {
    pendingControlAction.current = null;
    setControlDialogOpen(false);
    setControlAuthError(null);
    setControlPasswordValue("");
  };

  const seekTo = (positionSeconds: number) => {
    const clamped = clamp(positionSeconds, 0, Math.max(duration, 0));
    setScrubPosition(null);
    runCommand(() => api.seek(STATION_ID, clamped));
  };

  const commandPending = commandMutation.isPending;
  const empty = !albumsQuery.isLoading && albums.length === 0;

  return (
    <div className="app-shell">
      <header className="topbar">
        <div className="brand">
          <Radio size={24} aria-hidden="true" />
          <div>
            <h1>VKRS</h1>
            <span>{systemQuery.data?.defaultStationId ?? STATION_ID}</span>
          </div>
        </div>
        <div className="topbar-actions">
          <StatusPill state={connectionState} errorCount={eventErrorCount} />
          <ControlPill
            required={controlAuthRequired}
            authorized={controlAuthorized}
            onForget={() => {
              clearControlToken();
              setControlAuthorized(false);
            }}
          />
          <button
            className="text-button"
            type="button"
            onClick={() => runProtected(() => scanMutation.mutate())}
            disabled={scanMutation.isPending || scanStatusQuery.data?.scanning}
          >
            <RotateCw size={16} className={scanMutation.isPending || scanStatusQuery.data?.scanning ? "spin" : ""} />
            扫描
          </button>
        </div>
      </header>

      <main className="workspace">
        <aside className="album-rail" aria-label="专辑">
          <div className="panel-heading">
            <ListMusic size={18} aria-hidden="true" />
            <span>曲库</span>
            <strong>{totalTracks}</strong>
          </div>
          <div className="album-list">
            {albumsQuery.isLoading ? (
              <LoadingRows />
            ) : empty ? (
              <EmptyState />
            ) : (
              albums.map((album) => (
                <AlbumButton
                  key={album.id}
                  album={album}
                  selected={album.id === selectedAlbum?.id}
                  onSelect={() => setSelectedAlbumId(album.id)}
                />
              ))
            )}
          </div>
        </aside>

        <section className="track-panel" aria-label="曲目">
          <div className="section-title">
            <div>
              <h2>{selectedAlbum?.title ?? "曲目"}</h2>
              <p>{selectedAlbum?.albumArtist ?? scanStatusText(scanStatusQuery.data?.lastTrackCount ?? totalTracks)}</p>
            </div>
            {scanStatusQuery.data?.scanning ? <Loader2 className="spin muted-icon" size={20} /> : <Disc3 className="muted-icon" size={20} />}
          </div>

          <div className="track-list">
            {selectedAlbum?.tracks.map((track) => (
              <TrackRow
                key={track.id}
                track={track}
                current={station?.track?.id === track.id}
                disabled={commandPending}
                onPlay={() => runCommand(() => api.playTrack(STATION_ID, track.id))}
              />
            ))}
          </div>
        </section>

        <aside className="now-panel" aria-label="当前播放">
          <CoverArt title={station?.track?.albumTitle ?? "VKRS"} coverUrl={currentCoverUrl} large />
          <div className="now-copy">
            <span className="eyebrow">正在播放</span>
            <h2>{station?.track?.title ?? "未选择曲目"}</h2>
            <p>{station?.track?.albumTitle ?? "等待曲库扫描"}</p>
          </div>
          <div className="timeline-stats">
            <Stat icon={<Users size={15} />} label="监听" value={`${displayListenerCount}`} />
            <Stat label="版本" value={station?.version.toString() ?? "-"} />
            <Stat label="模式" value={station?.mode === "SHUFFLE" ? "随机" : "顺序"} />
            <Stat label="位置" value={`${formatTime(displayPosition)} / ${formatTime(duration)}`} />
            <Stat icon={<Clock3 size={15} />} label="偏差" value={formatOffset(serverOffsetMs)} />
            <Stat icon={<FileAudio size={15} />} label="格式" value={audioSupport.label} />
          </div>
          <div className="console-note">
            <span>快照 {formatRelativeTime(lastSnapshotAt)}</span>
            <span>{station?.track?.mimeType ?? "无曲目"}</span>
          </div>
          {audioState.locked ? (
            <button className="primary-button" type="button" onClick={unlockAudio}>
              <Volume2 size={18} />
              启用音频
            </button>
          ) : null}
          {station?.track && audioSupport.level === "unsupported" ? (
            <div className="inline-error">{audioSupport.label}</div>
          ) : null}
          {audioState.error ? <div className="inline-error">{audioState.error}</div> : null}
          {commandErrorMessage ? <div className="inline-error">{commandErrorMessage}</div> : null}
          {scanMutation.data?.errors.length ? <div className="inline-error">{scanMutation.data.errors[0]}</div> : null}
        </aside>
      </main>

      <footer className="player-bar">
        <div className="player-track">
          <CoverArt title={station?.track?.albumTitle ?? "VKRS"} coverUrl={currentCoverUrl} />
          <div>
            <strong>{station?.track?.title ?? "无播放曲目"}</strong>
            <span>{station?.track?.albumTitle ?? "main"}</span>
          </div>
        </div>

        <div className="transport">
          <button
            className="icon-button"
            type="button"
            title="上一首"
            aria-label="上一首"
            disabled={commandPending || !station?.track}
            onClick={() => runCommand(() => api.previous(STATION_ID))}
          >
            <SkipBack size={19} />
          </button>
          <button
            className="icon-button primary"
            type="button"
            title={station?.playing ? "暂停" : "播放"}
            aria-label={station?.playing ? "暂停" : "播放"}
            disabled={commandPending || !station?.track}
            onClick={() => runCommand(() => (station?.playing ? api.pause(STATION_ID) : api.play(STATION_ID)))}
          >
            {station?.playing ? <Pause size={22} /> : <Play size={22} />}
          </button>
          <button
            className="icon-button"
            type="button"
            title="下一首"
            aria-label="下一首"
            disabled={commandPending || !station?.track}
            onClick={() => runCommand(() => api.next(STATION_ID))}
          >
            <SkipForward size={19} />
          </button>
          <button
            className={`icon-button ${station?.mode === "SHUFFLE" ? "active" : ""}`}
            type="button"
            title="随机"
            aria-label="随机"
            disabled={commandPending}
            onClick={() => {
              const nextMode: PlaybackMode = station?.mode === "SHUFFLE" ? "SEQUENTIAL" : "SHUFFLE";
              runCommand(() => api.setMode(STATION_ID, nextMode));
            }}
          >
            <Shuffle size={18} />
          </button>
        </div>

        <div className="progress-wrap">
          <span>{formatTime(displayPosition)}</span>
          <input
            type="range"
            min={0}
            max={Math.max(duration, 1)}
            step={0.1}
            value={clamp(displayPosition, 0, Math.max(duration, 1))}
            disabled={!station?.track || duration <= 0}
            onChange={(event) => setScrubPosition(Number(event.currentTarget.value))}
            onPointerUp={(event) => seekTo(Number(event.currentTarget.value))}
            onKeyUp={(event) => {
              if (event.key === "Enter" || event.key === " ") {
                seekTo(Number(event.currentTarget.value));
              }
            }}
          />
          <span>{formatTime(duration)}</span>
        </div>
      </footer>

      {controlDialogOpen ? (
        <div className="modal-backdrop">
          <form className="auth-modal" onSubmit={submitControlPassword}>
            <div className="auth-modal-title">
              <KeyRound size={20} aria-hidden="true" />
              <h2>控制密码</h2>
            </div>
            <input
              autoFocus
              type="password"
              value={controlPassword}
              onChange={(event) => setControlPasswordValue(event.currentTarget.value)}
              placeholder="Password"
              aria-label="控制密码"
            />
            {controlAuthError ? <div className="inline-error compact">{controlAuthError}</div> : null}
            <div className="auth-actions">
              <button className="text-button" type="button" onClick={cancelControlPassword}>
                取消
              </button>
              <button className="primary-button" type="submit">
                授权
              </button>
            </div>
          </form>
        </div>
      ) : null}
    </div>
  );
}

function StatusPill({ state, errorCount }: { state: StationConnectionState; errorCount: number }) {
  const connected = state === "connected";
  return (
    <span className={`status-pill ${connected ? "connected" : "offline"}`}>
      {connected ? <Wifi size={15} /> : <WifiOff size={15} />}
      {connected ? "已同步" : state === "connecting" ? "连接中" : `断开 ${errorCount || ""}`}
    </span>
  );
}

function ControlPill({
  required,
  authorized,
  onForget
}: {
  required: boolean;
  authorized: boolean;
  onForget: () => void;
}) {
  if (!required) {
    return (
      <span className="status-pill offline">
        <Lock size={15} />
        未设密码
      </span>
    );
  }

  if (!authorized) {
    return (
      <span className="status-pill">
        <Lock size={15} />
        控制锁定
      </span>
    );
  }

  return (
    <button className="status-pill control-pill-button connected" type="button" onClick={onForget}>
      <KeyRound size={15} />
      已授权
    </button>
  );
}

function AlbumButton({ album, selected, onSelect }: { album: Album; selected: boolean; onSelect: () => void }) {
  return (
    <button className={`album-button ${selected ? "selected" : ""}`} type="button" onClick={onSelect}>
      <CoverArt title={album.title} coverUrl={album.coverUrl} />
      <span>
        <strong>{album.title}</strong>
        <small>{album.albumArtist ?? `${album.trackCount} 首`}</small>
      </span>
    </button>
  );
}

function TrackRow({
  track,
  current,
  disabled,
  onPlay
}: {
  track: Track;
  current: boolean;
  disabled: boolean;
  onPlay: () => void;
}) {
  const index = track.trackNumber ? String(track.trackNumber).padStart(2, "0") : "--";
  return (
    <button className={`track-row ${current ? "current" : ""}`} type="button" onClick={onPlay} disabled={disabled}>
      <span className="track-index">{index}</span>
      <span className="track-main">
        <strong>{track.title}</strong>
        <small>{track.artist ?? track.fileName}</small>
      </span>
      <span className="track-time">{formatTime(track.durationSeconds)}</span>
      <Play size={16} aria-hidden="true" />
    </button>
  );
}

function CoverArt({ title, coverUrl, large = false }: { title: string; coverUrl: string | null; large?: boolean }) {
  const initials = useMemo(() => title.slice(0, 2).toUpperCase(), [title]);
  const [failed, setFailed] = useState(false);

  useEffect(() => setFailed(false), [coverUrl]);

  if (coverUrl && !failed) {
    return (
      <div className={`cover ${large ? "large" : ""}`}>
        <img src={apiUrl(coverUrl)} alt={title} onError={() => setFailed(true)} />
      </div>
    );
  }

  return <div className={`cover placeholder ${large ? "large" : ""}`}>{initials}</div>;
}

function Stat({ icon, label, value }: { icon?: ReactNode; label: string; value: string }) {
  return (
    <div className="stat">
      <span>{icon}{label}</span>
      <strong>{value}</strong>
    </div>
  );
}

function LoadingRows() {
  return (
    <>
      <div className="skeleton-row" />
      <div className="skeleton-row" />
      <div className="skeleton-row" />
    </>
  );
}

function EmptyState() {
  return (
    <div className="empty-state">
      <Disc3 size={24} />
      <strong>曲库为空</strong>
      <span>等待扫描结果</span>
    </div>
  );
}

function useDisplayPosition(snapshot: StationSnapshot | null, audioTime: number, preferServerTime: boolean) {
  const [now, setNow] = useState(Date.now());

  useEffect(() => {
    if (!snapshot?.playing) {
      return;
    }
    const timer = window.setInterval(() => setNow(Date.now()), 500);
    return () => window.clearInterval(timer);
  }, [snapshot?.playing]);

  return useMemo(() => {
    if (!snapshot?.track) {
      return 0;
    }
    if (!preferServerTime && audioTime > 0) {
      return audioTime;
    }
    if (!snapshot.playing) {
      return snapshot.currentPositionSeconds;
    }
    const elapsed = Math.max(0, now - snapshot.serverTimeEpochMillis) / 1000;
    return clamp(snapshot.currentPositionSeconds + elapsed, 0, snapshot.track.durationSeconds || Number.MAX_SAFE_INTEGER);
  }, [audioTime, now, preferServerTime, snapshot]);
}

function scanStatusText(trackCount: number) {
  return trackCount > 0 ? `${trackCount} 首曲目` : "未扫描";
}

function formatTime(seconds: number | null | undefined): string {
  if (!seconds || !Number.isFinite(seconds) || seconds < 0) {
    return "0:00";
  }
  const totalSeconds = Math.floor(seconds);
  const minutes = Math.floor(totalSeconds / 60);
  const rest = totalSeconds % 60;
  return `${minutes}:${rest.toString().padStart(2, "0")}`;
}

function formatOffset(offsetMs: number | null): string {
  if (offsetMs === null || !Number.isFinite(offsetMs)) {
    return "-";
  }
  const sign = offsetMs >= 0 ? "+" : "-";
  return `${sign}${Math.abs(offsetMs)}ms`;
}

function formatRelativeTime(epochMillis: number | null): string {
  if (!epochMillis) {
    return "-";
  }
  const seconds = Math.max(0, Math.round((Date.now() - epochMillis) / 1000));
  if (seconds < 2) {
    return "刚刚";
  }
  if (seconds < 60) {
    return `${seconds}s 前`;
  }
  return `${Math.floor(seconds / 60)}m 前`;
}

function clamp(value: number, min: number, max: number): number {
  return Math.min(max, Math.max(min, value));
}

function isUnauthorizedError(error: Error | null): boolean {
  return error instanceof ApiError && error.status === 401;
}

function commandMutationErrorMessage(error: Error | null): string | null {
  if (!error || isUnauthorizedError(error)) {
    return null;
  }
  return error.message;
}
