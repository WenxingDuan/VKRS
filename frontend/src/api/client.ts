export type PlaybackMode = "SEQUENTIAL" | "SHUFFLE";

export interface Track {
  id: string;
  title: string;
  artist: string | null;
  discNumber: number | null;
  trackNumber: number | null;
  durationSeconds: number;
  fileName: string;
  mimeType: string;
  streamUrl: string;
}

export interface Album {
  id: string;
  title: string;
  albumArtist: string | null;
  coverUrl: string | null;
  trackCount: number;
  tracks: Track[];
}

export interface PlaybackTrack {
  id: string;
  title: string;
  albumId: string;
  albumTitle: string;
  durationSeconds: number;
  mimeType: string;
  streamUrl: string;
  coverUrl: string | null;
}

export interface StationSnapshot {
  stationId: string;
  version: number;
  serverTimeEpochMillis: number;
  playing: boolean;
  mode: PlaybackMode;
  track: PlaybackTrack | null;
  basePositionSeconds: number;
  updatedAtEpochMillis: number;
  currentPositionSeconds: number;
  listenerCount: number;
}

export interface StationListenerCount {
  stationId: string;
  listenerCount: number;
}

export interface CatalogScanResult {
  startedAt: string;
  completedAt: string;
  albumCount: number;
  trackCount: number;
  errors: string[];
}

export interface CatalogScanStatus {
  scanning: boolean;
  lastStartedAt: string | null;
  lastCompletedAt: string | null;
  lastAlbumCount: number;
  lastTrackCount: number;
  lastErrors: string[];
}

export interface SystemStatus {
  service: string;
  serverTime: string;
  dataDir: string;
  libraryRoot: string;
  defaultStationId: string;
  controlAuthRequired: boolean;
}

const API_BASE = (import.meta.env.VITE_API_BASE_URL ?? "").replace(/\/$/, "");
const CONTROL_TOKEN_STORAGE_KEY = "vkrs.controlToken";

export class ApiError extends Error {
  readonly status: number;

  constructor(message: string, status: number) {
    super(message);
    this.name = "ApiError";
    this.status = status;
  }
}

export function getControlToken(): string {
  return window.localStorage.getItem(CONTROL_TOKEN_STORAGE_KEY) ?? "";
}

export function setControlToken(token: string): void {
  window.localStorage.setItem(CONTROL_TOKEN_STORAGE_KEY, token);
}

export function clearControlToken(): void {
  window.localStorage.removeItem(CONTROL_TOKEN_STORAGE_KEY);
}

export function hasControlToken(): boolean {
  return getControlToken().trim().length > 0;
}

export function apiUrl(path: string): string {
  if (/^https?:\/\//i.test(path)) {
    return path;
  }
  const normalized = path.startsWith("/") ? path : `/${path}`;
  return `${API_BASE}${normalized}`;
}

async function requestJson<T>(path: string, init?: RequestInit): Promise<T> {
  const response = await fetch(apiUrl(path), {
    headers: {
      "Content-Type": "application/json",
      ...(init?.headers ?? {})
    },
    ...init
  });

  if (!response.ok) {
    let message = `${response.status} ${response.statusText}`;
    try {
      const body = await response.json();
      if (body?.message) {
        message = body.message;
      }
    } catch {
      const text = await response.text().catch(() => "");
      if (text) {
        message = text;
      }
    }
    throw new ApiError(message, response.status);
  }

  return response.json() as Promise<T>;
}

function postJson<T>(path: string, body?: unknown): Promise<T> {
  const token = getControlToken().trim();
  return requestJson<T>(path, {
    method: "POST",
    headers: token ? { "X-VKRS-Control-Token": token } : undefined,
    body: body === undefined ? undefined : JSON.stringify(body)
  });
}

export const api = {
  systemStatus: () => requestJson<SystemStatus>("/api/system/status"),
  listAlbums: () => requestJson<Album[]>("/api/catalog/albums"),
  scanStatus: () => requestJson<CatalogScanStatus>("/api/catalog/scan-status"),
  rescan: () => postJson<CatalogScanResult>("/api/catalog/rescan"),
  stationStatus: (stationId: string) => requestJson<StationSnapshot>(`/api/stations/${stationId}/status`),
  play: (stationId: string) => postJson<StationSnapshot>(`/api/stations/${stationId}/play`),
  pause: (stationId: string) => postJson<StationSnapshot>(`/api/stations/${stationId}/pause`),
  next: (stationId: string) => postJson<StationSnapshot>(`/api/stations/${stationId}/next`),
  previous: (stationId: string) => postJson<StationSnapshot>(`/api/stations/${stationId}/previous`),
  seek: (stationId: string, positionSeconds: number) =>
    postJson<StationSnapshot>(`/api/stations/${stationId}/seek`, { positionSeconds }),
  playTrack: (stationId: string, trackId: string) =>
    postJson<StationSnapshot>(`/api/stations/${stationId}/play-track`, { trackId }),
  setMode: (stationId: string, mode: PlaybackMode) =>
    postJson<StationSnapshot>(`/api/stations/${stationId}/mode`, { mode })
};
